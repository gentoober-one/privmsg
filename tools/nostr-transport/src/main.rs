use std::{collections::HashMap, io::{self, BufRead, Write}, sync::{Arc, Mutex}, time::{Duration, Instant}};
use base64::{engine::general_purpose::STANDARD, Engine};
use nostr_sdk::prelude::*;
use nostr::nips::nip44;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tokio::sync::mpsc;
mod mailbox;

// The relay is an explicit, user-visible choice and cannot be supplied by a
// contact. TLS certificate validation is performed by the SDK's rustls stack.
const RELAY: &str = "wss://relay.nostr.net";
const KIND: u16 = 29978;
const CHUNK: usize = 45_000;
const MAX_FRAME: usize = 1024 * 1024;
const MAX_PARTS: usize = (MAX_FRAME + CHUNK - 1) / CHUNK;
const MAX_ASSEMBLIES: usize = 9;
const MAX_UNKNOWN_FRAME: usize = 196_608;
const UNKNOWN_EVENTS_PER_MINUTE: usize = 48;
const UNKNOWN_ASSEMBLY_LIFETIME: u64 = 30;
const PEER_ASSEMBLY_LIFETIME: u64 = 180;
const MAX_CIPHER: usize = 100_000;
const LIFETIME: u64 = 300;
const DELETION_ATTEMPTS: usize = 3;
const FRAGMENT_ATTEMPTS: usize = 4;
const FRAGMENT_BACKOFF: [u64;3] = [5,15,30];

type Output = Arc<Mutex<io::Stdout>>;
fn emit(out: &Output, value: Value) {
    if let Ok(mut out) = out.lock() { let _ = writeln!(out, "{}", value); let _ = out.flush(); }
}
fn valid_id(id: &str) -> bool {
    id.len() == 32 && id.bytes().all(|b| b.is_ascii_hexdigit() && !b.is_ascii_uppercase())
}
#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Part { v: u8, id: String, flow: String, index: usize, count: usize, size: usize, data: String }
struct Assembly { started: Instant, unknown: bool, size: usize, parts: Vec<Option<Vec<u8>>> }
fn alive(assembly: &Assembly) -> bool {
    let limit=if assembly.unknown { UNKNOWN_ASSEMBLY_LIFETIME } else { PEER_ASSEMBLY_LIFETIME };
    assembly.started.elapsed() < Duration::from_secs(limit)
}
struct UnknownGate { start: Instant, count: usize }
impl UnknownGate {
    fn allow(&mut self) -> bool {
        if self.start.elapsed() >= Duration::from_secs(60) { self.start=Instant::now(); self.count=0; }
        if self.count >= UNKNOWN_EVENTS_PER_MINUTE { return false; }
        self.count+=1; true
    }
}
#[derive(Default)]
struct Shared { peer: Option<PublicKey>, pending: HashMap<String, (PublicKey,Instant)>, sent: HashMap<String, Vec<EventId>> }

async fn publish(client: &Client, keys: &Keys, peer: PublicKey, id: &str, flow: &str, data: &[u8], shared: &Arc<Mutex<Shared>>, out: &Output) -> Result<(), &'static str> {
    if !valid_id(id) || data.is_empty() || data.len() > MAX_FRAME { return Err("invalid"); }
    let count = (data.len() + CHUNK - 1) / CHUNK;
    for (index, chunk) in data.chunks(CHUNK).enumerate() {
        let part = Part { v: 1, id: id.to_owned(), flow: flow.to_owned(), index, count, size: data.len(), data: STANDARD.encode(chunk) };
        let plaintext = serde_json::to_vec(&part).map_err(|_| "encode")?;
        if plaintext.len() > 65_535 { return Err("oversized"); }
        let content = nip44::encrypt(keys.secret_key(), &peer, plaintext, nip44::Version::V2).map_err(|_| "encrypt")?;
        if content.len() > MAX_CIPHER { return Err("oversized"); }
        let event = EventBuilder::new(Kind::Custom(KIND), content)
            .tags([Tag::public_key(peer), Tag::expiration(Timestamp::now() + Duration::from_secs(LIFETIME))])
            .finalize(keys).map_err(|_| "sign")?;
        if flow == "request" {
            let mut state = shared.lock().unwrap();
            if !state.pending.contains_key(id) { return Err("cancelled"); }
            state.sent.entry(id.to_owned()).or_default().push(event.id);
        }
        let mut last_error="relay_failure";
        let mut accepted=false;
        for attempt in 0..FRAGMENT_ATTEMPTS {
            if flow == "request" && !shared.lock().unwrap().pending.contains_key(id) { return Err("cancelled"); }
            match tokio::time::timeout(Duration::from_secs(15), client.send_event(&event)).await {
                Err(_) => last_error="relay_timeout",
                Ok(Err(_)) => last_error="relay_failure",
                Ok(Ok(output)) if output.success.is_empty() => {
                    last_error=if output.failed.values().any(|reason| {
                        let value=reason.to_ascii_lowercase();
                        value.contains("rate-limited") || value.contains("rate limit") || value.contains("too many")
                    }) { "relay_rate_limited" } else { "relay_rejected" };
                },
                Ok(Ok(_)) => { accepted=true; break; },
            }
            if attempt < FRAGMENT_BACKOFF.len() { tokio::time::sleep(Duration::from_secs(FRAGMENT_BACKOFF[attempt])).await; }
        }
        if !accepted { return Err(last_error); }
        #[cfg(debug_assertions)]
        emit(out,json!({"op":"test_progress","index":index+1,"count":count}));
    }
    Ok(())
}

fn accept_event(event: &Event, keys: &Keys, peer: Option<PublicKey>, pending: &HashMap<String, (PublicKey,Instant)>, assemblies: &mut HashMap<(String,String,String), Assembly>, gate: &mut UnknownGate) -> Option<(Part, Vec<u8>)> {
    let unknown=peer != Some(event.pubkey);
    if unknown && !gate.allow() { return None; }
    if event.kind != Kind::Custom(KIND) || event.content.len() > MAX_CIPHER || event.verify().is_err() || event.pubkey == keys.public_key() { return None; }
    let now = Timestamp::now().as_secs();
    if event.created_at.as_secs() > now.saturating_add(60) || now.saturating_sub(event.created_at.as_secs()) > LIFETIME { return None; }
    let expiry = event.tags.expiration()?.as_secs();
    if expiry <= now || expiry > event.created_at.as_secs().saturating_add(LIFETIME + 60) { return None; }
    let recipients: Vec<_> = event.tags.public_keys().collect();
    if recipients.len() != 1 || recipients[0] != keys.public_key() { return None; }
    let plaintext = nip44::decrypt(keys.secret_key(), &event.pubkey, &event.content).ok()?;
    let part: Part = serde_json::from_str(&plaintext).ok()?;
    if part.v != 1 || !valid_id(&part.id) || (part.flow != "request" && part.flow != "response") || part.size == 0 || part.size > MAX_FRAME || part.count != (part.size + CHUNK - 1) / CHUNK || part.count > MAX_PARTS || part.index >= part.count { return None; }
    if unknown && (part.flow != "request" || part.size > MAX_UNKNOWN_FRAME) { return None; }
    if part.flow == "response" && pending.get(&part.id).map(|v| v.0) != Some(event.pubkey) { return None; }
    let bytes = STANDARD.decode(&part.data).ok()?;
    let expected = if part.index + 1 == part.count { part.size - CHUNK * (part.count - 1) } else { CHUNK };
    if bytes.len() != expected { return None; }
    let key = (event.pubkey.to_hex(), part.id.clone(), part.flow.clone());
    assemblies.retain(|_,v| alive(v));
    if !assemblies.contains_key(&key) {
        let known=peer.map(|p| p.to_hex());
        let same_class=assemblies.keys().filter(|existing| (known.as_ref() != Some(&existing.0)) == unknown).count();
        if (unknown && same_class >= 1) || (!unknown && same_class >= 8) || assemblies.len() >= MAX_ASSEMBLIES { return None; }
    }
    let entry = assemblies.entry(key.clone()).or_insert_with(|| Assembly { started: Instant::now(), unknown, size: part.size, parts: vec![None; part.count] });
    if entry.size != part.size || entry.parts.len() != part.count { assemblies.remove(&key); return None; }
    if let Some(existing) = &entry.parts[part.index] { if existing != &bytes { assemblies.remove(&key); } return None; }
    entry.parts[part.index] = Some(bytes);
    if entry.parts.iter().any(Option::is_none) { return None; }
    let complete = assemblies.remove(&key)?;
    let mut data = Vec::with_capacity(complete.size);
    for chunk in complete.parts { data.extend(chunk?); }
    if data.len() != complete.size { return None; }
    if unknown {
        let frame: Value=serde_json::from_slice(&data).ok()?;
        if frame.get("kind").and_then(Value::as_str) != Some("join") { return None; }
    }
    Some((part,data))
}

#[tokio::main]
async fn main() {
    let out = Arc::new(Mutex::new(io::stdout()));
    let (commands_tx, mut commands) = mpsc::channel::<Value>(8);
    std::thread::spawn(move || {
        for line in io::stdin().lock().lines() {
            let Ok(line) = line else { break };
            if line.len() > 2 * MAX_FRAME { break; }
            if let Ok(value) = serde_json::from_str::<Value>(&line) { if commands_tx.blocking_send(value).is_err() { break; } }
        }
    });
    let Some(init) = commands.recv().await else { return };
    if init.get("op").and_then(Value::as_str) == Some("keygen") {
        let keys = Keys::generate();
        emit(&out,json!({"op":"keys","private":keys.secret_key().to_secret_hex(),"public":keys.public_key().to_hex()}));
        return;
    }
    if init.get("op").and_then(Value::as_str) == Some("mailbox_init") { mailbox::run(init, commands, out).await; return; }
    if init.get("op").and_then(Value::as_str) != Some("init") { return; }
    let Some(relay) = init.get("relay").and_then(Value::as_str) else { return };
    let mut allowed = relay == RELAY;
    #[cfg(debug_assertions)]
    if std::env::var("PRIVMSG_NOSTR_TEST_LOCAL").ok().as_deref() == Some("1") {
        allowed |= relay.strip_prefix("ws://127.0.0.1:").and_then(|p| p.parse::<u16>().ok()).map(|p| p>0).unwrap_or(false);
    }
    if !allowed { return; }
    let Some(secret) = init.get("private").and_then(Value::as_str) else { return };
    let Ok(keys) = Keys::parse(secret) else { return };
    let client = Client::new();
    if client.add_relay(relay).await.is_err() { return; }
    let mut notifications = client.notifications();
    client.connect().await;
    let filter=Filter::new().pubkey(keys.public_key()).kind(Kind::Custom(KIND)).limit(0);
    let Ok(Ok(subscription)) = tokio::time::timeout(Duration::from_secs(30),client.subscribe(filter)).await else { return };
    if subscription.success.is_empty() { return; }
    let subscription_id=subscription.id().clone();
    // Do not announce readiness until the relay has installed the REQ. In
    // particular, ephemeral events sent before EOSE are not replayed.
    let installed=tokio::time::timeout(Duration::from_secs(30),async {
        while let Some(notification)=notifications.next().await {
            if let ClientNotification::Message { message, .. }=notification {
                if let RelayMessage::EndOfStoredEvents(id)=message.as_ref() {
                    if id.as_ref()==&subscription_id { return true; }
                }
            }
        }
        false
    }).await.unwrap_or(false);
    if !installed { return; }
    emit(&out,json!({"op":"ready","public":keys.public_key().to_hex()}));
    let initial_peer = init.get("peer").and_then(Value::as_str).and_then(|v| PublicKey::parse(v).ok());
    let shared = Arc::new(Mutex::new(Shared { peer: initial_peer, ..Shared::default() }));
    let mut assemblies = HashMap::new();
    let mut gate = UnknownGate { start: Instant::now(), count: 0 };
    let mut gc = tokio::time::interval(Duration::from_secs(30));
    'events: loop {
    let command = tokio::select! {
        command = commands.recv() => command,
        _ = gc.tick() => {
            assemblies.retain(|_, value: &mut Assembly| alive(value));
            let mut s=shared.lock().unwrap();
            s.pending.retain(|_, value| value.1.elapsed() < Duration::from_secs(LIFETIME));
            let valid: std::collections::HashSet<_> = s.pending.keys().cloned().collect();
            s.sent.retain(|key,_| valid.contains(key));
            continue;
        },
        notification = notifications.next() => {
            let Some(notification) = notification else { break 'events; };
            if let ClientNotification::Event { event, .. } = notification {
                #[cfg(debug_assertions)]
                if event.verify().is_ok() && event.content.len() <= MAX_CIPHER {
                    if let Ok(clear) = nip44::decrypt(keys.secret_key(), &event.pubkey, &event.content) {
                        if let Ok(part) = serde_json::from_str::<Part>(&clear) {
                            emit(&out,json!({"op":"test_received","index":part.index + 1,"count":part.count}));
                        }
                    }
                }
                let result = { let shared = shared.lock().unwrap(); accept_event(&event,&keys,shared.peer,&shared.pending,&mut assemblies,&mut gate) };
                if let Some((part,data)) = result { emit(&out,json!({"op":part.flow,"id":part.id,"author":event.pubkey.to_hex(),"data":STANDARD.encode(data)})); }
            }
            continue;
        }
    };
        let Some(command) = command else { break };
        let op = command.get("op").and_then(Value::as_str).unwrap_or("");
        if op == "close" { break; }
        #[cfg(debug_assertions)]
        if op == "test_shutdown" { client.shutdown().await; continue; }
        if op == "peer" {
            let candidate=command.get("peer").and_then(Value::as_str).and_then(|v| PublicKey::parse(v).ok());
            let mut s=shared.lock().unwrap();
            if let Some(peer)=candidate {
                if s.peer.is_none() || s.peer == Some(peer) {
                    s.peer=Some(peer); assemblies.retain(|key,_| key.0 == peer.to_hex());
                    emit(&out,json!({"op":"peer_set","peer":peer.to_hex()}));
                }
            }
            continue;
        }
        let id = command.get("id").and_then(Value::as_str).unwrap_or("").to_owned();
        if op == "cancel" && valid_id(&id) {
            let mut s=shared.lock().unwrap(); s.pending.remove(&id); s.sent.remove(&id); continue;
        }
        if op == "ack" && valid_id(&id) {
            let ids = { let mut s = shared.lock().unwrap(); s.pending.remove(&id); s.sent.remove(&id) };
            if let Some(ids) = ids { let client=client.clone(); let keys=keys.clone(); let out=out.clone(); tokio::spawn(async move {
                let request = EventDeletionRequest::new().ids(ids);
                if let Ok(event) = request.into_event_builder().finalize(&keys) {
                    for attempt in 0..DELETION_ATTEMPTS {
                        if let Ok(Ok(result)) = tokio::time::timeout(Duration::from_secs(15), client.send_event(&event)).await {
                            if !result.success.is_empty() { emit(&out,json!({"op":"deletion_requested","id":id})); break; }
                        }
                        if attempt + 1 < DELETION_ATTEMPTS { tokio::time::sleep(Duration::from_secs((attempt + 1) as u64)).await; }
                    }
                }
            }); }
            continue;
        }
        if op != "send" && op != "reply" { continue; }
        let Some(peer) = command.get("peer").and_then(Value::as_str).and_then(|v| PublicKey::parse(v).ok()) else { continue };
        let Some(data) = command.get("data").and_then(Value::as_str).and_then(|v| STANDARD.decode(v).ok()) else { continue };
        if !valid_id(&id) || data.is_empty() || data.len() > MAX_FRAME { continue; }
        if op == "send" {
            let mut state = shared.lock().unwrap();
            if state.pending.len() >= 8 { emit(&out,json!({"op":"error","id":id})); continue; }
            state.pending.insert(id.clone(),(peer,Instant::now()));
        }
        let client=client.clone(); let keys=keys.clone(); let out=out.clone(); let shared=shared.clone(); let flow=if op=="send" {"request"} else {"response"};
        tokio::spawn(async move {
            match publish(&client,&keys,peer,&id,flow,&data,&shared,&out).await {
                Ok(_) => {},
                Err(code) => { if flow=="request" { let mut s=shared.lock().unwrap(); s.pending.remove(&id); s.sent.remove(&id); emit(&out,json!({"op":"error","id":id,"code":code})); } }
            }
        });
    }
    client.shutdown().await;
}

#[cfg(test)]
mod tests {
    use super::*;
    fn event(sender: &Keys, recipient: &Keys, id: &str, flow: &str, bytes: &[u8], index: usize) -> Event {
        let count=(bytes.len()+CHUNK-1)/CHUNK;
        let chunk=&bytes[index*CHUNK..std::cmp::min((index+1)*CHUNK,bytes.len())];
        let part=Part { v:1,id:id.into(),flow:flow.into(),index,count,size:bytes.len(),data:STANDARD.encode(chunk) };
        let cipher=nip44::encrypt(sender.secret_key(),&recipient.public_key(),serde_json::to_vec(&part).unwrap(),nip44::Version::V2).unwrap();
        EventBuilder::new(Kind::Custom(KIND),cipher).tags([Tag::public_key(recipient.public_key()),Tag::expiration(Timestamp::now()+Duration::from_secs(LIFETIME))]).finalize(sender).unwrap()
    }
    fn gate() -> UnknownGate { UnknownGate { start:Instant::now(),count:0 } }
    #[test]
    fn authenticated_fragments_and_wrong_signer_are_rejected() {
        let a=Keys::generate();let b=Keys::generate();let c=Keys::generate();let id="0123456789abcdef0123456789abcdef";
        let mut frames=HashMap::new();let mut rate=gate();let mut pending=HashMap::new();
        pending.insert(id.into(),(a.public_key(),Instant::now()));
        let bytes=vec![42;CHUNK+50];
        let first=event(&a,&b,id,"response",&bytes,0);let last=event(&a,&b,id,"response",&bytes,1);
        assert!(!first.content.contains(&STANDARD.encode(&bytes[..100])));
        assert!(accept_event(&first,&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        let complete=accept_event(&last,&b,Some(a.public_key()),&pending,&mut frames,&mut rate).unwrap();
        assert_eq!(complete.1,bytes);
        let mut corrupted=event(&a,&b,id,"response",&bytes,0);corrupted.content.push('X');
        assert!(accept_event(&corrupted,&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        let wrong=event(&c,&b,id,"response",&bytes,0);
        assert!(accept_event(&wrong,&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        let wrong_target=event(&a,&c,id,"response",&bytes,0);
        assert!(accept_event(&wrong_target,&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
    }
    #[test]
    fn unknown_slot_does_not_block_verified_peer_and_recovers() {
        let a=Keys::generate();let b=Keys::generate();let x=Keys::generate();let y=Keys::generate();
        let id1="11111111111111111111111111111111";let id2="22222222222222222222222222222222";
        let bytes=vec![7;CHUNK+5];let mut frames=HashMap::new();let mut rate=gate();let pending=HashMap::new();
        assert!(accept_event(&event(&x,&b,id1,"request",&bytes,0),&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        assert_eq!(frames.len(),1);
        assert!(accept_event(&event(&y,&b,id2,"request",&bytes,0),&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        assert_eq!(frames.len(),1);
        assert!(accept_event(&event(&a,&b,id2,"request",&bytes,0),&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        assert_eq!(frames.len(),2);
        assert_eq!(accept_event(&event(&a,&b,id2,"request",&bytes,1),&b,Some(a.public_key()),&pending,&mut frames,&mut rate).unwrap().1,bytes);
        for value in frames.values_mut() {value.started=Instant::now()-Duration::from_secs(UNKNOWN_ASSEMBLY_LIFETIME+1);}
        assert!(accept_event(&event(&y,&b,id2,"request",&bytes,0),&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        assert_eq!(frames.len(),1);
    }
    #[test]
    fn stranger_only_passes_complete_join() {
        let a=Keys::generate();let b=Keys::generate();let x=Keys::generate();let id="33333333333333333333333333333333";
        let mut frames=HashMap::new();let mut rate=gate();let pending=HashMap::new();
        let non_join=br#"{"kind":"message","payload":"synthetic"}"#;
        assert!(accept_event(&event(&x,&b,id,"request",non_join,0),&b,Some(a.public_key()),&pending,&mut frames,&mut rate).is_none());
        let join=br#"{"kind":"join","payload":"synthetic"}"#;
        assert_eq!(accept_event(&event(&x,&b,id,"request",join,0),&b,Some(a.public_key()),&pending,&mut frames,&mut rate).unwrap().1,join);
    }
    #[test]
    fn protocol_bounds_and_deadlines_are_explicit() {
        assert_eq!(KIND,29978); assert_eq!(MAX_FRAME,1024*1024); assert_eq!(MAX_PARTS,24);
        assert_eq!(LIFETIME,300); assert_eq!(DELETION_ATTEMPTS,3); assert_eq!(FRAGMENT_ATTEMPTS,4); assert_eq!(FRAGMENT_BACKOFF,[5,15,30]); assert_eq!(UNKNOWN_ASSEMBLY_LIFETIME,30); assert_eq!(PEER_ASSEMBLY_LIFETIME,180);
        let mut rate=gate();
        for _ in 0..UNKNOWN_EVENTS_PER_MINUTE { assert!(rate.allow()); }
        assert!(!rate.allow());
        rate.start=Instant::now()-Duration::from_secs(61);assert!(rate.allow());
        let mut pending=Assembly {started:Instant::now()-Duration::from_secs(31),unknown:true,size:1,parts:vec![None]};
        assert!(!alive(&pending));pending.unknown=false;assert!(alive(&pending));
        pending.started=Instant::now()-Duration::from_secs(181);assert!(!alive(&pending));
    }

    #[test]
    fn largest_fragment_fits_nip44_and_relay_envelope() {
        let sender=Keys::generate();let recipient=Keys::generate();
        let part=Part { v:1,id:"f".repeat(32),flow:"response".into(),index:23,count:24,size:MAX_FRAME,data:STANDARD.encode(vec![255;CHUNK]) };
        let clear=serde_json::to_vec(&part).unwrap();assert!(clear.len()<=65_535);
        let cipher=nip44::encrypt(sender.secret_key(),&recipient.public_key(),&clear,nip44::Version::V2).unwrap();
        assert!(cipher.len()<=MAX_CIPHER);
        let event=EventBuilder::new(Kind::Custom(KIND),cipher).tags([Tag::public_key(recipient.public_key()),Tag::expiration(Timestamp::now()+Duration::from_secs(LIFETIME))]).finalize(&sender).unwrap();
        println!("fragmento máximo: plaintext={} ciphertext={} evento={}",clear.len(),event.content.len(),event.as_json().len());
        assert!(event.as_json().len()<262_144);
        assert_eq!(nip44::decrypt(recipient.secret_key(),&sender.public_key(),&event.content).unwrap().as_bytes(),clear);
    }

}

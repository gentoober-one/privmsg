//! Opt-in, versioned offline mailbox (v1). Each frame travels as a persistent
//! NIP-59 gift wrap (kind 1059) addressed to the recipient. The frame itself is
//! already OpenPGP ciphertext produced by the backend; NIP-59 hides the sender
//! and the logical id from the relay. The relay must enforce NIP-42 so only the
//! authenticated recipient can read its envelopes. Delivery is idempotent: the
//! client reports every unwrapped envelope with its logical id and the backend
//! deduplicates; nothing here depends on timestamps to resume.
use std::{sync::Arc, time::Duration};
use base64::{engine::general_purpose::STANDARD, Engine};
use nostr_sdk::prelude::*;
use serde_json::{json, Value};
use tokio::sync::mpsc;
use crate::{emit, valid_id, Output, MAX_FRAME};

pub const RUMOR_KIND: u16 = 14_978;
pub const VERSION: u64 = 1;
/// NIP-59 tweaks created_at back by up to 2 days and anchors expiration to it,
/// so 9 days guarantees at least 7 days of retention from publication. The
/// relay applies its own retention limit from the moment it stores the wrap.
pub const WRAP_EXPIRATION: u64 = 9 * 24 * 3600;
/// NIP-44 padding grows the wrap in steps; 28 KiB keeps every wrap below the
/// test relay's 96 KiB event limit (measured: 77 KiB), 32 KiB would not (110 KiB).
pub const MAX_MAILBOX_FRAME: usize = 28 * 1024;

pub fn allowed_relay(relay: &str) -> bool {
    // Mailbox relays are explicit opt-in. Until a controlled TLS relay is
    // approved, only a loopback endpoint (local relay or SSH tunnel) is valid.
    relay.strip_prefix("ws://127.0.0.1:").and_then(|p| p.parse::<u16>().ok()).map(|p| p > 0).unwrap_or(false)
}

pub fn relay_refusal(reason: &str) -> bool {
    ["duplicate:","pow:","blocked:","rate-limited:","invalid:","restricted:","mute:","error:","auth-required:"]
        .iter().any(|p| reason.trim_start().starts_with(p))
}

pub fn wrap(sender: &Keys, peer: PublicKey, id: &str, data: &[u8]) -> Result<Event, &'static str> {
    if !valid_id(id) || data.is_empty() || data.len() > MAX_MAILBOX_FRAME { return Err("invalid"); }
    let body = json!({"v":VERSION,"id":id,"data":STANDARD.encode(data)}).to_string();
    let rumor = EventBuilder::new(Kind::Custom(RUMOR_KIND), body).finalize_unsigned(sender.public_key());
    GiftWrapBuilder::new(peer, rumor).expiration(Duration::from_secs(WRAP_EXPIRATION)).finalize(sender).map_err(|_| "wrap")
}

/// Returns (sender, logical id, frame) only for a well-formed v1 envelope
/// addressed to us. Unknown versions are ignored, never misparsed.
pub fn unwrap(keys: &Keys, event: &Event) -> Option<(PublicKey, String, Vec<u8>)> {
    if event.kind != Kind::GiftWrap || event.content.len() > 4 * MAX_MAILBOX_FRAME || event.verify().is_err() { return None; }
    let recipients: Vec<_> = event.tags.public_keys().collect();
    if recipients.len() != 1 || recipients[0] != keys.public_key() { return None; }
    if let Some(expiry) = event.tags.expiration() { if expiry.as_secs() <= Timestamp::now().as_secs() { return None; } }
    let gift = UnwrappedGift::from_gift_wrap(keys, event).ok()?;
    if gift.rumor.kind != Kind::Custom(RUMOR_KIND) || gift.rumor.pubkey != gift.sender || gift.sender == keys.public_key() { return None; }
    let body: Value = serde_json::from_str(&gift.rumor.content).ok()?;
    if body.get("v").and_then(Value::as_u64) != Some(VERSION) { return None; }
    let id = body.get("id").and_then(Value::as_str)?;
    if !valid_id(id) { return None; }
    let data = STANDARD.decode(body.get("data").and_then(Value::as_str)?).ok()?;
    if data.is_empty() || data.len() > MAX_MAILBOX_FRAME || data.len() > MAX_FRAME { return None; }
    Some((gift.sender, id.to_owned(), data))
}

pub async fn run(init: Value, mut commands: mpsc::Receiver<Value>, out: Output) {
    let Some(relay) = init.get("relay").and_then(Value::as_str) else { return };
    if !allowed_relay(relay) { emit(&out, json!({"op":"error","code":"relay_not_allowed"})); return; }
    let Some(keys) = init.get("private").and_then(Value::as_str).and_then(|s| Keys::parse(s).ok()) else { return };
    let client = Client::builder().authenticator(SignerAuthenticator::new(keys.clone())).build();
    if client.add_relay(relay).await.is_err() { return; }
    let mut notifications = client.notifications();
    client.connect().await;
    let me = keys.public_key();
    // No `since`: everything still retained is replayed and deduplicated by the
    // backend's persistent store of logical ids.
    let filter = Filter::new().kind(Kind::GiftWrap).pubkey(me);
    let sub = match tokio::time::timeout(Duration::from_secs(30), client.subscribe(filter)).await {
        Ok(Ok(s)) if !s.success.is_empty() => s.id().clone(),
        _ => { emit(&out, json!({"op":"error","code":"subscribe_failed"})); return; }
    };
    emit(&out, json!({"op":"ready","public":me.to_hex(),"mode":"mailbox","version":VERSION}));
    let client = Arc::new(client);
    loop {
        tokio::select! {
            command = commands.recv() => {
                let Some(command) = command else { break };
                match command.get("op").and_then(Value::as_str) {
                    Some("mbox_send") => {
                        let id = command.get("id").and_then(Value::as_str).unwrap_or("").to_owned();
                        let peer = command.get("peer").and_then(Value::as_str).and_then(|p| PublicKey::parse(p).ok());
                        let data: Option<Vec<u8>> = command.get("data").and_then(Value::as_str).and_then(|d| STANDARD.decode(d).ok());
                        let (Some(peer), Some(data)) = (peer, data) else { emit(&out, json!({"op":"mbox_error","id":id,"code":"invalid"})); continue };
                        let event = match wrap(&keys, peer, &id, &data) { Ok(e) => e, Err(code) => { emit(&out, json!({"op":"mbox_error","id":id,"code":code})); continue } };
                        let (client, out) = (client.clone(), out.clone());
                        tokio::spawn(async move {
                            // "stored" means only that the relay accepted the
                            // envelope; it never promotes the message to ✓.
                            match tokio::time::timeout(Duration::from_secs(20), client.send_event(&event)).await {
                                Ok(Ok(o)) if !o.success.is_empty() => emit(&out, json!({"op":"mbox_stored","id":id,"wrap":event.id.to_hex()})),
                                // Only an explicit NIP-01 `OK false` with a machine prefix is a
                                // rejection; a dropped connection stays retryable.
                                Ok(Ok(o)) if !o.failed.is_empty() && o.failed.values().all(|r| relay_refusal(r)) =>
                                    emit(&out, json!({"op":"mbox_error","id":id,"code":"relay_rejected"})),
                                _ => emit(&out, json!({"op":"mbox_error","id":id,"code":"relay_unavailable"})),
                            }
                        });
                    }
                    Some("mbox_delete") => {
                        // Recipient asks the relay to drop envelopes it has
                        // persisted locally. Best effort; retention bounds the rest.
                        let ids: Vec<EventId> = command.get("wraps").and_then(Value::as_array).map(|a: &Vec<Value>| a.iter().filter_map(|v: &Value| v.as_str().and_then(|s| EventId::parse(s).ok())).collect()).unwrap_or_default();
                        if ids.is_empty() || ids.len() > 100 { continue; }
                        if let Ok(event) = EventDeletionRequest::new().ids(ids).into_event_builder().finalize(&keys) {
                            let (client, out) = (client.clone(), out.clone());
                            tokio::spawn(async move { if let Ok(Ok(o)) = tokio::time::timeout(Duration::from_secs(20), client.send_event(&event)).await { emit(&out, json!({"op":"mbox_deleted","ok":!o.success.is_empty()})); } });
                        }
                    }
                    _ => {}
                }
            }
            notification = notifications.next() => {
                let Some(notification) = notification else { break };
                match notification {
                    ClientNotification::Event { subscription_id, event, .. } if subscription_id == sub => {
                        if let Some((sender, id, data)) = unwrap(&keys, &event) {
                            emit(&out, json!({"op":"mbox_frame","wrap":event.id.to_hex(),"author":sender.to_hex(),"id":id,"data":STANDARD.encode(&data)}));
                        }
                    }
                    ClientNotification::Message { message, .. } => {
                        if let RelayMessage::EndOfStoredEvents(id) = message.as_ref() { if id.as_ref() == &sub { emit(&out, json!({"op":"mbox_synced"})); } }
                    }
                    _ => {}
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn wrap_roundtrip_only_for_recipient() {
        let (a, b, c) = (Keys::generate(), Keys::generate(), Keys::generate());
        let id = "0123456789abcdef0123456789abcdef";
        let ev = wrap(&a, b.public_key(), id, b"cipher").unwrap();
        assert_eq!(ev.kind, Kind::GiftWrap);
        assert_ne!(ev.pubkey, a.public_key(), "sender must be hidden");
        let (s, i, d) = unwrap(&b, &ev).unwrap();
        assert_eq!((s, i.as_str(), d.as_slice()), (a.public_key(), id, &b"cipher"[..]));
        assert!(unwrap(&c, &ev).is_none());
        assert!(wrap(&a, b.public_key(), "bad", b"x").is_err());
        assert!(wrap(&a, b.public_key(), id, &vec![0u8; MAX_MAILBOX_FRAME + 1]).is_err());
        let exp = ev.tags.expiration().unwrap().as_secs() - ev.created_at.as_secs();
        assert_eq!(exp, WRAP_EXPIRATION);
    }
    #[test]
    fn largest_frame_fits_relay_limit() {
        let (a, b) = (Keys::generate(), Keys::generate());
        let ev = wrap(&a, b.public_key(), "0123456789abcdef0123456789abcdef", &vec![7u8; MAX_MAILBOX_FRAME]).unwrap();
        assert!(ev.as_json().len() < 96 * 1024);
    }
    #[test]
    fn refusal_vs_disconnect() {
        assert!(relay_refusal("rate-limited: recipient mailbox full"));
        assert!(!relay_refusal("relay not connected"));
        assert!(!relay_refusal("timeout"));
    }
    #[test]
    fn only_loopback_relays() {
        assert!(allowed_relay("ws://127.0.0.1:7447"));
        assert!(!allowed_relay("wss://relay.nostr.net"));
        assert!(!allowed_relay("ws://10.0.0.1:7447"));
    }
}

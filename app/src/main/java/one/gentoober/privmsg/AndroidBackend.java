package one.gentoober.privmsg;

import android.content.Context;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Protocol coordinator. Operations are serialized because network callbacks also mutate state. */
public final class AndroidBackend implements PrivmsgBackend {
    // Tolerated clock difference between the two phones when checking that an
    // invitation does not claim a validity longer than INVITE_AGE. Five minutes
    // rejected valid invitations as "invalid" between phones with a skewed clock.
    private static final long INVITE_CLOCK_SKEW = 3600L;
    private static final long INVITE_AGE = 86400L, QUEUE_AGE = 7L * 86400, DEDUP_AGE = 9L * 86400;
    private final Context context;
    private final SecureStore store;
    private final AttachmentStore attachments;
    private final SecureRandom random = new SecureRandom();
    private JSONObject state;
    // Set when a write failed and a durable snapshot has not yet been loaded.
    // The mutated in-memory tree must never authorize an ACK in that state.
    private boolean stateUncertain;
    private boolean transportRegistered;
    private static final int MAX_CONTACTS = 16, MAX_HISTORY = 500, MAX_PENDING = 100;
    private static final String[] ANONYMOUS_ADJECTIVES = {
        "Agile", "Amber", "Ancient", "Arctic", "Autumn", "Azure", "Bashful", "Blue",
        "Bold", "Breezy", "Bright", "Brisk", "Calm", "Candid", "Careful", "Clever",
        "Cloudy", "Coastal", "Copper", "Coral", "Cosmic", "Cozy", "Crisp", "Crystal",
        "Curious", "Dainty", "Daring", "Dawn", "Deep", "Distant", "Dreamy", "Dusky",
        "Eager", "Early", "Earnest", "Emerald", "Evening", "Faint", "Fair", "Fancy",
        "Ferny", "Fierce", "Floral", "Flying", "Forest", "Free", "Fresh", "Gentle",
        "Glowing", "Golden", "Grand", "Green", "Happy", "Hazy", "Hidden", "Hollow",
        "Honest", "Humble", "Icy", "Indigo", "Jolly", "Joyful", "Jubilant", "Keen",
        "Kind", "Lively", "Lone", "Lucky", "Lunar", "Mellow", "Merry", "Misty",
        "Modest", "Mossy", "Nimble", "Noble", "Northern", "Olive", "Open", "Pale",
        "Patient", "Peaceful", "Pearl", "Playful", "Plucky", "Polite", "Proud", "Purple",
        "Quiet", "Rapid", "Rare", "Rosy", "Round", "Royal", "Rustic", "Sandy",
        "Scarlet", "Serene", "Shady", "Shining", "Silent", "Silver", "Simple", "Sleepy",
        "Small", "Soft", "Solar", "Southern", "Sparkling", "Spring", "Starry", "Still",
        "Sunny", "Swift", "Tender", "Tiny", "Tranquil", "Velvet", "Vivid", "Warm",
        "Whispering", "Wild", "Willowy", "Winding", "Winter", "Wise", "Woodland", "Young"
    };
    private static final String[] ANONYMOUS_NOUNS = {
        "Acorn", "Albatross", "Antelope", "Apple", "Badger", "Bamboo", "Basil", "Bay",
        "Bear", "Bee", "Birch", "Bison", "Bloom", "Blossom", "Bluebird", "Brook",
        "Butterfly", "Canyon", "Cedar", "Cherry", "Clover", "Cloud", "Comet", "Coral",
        "Crane", "Creek", "Cricket", "Dahlia", "Dawn", "Deer", "Dolphin", "Dove",
        "Dragonfly", "Dune", "Eagle", "Echo", "Elm", "Falcon", "Feather", "Fern",
        "Finch", "Firefly", "Flame", "Flower", "Fox", "Frog", "Garden", "Ginkgo",
        "Glen", "Grove", "Gull", "Hare", "Hawk", "Hazel", "Heron", "Holly",
        "Honeybee", "Horizon", "Ibis", "Island", "Ivy", "Jasmine", "Juniper", "Kestrel",
        "Lagoon", "Lake", "Lark", "Leaf", "Leopard", "Lilac", "Lily", "Linden",
        "Lotus", "Lynx", "Magpie", "Maple", "Marigold", "Meadow", "Meteor", "Moon",
        "Moth", "Mountain", "Oasis", "Ocean", "Orchid", "Otter", "Owl", "Panda",
        "Pebble", "Petal", "Pine", "Plover", "Pond", "Poppy", "Quail", "Rain",
        "Raven", "Reed", "River", "Robin", "Sage", "Seal", "Shell", "Shore",
        "Skylark", "Snowdrop", "Sparrow", "Spring", "Spruce", "Star", "Stone", "Stream",
        "Swan", "Thistle", "Tiger", "Tulip", "Valley", "Violet", "Willow", "Wren"
    };
    private interface PeerTransport {
        void start() throws Exception;
        String address() throws Exception;
        byte[] send(String peer, byte[] packet) throws Exception;
        byte[] send(String peer, byte[] packet, Runnable submitted) throws Exception;
        void setPeerAuth(String peer, String key) throws Exception;
        void setPeer(String peer) throws Exception;
        void acknowledge() throws Exception;
        void cancel() throws Exception;
        void close() throws Exception;
    }
    private static final class OnionTransport implements PeerTransport {
        private final ArtiBackend backend;
        OnionTransport(ArtiBackend backend) { this.backend=backend; }
        public void start() throws Exception { backend.start(); }
        public String address() throws Exception { return backend.getOnion(); }
        public byte[] send(String peer, byte[] packet) throws Exception { return backend.send(peer,packet); }
        public byte[] send(String peer, byte[] packet, Runnable submitted) throws Exception { return backend.send(peer,packet,submitted); }
        public void setPeerAuth(String peer, String key) throws Exception { backend.setPeerAuth(peer,key); }
        public void setPeer(String peer) { }
        public void acknowledge() { }
        public void cancel() { }
        public void close() { backend.close(); }
    }
    private static final class RelayTransport implements PeerTransport {
        private final NostrBackend backend;
        RelayTransport(NostrBackend backend) { this.backend=backend; }
        public void start() throws Exception { backend.start(); }
        public String address() throws Exception { return backend.localAddress(); }
        public byte[] send(String peer, byte[] packet) throws Exception { return backend.send(peer,packet); }
        public byte[] send(String peer, byte[] packet, Runnable submitted) throws Exception { return backend.send(peer,packet,submitted); }
        public void setPeerAuth(String peer, String key) throws Exception { throw new Exception("autorização inválida"); }
        public void setPeer(String peer) throws Exception { backend.setPeer(peer); }
        public void acknowledge() throws Exception { backend.acknowledge(); }
        public void cancel() throws Exception { backend.cancel(); }
        public void close() throws Exception { backend.closeAndAwait(); }
    }
    private final java.util.Map<String, PeerTransport> connections = new java.util.HashMap<>();
    // Always acquire lifecycle before this monitor. Network callbacks only use
    // this monitor, so starting a different relation cannot block them.
    private final Object lifecycle = new Object();
    private final Set<String> initializing = new HashSet<>();
    private final Set<String> protecting = new HashSet<>();

    public AndroidBackend(Context c) throws Exception {
        context = c;
        OpenPgp.cleanupJoinKeyboxes(c.getFilesDir());
        store = new SecureStore(c);
        state = store.load();
        if (!state.has("contacts")) state.put("contacts", new JSONObject());
        attachments = store.attachmentStore(c);
        expirePartialAttachments();
        sweepAttachments();
    }
    private static long now() { return System.currentTimeMillis() / 1000; }
    private String randomId() {
        byte[] data = new byte[32]; random.nextBytes(data); StringBuilder b = new StringBuilder();
        for (byte value : data) b.append(String.format(java.util.Locale.ROOT, "%02x", value & 255)); return b.toString();
    }
    private static String b64(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP | Base64.URL_SAFE); }
    private static byte[] un64(String s) { return Base64.decode(s, Base64.NO_WRAP | Base64.URL_SAFE); }
    private static byte[] bytes(JSONObject j) { return j.toString().getBytes(StandardCharsets.UTF_8); }
    private static JSONObject object(byte[] b) throws Exception { if (b.length > 1024*1024) throw new Exception("dados inválidos"); return new JSONObject(new String(b, StandardCharsets.UTF_8)); }
    private static JSONObject okay() throws Exception { return new JSONObject().put("ok",true); }
    private JSONObject contacts() throws Exception { ensureDurableState(); return state.getJSONObject("contacts"); }
    private JSONObject contact(String id) throws Exception {
        if (id == null || !id.matches("[a-f0-9]{64}")) throw new Exception("relação inválida");
        if (initializing.contains(id) || protecting.contains(id)) throw new Exception("relação em preparação");
        return contacts().getJSONObject(id);
    }
    // Call while holding this monitor (or during construction). If both a
    // write and its rollback read fail, later work must first load durable state.
    private void ensureDurableState() throws Exception {
        if (!stateUncertain) return;
        JSONObject restored=store.load();
        if (!restored.has("contacts")) restored.put("contacts",new JSONObject());
        state=restored; stateUncertain=false;
        JSONObject all=state.optJSONObject("contacts");
        if (all!=null) for (java.util.Iterator<String> it=all.keys();it.hasNext();) {
            String id=it.next(); JSONObject c=all.optJSONObject(id);
            if (c!=null && !initializing.contains(id) && hasPendingWork(c)) schedulePump(id);
        }
    }
    private void save() throws Exception {
        try { store.save(state); }
        catch (Exception e) {
            // Rename may have succeeded before fsync failed. A locked key or
            // other storage failure can also prevent rollback; in that case
            // retain the guard until a later load succeeds.
            stateUncertain=true;
            try { ensureDurableState(); } catch (Exception unavailable) { e.addSuppressed(unavailable); }
            throw e;
        }
    }
    private void syncPersistence() throws Exception { ensureDurableState(); attachments.sync(); store.sync(); }
    private final java.util.Map<String, OpenPgp> keyrings = new java.util.HashMap<>();
    private synchronized OpenPgp pgp(String id) throws Exception {
        if(protecting.contains(id)) throw new Exception("relação em preparação");
        OpenPgp keyring = keyrings.get(id);
        if (keyring == null) {
            keyring = new OpenPgp(new GpgEngine(context,id));
            JSONObject all=state.optJSONObject("contacts"), c=all==null ? null : all.optJSONObject(id);
            if(c!=null && c.has("local_fpr")) protectKeyring(id,c,keyring);
            keyrings.put(id, keyring);
        }
        return keyring;
    }
    private void protectKeyring(String id,JSONObject c,OpenPgp keyring) throws Exception {
        String encoded=c.optString("gpg_passphrase","");
        if(encoded.isEmpty()) {
            byte[] raw=new byte[32];random.nextBytes(raw);
            try { encoded=Base64.encodeToString(raw,Base64.NO_WRAP|Base64.NO_PADDING|Base64.URL_SAFE); }
            finally { java.util.Arrays.fill(raw,(byte)0); }
            c.put("gpg_passphrase",encoded).put("gpg_migration_pending",true);
            // This journal must be durable before changing any secret key.
            save();
            c=contacts().getJSONObject(id);
        }
        if(!encoded.matches("[A-Za-z0-9_-]{43}") || !encoded.equals(c.optString("gpg_passphrase"))) throw new Exception("Chave local indisponível");
        byte[] secret=encoded.getBytes(StandardCharsets.US_ASCII);
        try {
            if(c.optBoolean("gpg_migration_pending",true)) {
                String fpr=c.getString("local_fpr");
                // A migration can involve several GnuPG processes. Release the
                // backend monitor while it runs, but reject operations on this
                // particular relation until its durable journal is settled.
                if(!protecting.add(id)) throw new Exception("relação em preparação");
                final Throwable[] error=new Throwable[1];final boolean[] done=new boolean[1];
                boolean completed=false, interrupted=false;
                try {
                    Thread worker=new Thread(() -> {
                        try { keyring.protectSecretKeys(fpr,secret); }
                        catch(Throwable failure) { error[0]=failure; }
                        finally { synchronized(AndroidBackend.this) { done[0]=true; AndroidBackend.this.notifyAll(); } }
                    },"privmsg-gpg-protect");
                    worker.setDaemon(true);worker.start();
                    while(!done[0]) try { wait(); } catch(InterruptedException e) { interrupted=true; }
                    if(interrupted) { Thread.currentThread().interrupt(); throw new InterruptedException("Operação interrompida"); }
                    if(error[0]!=null) throw new Exception("Proteção de chave indisponível",error[0]);
                    c=contacts().getJSONObject(id);
                    if(!fpr.equals(c.optString("local_fpr")) || !encoded.equals(c.optString("gpg_passphrase"))) throw new Exception("Chave local indisponível");
                    c.put("gpg_migration_pending",false);save();completed=true;
                } finally {
                    protecting.remove(id);
                    if(!completed) keyrings.remove(id,keyring);
                }
            } else keyring.setPassphrase(secret);
        } finally { java.util.Arrays.fill(secret,(byte)0); }
    }
    private String newKeyPassphrase() {
        byte[] raw=new byte[32];random.nextBytes(raw);
        try { return Base64.encodeToString(raw,Base64.NO_WRAP|Base64.NO_PADDING|Base64.URL_SAFE); }
        finally { java.util.Arrays.fill(raw,(byte)0); }
    }
    private static String alias(JSONObject args) throws Exception {
        String a = args.getString("alias").trim();
        if (a.isEmpty() || a.length() > 80) throw new Exception("apelido inválido"); return a;
    }
    private static String readNickname(JSONObject value) {
        if (!value.has("nickname")) return null;
        Object nickname = value.opt("nickname");
        if (!(nickname instanceof String)) throw new IllegalArgumentException("apelido inválido");
        return RelationNickname.validate((String) nickname);
    }
    private String requestedNickname(JSONObject args) throws Exception {
        Object anonymous = args.opt("anonymous");
        if (args.has("anonymous") && !(anonymous instanceof Boolean)) throw new Exception("opção anônima inválida");
        if (Boolean.TRUE.equals(anonymous)) {
            if (args.has("nickname")) throw new Exception("escolha um apelido ou a opção anônima");
            JSONObject existing = contacts();
            for (int attempt = 0; attempt < 32; attempt++) {
                String adjective = ANONYMOUS_ADJECTIVES[random.nextInt(ANONYMOUS_ADJECTIVES.length)];
                String noun = ANONYMOUS_NOUNS[random.nextInt(ANONYMOUS_NOUNS.length)];
                if (adjective.equals(noun)) continue;
                String candidate = adjective + noun;
                boolean taken = false;
                for (java.util.Iterator<String> ids = existing.keys(); ids.hasNext();) {
                    if (candidate.equals(existing.getJSONObject(ids.next()).optString("local_nickname"))) {
                        taken = true;
                        break;
                    }
                }
                if (!taken) return candidate;
            }
            throw new Exception("não foi possível gerar um apelido");
        }
        return readNickname(args);
    }
    private static String signedNickname(JSONObject signed) throws Exception {
        if (!signed.has("nickname")) return null;
        String nickname = readNickname(signed);
        if (!nickname.equals(signed.opt("nickname"))) throw new IllegalArgumentException("apelido inválido");
        return nickname;
    }
    private static boolean matchesAcceptedNickname(JSONObject contact, String nickname) {
        // An older APK may have accepted this same join without persisting its
        // nickname. Its retry can still get a receipt without changing state.
        return !contact.optBoolean("join_nickname_checked") || java.util.Objects.equals(nickname, contact.opt("peer_nickname"));
    }
    /** The transport is fixed when the relation is created and is never
     * switched automatically; the UI shows it so the active mode is visible. */
    private String transportName(JSONObject c) {
        try {
            switch (protocolVersion(c)) {
                case 2: return "tor_restricted";
                case 3:
                    if(!negotiated(c)) return "nostr";
                    return c.optString("mailbox_endpoint").equals(mailboxRelay()) ? "nostr_mailbox" : "nostr_mailbox_paused";
                default: return "tor";
            }
        } catch (Exception invalid) { return "unknown"; }
    }
    private static int protocolVersion(JSONObject c) throws Exception {
        if (!c.has("protocol_v")) return 1;
        if (!(c.opt("protocol_v") instanceof Integer)) throw new Exception("versão inválida");
        int version=c.optInt("protocol_v");
        if (version!=1 && version!=2 && version!=3) throw new Exception("versão inválida");
        return version;
    }
    // 32 bytes encoded as unpadded Base32: the last character contains one
    // significant bit. This rejects alternate encodings of the same key.
    private static boolean validAuthKey(String key) {
        return key!=null && key.matches("[A-Z2-7]{51}[AQ]");
    }
    private static final String NOSTR_RELAY = "wss://relay.nostr.net";
    private static boolean validRelay(String relay) { return NOSTR_RELAY.equals(relay); }
    private static boolean validNostrKey(String key) { return key!=null && key.matches("[a-f0-9]{64}"); }
    private static String peerAddress(JSONObject c) throws Exception {
        return protocolVersion(c)==3 ? c.optString("peer_nostr","") : c.optString("peer_onion","");
    }
    private static boolean validInviteTransport(JSONObject body,int version) {
        return version==3 ? validNostrKey(body.optString("nostr","")) && validRelay(body.optString("relay",""))
            : OnionAddress.valid(body.optString("onion")) && (version!=2 || validAuthKey(body.optString("auth_private")));
    }
    private static String joinAddress(JSONObject message,int version,String author) throws Exception {
        if(version==3) {
            String key=message.optString("nostr","");
            if(!validNostrKey(key) || !key.equals(author)) throw new Exception("autor Nostr inválido");
            return key;
        }
        String onion=message.optString("onion","");
        if(!OnionAddress.valid(onion) || (version==2 && !validAuthKey(message.optString("auth_private","")))) throw new Exception("convite inválido");
        return onion;
    }
    private static String[] createAuthPair(Context context) throws Exception {
        String[] pair=ArtiBackend.generateClientAuth(context);
        if(pair==null || pair.length!=2 || !validAuthKey(pair[0]) || !validAuthKey(pair[1])) throw new Exception("autorização indisponível");
        return pair;
    }
    private JSONObject envelope(String id, JSONObject c, String type) throws Exception {
        return new JSONObject().put("v",protocolVersion(c)).put("conversation",id).put("sender",c.getString("local_fpr"))
                .put("recipient",c.getString("peer_fpr")).put("type",type).put("id",randomId());
    }
    private synchronized PeerTransport activate(String id) throws Exception {
        PeerTransport existing = connections.get(id);
        if (existing != null) {
            try { existing.address(); return existing; }
            catch (Exception unavailable) { closeOutsideMonitor(existing::close); connections.remove(id); }
        }
        JSONObject c=contacts().getJSONObject(id);
        int version=protocolVersion(c);
        PeerTransport candidate;
        if(version==2) {
            String localPublic=c.optString("local_auth_public","");
            String peerOnion=c.optString("peer_onion","");
            String peerPrivate=c.optString("peer_auth_private","");
            if(!validAuthKey(localPublic) || (peerOnion.isEmpty()!=peerPrivate.isEmpty()) || (!peerPrivate.isEmpty() && !validAuthKey(peerPrivate))) throw new Exception("autorização indisponível");
            candidate = new OnionTransport(new ArtiBackend(context,id,data -> receive(id,data,null),localPublic,
                peerOnion.isEmpty() ? null : peerOnion,peerPrivate.isEmpty() ? null : peerPrivate));
        } else if(version==3) {
            String relay=c.optString("relay",""), secret=c.optString("nostr_private","");
            String peer=c.optString("peer_nostr","");
            if(!validRelay(relay) || !validNostrKey(secret) || (!peer.isEmpty() && !validNostrKey(peer))) throw new Exception("identidade Nostr indisponível");
            candidate = new RelayTransport(new NostrBackend(context,id,relay,secret,peer.isEmpty() ? null : peer,
                (author,data) -> receive(id,data,author)));
        } else candidate = new OnionTransport(new ArtiBackend(context,id, data -> receive(id,data,null)));
        // Caller holds lifecycle, preventing block/end/another start until the
        // worker has really exited, even if the caller is interrupted.
        final Throwable[] failure = new Throwable[1];
        final boolean[] done = new boolean[1], cleanupFailed = new boolean[1];
        Thread starter = new Thread(() -> {
            try { candidate.start(); }
            catch (Throwable error) { failure[0] = error; try { candidate.close(); } catch (Throwable ignored) { cleanupFailed[0]=true; } }
            finally { synchronized (AndroidBackend.this) { done[0] = true; AndroidBackend.this.notifyAll(); } }
        }, "privmsg-onion-start");
        starter.setDaemon(true); starter.start();
        boolean interrupted = false;
        while (!done[0]) {
            try { wait(); } catch (InterruptedException e) { interrupted = true; }
        }
        interrupted |= Thread.interrupted();
        if (interrupted) {
            // Do not publish an invitation whose owner has gone away. Wait for
            // shutdown before permitting lifecycle operations on this key.
            try {
                if (failure[0] == null) closeCandidateOrRetain(id,candidate);
                else if(cleanupFailed[0]) connections.put(id,candidate);
            } catch(Exception closeFailure) {
                Thread.currentThread().interrupt(); throw closeFailure;
            }
            Thread.interrupted();
            throw new InterruptedException("Inicialização interrompida");
        }
        if (failure[0] != null) {
            if(cleanupFailed[0]) connections.put(id,candidate);
            if (failure[0] instanceof Exception) throw (Exception) failure[0];
            throw new Exception("Falha ao iniciar conexão", failure[0]);
        }
        if(version==3 || c.has("local_onion")) {
            final String actual;
            try { actual=candidate.address(); }
            catch(Exception unavailable) { closeCandidateOrRetain(id,candidate); throw unavailable; }
            String expected=c.optString(version==3 ? "local_nostr" : "local_onion","");
            if(!expected.equals(actual)) {
                closeCandidateOrRetain(id,candidate); throw new Exception("identidade local indisponível");
            }
        }
        connections.put(id, candidate); return candidate;
    }
    private void closeCandidateOrRetain(String id,PeerTransport candidate) throws Exception {
        try { closeOutsideMonitor(candidate::close); }
        catch(Exception failure) { connections.put(id,candidate); throw failure; }
    }
    // Caller holds lifecycle and this monitor. Keep lifecycle reserved until
    // close actually completes, but allow callbacks for other relations.
    private interface CloseOperation { void close() throws Exception; }
    private void closeOutsideMonitor(CloseOperation close) throws Exception {
        final boolean[] done=new boolean[1];
        final Throwable[] failure=new Throwable[1];
        Thread worker=new Thread(() -> {
            try { close.close(); } catch(Throwable error) { failure[0]=error; }
            finally { synchronized(AndroidBackend.this) { done[0]=true; AndroidBackend.this.notifyAll(); } }
        },"privmsg-onion-close");
        worker.setDaemon(true);worker.start();
        boolean interrupted=false;
        while(!done[0])try { wait(); } catch(InterruptedException e) { interrupted=true; }
        if(interrupted)Thread.currentThread().interrupt();
        if(failure[0]!=null) {
            if(failure[0] instanceof Exception) throw (Exception)failure[0];
            throw new Exception("Conexão não encerrada",failure[0]);
        }
    }
    private void closeAllConnections() throws Exception {
        java.util.Map<String,PeerTransport> current = new java.util.HashMap<>(connections);
        Exception first=null;
        for(java.util.Map.Entry<String,PeerTransport> entry:current.entrySet()) {
            try {
                closeOutsideMonitor(entry.getValue()::close);
                connections.remove(entry.getKey(),entry.getValue());
            } catch(Exception error) { if(first==null) first=error; }
        }
        if(first!=null) throw first;
    }
    private void restartOtherConnections(String excluded) throws Exception {
        JSONObject all = contacts();
        for (java.util.Iterator<String> it = all.keys(); it.hasNext();) {
            String other = it.next();
            if (!other.equals(excluded) && !all.getJSONObject(other).optBoolean("blocked")) schedulePump(other);
        }
    }
    // Called by the backend worker, never by Activity.onCreate: validating
    // legacy onion identities can involve several native subprocesses.
    private void ensureTransportRegistered() throws Exception {
        if (transportRegistered) return;
        java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        for (java.util.Iterator<String> it = contacts().keys(); it.hasNext();) {
            String id=it.next(); if(protocolVersion(contacts().getJSONObject(id))!=3) ids.add(id);
        }
        ArtiBackend.registerKnownRelations(context, ids);
        transportRegistered = true;
        // Restore listeners and queued work once, independent of UI polling.
        JSONObject all=contacts();
        for (java.util.Iterator<String> it=all.keys();it.hasNext();) {
            String id=it.next();
            JSONObject c = contacts().optJSONObject(id);
            if (c != null && !c.optBoolean("blocked")) schedulePump(id);
        }
    }
    @Override public JSONObject call(String action, JSONObject args) throws Exception {
        try {
            if ("mailbox_sync".equals(action)) return syncMailbox();
            if ("accept_selected_invite".equals(action) || "create_invite".equals(action) || "accept_invite".equals(action) || "create_invite_v2".equals(action) || "accept_invite_v2".equals(action) || "create_invite_v3".equals(action) || "accept_invite_v3".equals(action) || "block".equals(action) || "end".equals(action)) {
                synchronized (lifecycle) { synchronized (this) { return callLocked(action,args); } }
            }
            synchronized (this) { return callLocked(action,args); }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw interrupted;
        }
    }
    private JSONObject callLocked(String action, JSONObject args) throws Exception {
        ensureDurableState();
        if ("mailbox_settings".equals(action)) return okay().put("relay",mailboxRelay());
        if ("configure_mailbox".equals(action)) {
            String relay=args.getString("relay");
            if (!relay.isEmpty() && !MailboxTransport.validRelay(relay)) throw new Exception("Relay inválido");
            state.put("mailbox_relay",relay); save(); return okay();
        }
        if ("accept_selected_invite".equals(action)) {
            String code=InviteInput.normalize(args.optString("invite"));
            if(!InviteInput.looksComplete(code)) throw new PrivmsgBackend.InviteException("invalid");
            return acceptInvite(args,code.charAt(7)-'0',true);
        }
        ensureTransportRegistered();
        switch (action) {
            case "status": return status();
            case "show_invite": return showInvite(args.getString("relation"));
            case "create_profile": state.put("profile",true); save(); return okay();
            case "create_invite": return createInvite(alias(args),requestedNickname(args),1,null);
            case "accept_invite": return acceptInvite(args,1);
            case "create_invite_v2": return createInvite(alias(args),requestedNickname(args),2,null);
            case "accept_invite_v2": return acceptInvite(args,2);
            case "create_invite_v3": return createInvite(alias(args),requestedNickname(args),3,args.optString("relay",""));
            case "accept_invite_v3": return acceptInvite(args,3);
            case "get_conversation": return conversation(args.getString("relation"));
            case "confirm_fingerprints": return confirm(args.getString("relation"));
            case "retry_mailbox": return retryMailbox(args.getString("relation"),args.getString("id"));
            case "send_message": return sendMessage(args.getString("relation"), args.getString("text"), replyReference(args));
            case "edit_message": return editMessage(args.getString("relation"), args.getString("id"), args.getString("text"));
            case "mark_read": return markRead(args.getString("relation"), args.getJSONArray("items"));
            case "send_attachment": return sendAttachment(args.getString("relation"), args.getString("name"), args.getString("mime"), args.getString("uri"), null);
            case "send_voice": return sendVoice(args.getString("relation"), args.opt("audio"));
            case "preview_voice": return previewVoice(args.getString("relation"), args.getString("message"));
            case "audio_info": return audioInfo(args.getString("relation"), args.getString("message"));
            case "audio_chunk": return audioChunk(args.getString("relation"), args.getString("message"), args.opt("index"));
            case "save_attachment": return saveAttachment(args.getString("relation"), args.getString("id"), args.getString("uri"));
            case "delete_attachment": return deleteAttachment(args.getString("relation"), args.getString("id"));
            case "block": return block(args.getString("relation"));
            case "end": return end(args.getString("relation"));
            default: throw new Exception("ação inválida");
        }
    }
    private JSONObject status() throws Exception {
        expirePartialAttachments();
        JSONArray result = new JSONArray(); JSONObject all = contacts();
        for (java.util.Iterator<String> i = all.keys(); i.hasNext();) {
            String id=i.next(); JSONObject c=all.getJSONObject(id);
            if (initializing.contains(id)) continue;
            result.put(new JSONObject().put("id",id).put("alias",c.getString("alias")).put("state",contactState(id,c)).put("transport",transportName(c)));
        }
        return okay().put("profile",state.optBoolean("profile",false)).put("contacts",result);
    }
    private String contactState(String id,JSONObject c) {
        if (c.optBoolean("blocked")) return "blocked";
        if (c.optBoolean("key_changed")) return "key_changed";
        if (c.optBoolean("join_rejected")) return "invite_used";
        if (c.optBoolean("invite_expired")) return "invite_expired";
        if (c.optInt("protocol_v",1)!=3 && ArtiBackend.identityUnavailable(id)) return "identity_unavailable";
        if (c.has("invite_expires") && !c.optBoolean("invite_used")) return "awaiting_acceptance";
        if (acceptancePending(c)) return "awaiting_join";
        if (!hasComparisonFingerprints(c)) return "awaiting_identity";
        if (!c.optBoolean("local_verified")) return "ready_to_compare";
        if (!c.optBoolean("peer_verified")) return "awaiting_peer";
        return "verified";
    }
    private static boolean hasComparisonFingerprints(JSONObject c) {
        return c.optString("local_fpr", "").matches("(?:[A-F0-9]{40}|[A-F0-9]{64})")
            && c.optString("peer_fpr", "").matches("(?:[A-F0-9]{40}|[A-F0-9]{64})");
    }
    private static boolean acceptancePending(JSONObject c) {
        return c.has("accept_token") || c.has("pending_join");
    }
    private static byte[] inviteTokenHash(String token) throws Exception {
        if (token==null || !token.matches("[a-f0-9]{64}")) throw new Exception("convite inválido");
        return java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
    }
    private static boolean verifiedForTraffic(JSONObject c) {
        return !c.optBoolean("join_rejected") && !acceptancePending(c) && c.optBoolean("local_verified") && c.optBoolean("peer_verified");
    }
    private static JSONObject fresh(String label) throws Exception {
        return new JSONObject().put("alias",label).put("local_verified",false).put("peer_verified",false)
            .put("blocked",false).put("key_changed",false).put("messages",new JSONArray()).put("seen",new JSONObject());
    }
    private JSONObject createInvite(String label,String nickname,int version,String relay) throws Exception {
        if (!state.optBoolean("profile")) throw new Exception("perfil ausente");
        if (contacts().length() >= MAX_CONTACTS) throw new Exception("Limite de contatos atingido");
        String[] nostrPair=null;
        if(version==3) {
            if(!validRelay(relay)) throw new Exception("relay inválido");
            nostrPair=NostrBackend.generateKeys(context);
            if(nostrPair==null || nostrPair.length!=2 || !validNostrKey(nostrPair[0]) || !validNostrKey(nostrPair[1])) throw new Exception("identidade Nostr indisponível");
        }
        String id=randomId(); OpenPgp g=pgp(id); String generatedPass=newKeyPassphrase();
        g.setPassphrase(generatedPass.getBytes(StandardCharsets.US_ASCII)); String fpr=g.generate();
        JSONObject c=fresh(label).put("local_nickname",nickname).put("local_fpr",fpr).put("gpg_passphrase",generatedPass).put("gpg_migration_pending",true)
            .put("token",randomId()).put("invite_expires",now()+INVITE_AGE).put("invite_used",false);
        if(version==2) {
            String[] pair=createAuthPair(context);
            c.put("protocol_v",2).put("local_auth_public",pair[1]).put("grant_auth_private",pair[0]);
        }
        if(version==3) {
            c.put("protocol_v",3).put("nostr_private",nostrPair[0]).put("local_nostr",nostrPair[1]).put("relay",relay);
        }
        String token=c.getString("token"); long expires=c.getLong("invite_expires");
        initializing.add(id);
        try {
            // Generate the onion identity before making the relation durable,
            // so a crash cannot leave a contact whose identity never existed.
            if(version!=3) c.put("local_onion",ArtiBackend.createLocalIdentity(context,id));
            String generatedAddress=c.getString(version==3 ? "local_nostr" : "local_onion");
            contacts().put(id,c); save();
            protectKeyring(id,c,g);
            // Another callback may have failed to save and reloaded state while
            // the backend monitor was released for key protection.
            c=contacts().getJSONObject(id);
            if (!fpr.equals(c.optString("local_fpr")) || !secretEquals(token,c.optString("token")) || c.optLong("invite_expires")!=expires || c.optBoolean("invite_used",true) || c.optBoolean("blocked") || protocolVersion(c)!=version ||
                !generatedAddress.equals(c.optString(version==3 ? "local_nostr" : "local_onion","")) ||
                (version==2 && (!validAuthKey(c.optString("local_auth_public")) || !validAuthKey(c.optString("grant_auth_private"))))) throw new Exception("convite indisponível");
            JSONObject body=new JSONObject().put("v",version).put("conversation",id)
                .put("fingerprint",fpr).put("token",c.getString("token")).put("expires",c.getLong("invite_expires")).put("nickname",c.opt("local_nickname"));
            if(version==3) {
                if(!validNostrKey(c.optString("local_nostr","")) || !validRelay(c.optString("relay",""))) throw new Exception("identidade Nostr indisponível");
                if(!mailboxRelay().isEmpty()) { c.put("mailbox_endpoint",mailboxRelay()); advertiseMailbox(body,c); save(); }
                body.put("nostr",c.getString("local_nostr")).put("relay",c.getString("relay"));
            } else {
                if(!OnionAddress.valid(c.optString("local_onion",""))) throw new Exception("identidade onion indisponível");
                body.put("onion",c.getString("local_onion"));
            }
            if(version==2) body.put("auth_private",c.getString("grant_auth_private"));
            JSONObject wrapper=new JSONObject().put("public_key",b64(g.exportPublic(fpr))).put("signed",b64(g.sign(bytes(body),fpr)));
            String invite="privmsg"+version+":"+b64(bytes(wrapper));
            // Keep the exact invitation (encrypted state) so it can be shown again
            // until it is accepted, expires or the contact is ended.
            c.put("invite_text",invite); save(); schedulePump(id);
            return okay().put("invite",invite);
        } catch (Exception e) {
            JSONObject current=contacts().optJSONObject(id);
            if (current != null) { current.put("blocked",true); save(); }
            closeAllConnections();
            try { keyrings.remove(id); GpgEngine.deleteRelation(context,id); ArtiBackend.deleteRelation(context,id); contacts().remove(id); save(); }
            catch(Exception cleanup) { /* Keep blocked state for explicit cleanup. */ }
            finally { restartOtherConnections(id); }
            throw e;
        } finally { initializing.remove(id); }
    }
    private JSONObject acceptInvite(JSONObject args,int version) throws Exception {
        return acceptInvite(args,version,false);
    }
    private JSONObject acceptInvite(JSONObject args,int version,boolean requireConsent) throws Exception {
        String invite=InviteInput.normalize(args.getString("invite")), nickname=requestedNickname(args);
        if (!state.optBoolean("profile") || invite == null || !invite.startsWith("privmsg"+version+":") || invite.length()>180000) throw new PrivmsgBackend.InviteException("invalid");
        if (contacts().length() >= MAX_CONTACTS) throw new PrivmsgBackend.InviteException("contact_limit");
        JSONObject outer; byte[] pub; byte[] signed;
        try {
            outer=object(un64(invite.substring(9)));
            pub=un64(outer.getString("public_key"));
            signed=un64(outer.getString("signed"));
        } catch (IllegalArgumentException | org.json.JSONException invalid) {
            throw new PrivmsgBackend.InviteException("invalid");
        }
        // The signed body is first inspected in a throwaway keyring in OpenPgp; not trusted until verified.
        String scratch=randomId(); byte[] peeked; String verifiedPeer;
        try {
            GpgEngine scratchEngine=new GpgEngine(context, scratch);
            peeked=OpenPgp.peekSigned(scratchEngine, signed);
            OpenPgp scratchPgp=new OpenPgp(scratchEngine);
            verifiedPeer=scratchPgp.importPublic(pub);
            if (!java.util.Arrays.equals(peeked,scratchPgp.verifySigned(signed,verifiedPeer))) throw new PrivmsgBackend.InviteException("invalid");
        } catch (OpenPgp.AuthenticationFailure invalid) {
            throw new PrivmsgBackend.InviteException("invalid");
        }
        finally { GpgEngine.deleteRelation(context,scratch); }
        // A correctly signed body with malformed JSON is still an invalid
        // invitation, not a connection failure.
        JSONObject body; String id;
        try { body=object(peeked); id=body.getString("conversation"); }
        catch (Exception malformed) { throw new PrivmsgBackend.InviteException("invalid"); }
        if (!id.matches("[a-f0-9]{64}")) throw new PrivmsgBackend.InviteException("invalid");
        if (!(body.opt("v") instanceof Integer) || body.optInt("v")!=version || !verifiedPeer.equals(body.optString("fingerprint")) || !(body.opt("expires") instanceof Number) || body.optLong("expires")<=0 ||
            body.optLong("expires")>now()+INVITE_AGE+INVITE_CLOCK_SKEW || !body.optString("token").matches("[a-f0-9]{64}") ||
            !validInviteTransport(body,version)) throw new PrivmsgBackend.InviteException("invalid");
        if (contacts().has(id)) throw new PrivmsgBackend.InviteException("already_added");
        if (state.optJSONObject("ended") != null && state.optJSONObject("ended").optLong(id) > now()) throw new PrivmsgBackend.InviteException("ended");
        if (body.optLong("expires")<=now()) throw new PrivmsgBackend.InviteException("expired");
        if(requireConsent && version==3) {
            String mode=supportsMailbox(body) && !mailboxRelay().isEmpty() ? "nostr_mailbox" : "nostr";
            if(!mode.equals(args.optString("consent"))) return okay().put("consent",mode);
        }
        JSONObject c=null;
        try {
        OpenPgp g=pgp(id); String peer=g.importPublic(pub);
        byte[] verified=g.verifySigned(signed,peer);
        if (!java.util.Arrays.equals(peeked, verified)) throw new Exception("convite inválido");
        if (!(body.opt("v") instanceof Integer) || body.optInt("v")!=version || !id.equals(body.optString("conversation")) || !peer.equals(body.optString("fingerprint")) ||
            body.optLong("expires")<=now() || body.optLong("expires")>now()+INVITE_AGE+INVITE_CLOCK_SKEW ||
            !body.optString("token").matches("[a-f0-9]{64}") || !validInviteTransport(body,version)) throw new Exception("convite inválido");
        String peerNickname=signedNickname(body), label=peerNickname;
        if (label==null) label=args.has("alias") ? alias(args) : "Contato privado";
        String generatedPass=newKeyPassphrase();g.setPassphrase(generatedPass.getBytes(StandardCharsets.US_ASCII));
        String local=g.generate(); c=fresh(label).put("local_fpr",local).put("gpg_passphrase",generatedPass).put("gpg_migration_pending",true)
            .put("peer_fpr",peer).put("local_nickname",nickname).put("peer_nickname",peerNickname)
            .put("accept_token",body.getString("token")).put("accept_expires",body.getLong("expires"));
        if(version==3) {
            String[] pair=NostrBackend.generateKeys(context);
            if(pair==null || pair.length!=2 || !validNostrKey(pair[0]) || !validNostrKey(pair[1])) throw new Exception("identidade Nostr indisponível");
            c.put("protocol_v",3).put("nostr_private",pair[0]).put("local_nostr",pair[1]).put("relay",body.getString("relay"))
                .put("peer_nostr",body.getString("nostr"));
            if(supportsMailbox(body) && !mailboxRelay().isEmpty()) {
                c.put("mailbox_peer",true).put("mailbox_endpoint",mailboxRelay());
                if(hasCapability(body,MAILBOX_FILES_CAP)) c.put("mailbox_files",true);
            }
        } else c.put("peer_onion",body.getString("onion"));
        if(version==2) {
            String[] pair=createAuthPair(context);
            c.put("protocol_v",2).put("local_auth_public",pair[1]).put("grant_auth_private",pair[0]).put("peer_auth_private",body.getString("auth_private"));
        }
        initializing.add(id);
        contacts().put(id,c); save();
            protectKeyring(id,c,g);
            PeerTransport connection = activate(id);
            c=contacts().getJSONObject(id);
            if (!local.equals(c.optString("local_fpr")) || !peer.equals(c.optString("peer_fpr")) || !(version==3 ? body.getString("nostr") : body.getString("onion")).equals(peerAddress(c)) || c.optBoolean("blocked") || protocolVersion(c)!=version ||
                (version==2 && (!validAuthKey(c.optString("local_auth_public")) || !validAuthKey(c.optString("grant_auth_private")) || !body.getString("auth_private").equals(c.optString("peer_auth_private"))))) throw new Exception("contato indisponível");
            JSONObject join=envelope(id,c,"join").put("token",body.getString("token")).put("nickname",c.opt("local_nickname"));
            if(version==3) { join.put("nostr",connection.address()); advertiseMailbox(join,c); } else join.put("onion",connection.address());
            if(version==2) join.put("auth_private",c.getString("grant_auth_private"));
            byte[] cipher=g.seal(join,local,peer);
            JSONObject packet=new JSONObject().put("kind","join").put("public_key",b64(g.exportPublic(local))).put("payload",b64(cipher));
            c.put("pending_join",b64(bytes(packet))).put("join_id",join.getString("id")).put("join_expires",body.getLong("expires"));
            c.remove("accept_token");c.remove("accept_expires");
            if(version==2) c.remove("grant_auth_private");
            save();
            schedulePump(id); return okay().put("relation",id);
        } catch (Exception e) {
            JSONObject current=contacts().optJSONObject(id);
            // Once the verified acceptance journal is durable, a temporary Tor
            // or GnuPG failure must not destroy its keys. The delivery worker
            // can finish preparing the join after a restart or reconnection.
            if(current!=null && current.has("accept_token") && !current.optBoolean("blocked")) {
                schedulePump(id);return okay().put("relation",id);
            }
            if (current != null) { current.put("blocked",true); save(); }
            closeAllConnections();
            try { keyrings.remove(id); GpgEngine.deleteRelation(context,id); ArtiBackend.deleteRelation(context,id); contacts().remove(id); save(); }
            catch(Exception cleanup) { /* Keep blocked state for explicit cleanup. */ }
            finally { restartOtherConnections(id); }
            throw e;
        } finally { initializing.remove(id); }
    }

    private final Object mailboxSync = new Object();

    private String mailboxRelay() { return state.optString("mailbox_relay", ""); }

    private static boolean supportsMailbox(JSONObject body) {
        JSONArray caps = body.optJSONArray("capabilities");
        if (caps != null) for (int i=0; i<caps.length(); i++)
            if ("mailbox:v1".equals(caps.optString(i))) return true;
        return false;
    }
    private static void advertiseMailbox(JSONObject body, JSONObject c) throws Exception {
        if (c.has("mailbox_endpoint")) body.put("capabilities", new JSONArray().put("mailbox:v1").put(MAILBOX_FILES_CAP));
    }
    static final String MAILBOX_FILES_CAP = "mailbox-files:v1";
    private static boolean hasCapability(JSONObject body, String name) {
        JSONArray caps = body.optJSONArray(body.has("capabilities") ? "capabilities" : "caps");
        if (caps != null) for (int i=0; i<caps.length() && i<16; i++) if (name.equals(caps.optString(i))) return true;
        return false;
    }
    // Contacts paired before files existed learn the capability from any
    // authenticated mailbox text or receipt. Old clients ignore the field.
    private static JSONObject withMailboxCaps(JSONObject body) throws Exception {
        return body.put("caps", new JSONArray().put(MAILBOX_FILES_CAP));
    }
    private static boolean negotiated(JSONObject c) {
        return c.optInt("protocol_v") == 3 && c.has("mailbox_endpoint") && c.optBoolean("mailbox_peer");
    }
    private boolean mailboxActive(JSONObject c) {
        return negotiated(c) && c.optString("mailbox_endpoint").equals(mailboxRelay())
            && verifiedForTraffic(c) && !c.optBoolean("blocked") && !c.optBoolean("key_changed");
    }
    private static JSONObject table(JSONObject c, String key) throws Exception {
        if (!c.has(key)) c.put(key,new JSONObject());
        return c.getJSONObject(key);
    }
    private JSONObject retryMailbox(String relation,String target) throws Exception {
        JSONObject c=contact(relation);
        if (!mailboxActive(c)) throw new Exception("Caixa postal indisponível");
        JSONObject m=messageById(c.getJSONArray("messages"),target);
        if (m==null || !"out".equals(m.optString("direction")) || !m.has("mailbox_id")) throw new Exception("Mensagem indisponível");
        String logical=m.getString("mailbox_id");
        JSONObject fileJob=table(c,"mailbox_file_out").optJSONObject(logical);
        if (fileJob!=null) {
            // Relay copies may be gone after expiry, so every part is published
            // again with a renewed signed deadline; the recipient keeps the parts
            // it already validated and only fills the gaps.
            long created=now();
            fileJob.put("created",created).put("expires",created+QUEUE_AGE).put("publish",true).put("manifest",false)
                .put("stored",zeros(fileJob.getInt("parts")));
            m.remove("mailbox_issue"); m.put("delivery","queued").put("mailbox_stored",0); save();
            return okay();
        }
        JSONObject job=table(c,"mailbox_out").optJSONObject(logical);
        if (job==null) throw new Exception("Mensagem já entregue");
        // A retry renews the signed expiry, retaining both the logical and OpenPGP IDs.
        JSONObject message=withMailboxCaps(envelope(relation,c,"text").put("id",target).put("text",m.getString("text"))
            .put("created",now()).put("mailbox_id",logical));
        message.put("expires", message.getLong("created")+QUEUE_AGE);
        if(m.has("reply_to")) message.put("reply_to",m.getString("reply_to"));
        OpenPgp g=pgp(relation);
        // pgp() may release the monitor during key migration.
        if(contact(relation)!=c || !mailboxActive(c)) throw new Exception("Contato indisponível");
        job.put("cipher",b64(g.seal(message,c.getString("local_fpr"),c.getString("peer_fpr"))))
            .put("publish",true).put("expires",message.getLong("expires"));
        m.remove("mailbox_issue");
        save();
        return okay();
    }
    private void expireMailbox(String relation,JSONObject c) throws Exception {
        expireMailboxFiles(relation,c);
        JSONObject jobs=c.optJSONObject("mailbox_out");
        if(jobs==null) return;
        boolean changed=false;
        for(java.util.Iterator<String> it=jobs.keys();it.hasNext();) {
            JSONObject job=jobs.getJSONObject(it.next());
            if(job.optLong("expires")>now()) continue;
            JSONObject m=messageById(c.getJSONArray("messages"),job.optString("target"));
            if(m!=null && !"expired".equals(m.optString("mailbox_issue"))) {
                job.put("publish",false); m.put("mailbox_issue","expired"); changed=true;
            }
        }
        if(changed) save();
    }
    private JSONObject syncMailbox() throws Exception {
        synchronized(mailboxSync) {
            java.util.List<String> ids=new java.util.ArrayList<>();
            synchronized(this) {
                JSONObject all=contacts();
                for(java.util.Iterator<String> it=all.keys();it.hasNext();) {
                    String id=it.next();
                    if(mailboxActive(all.getJSONObject(id))) ids.add(id);
                }
            }
            boolean success=true;
            for(String id:ids) {
                try { syncMailboxRelation(id); } catch(InterruptedException stop) { throw stop; }
                catch(Exception unavailable) { success=false; }
            }
            return new JSONObject().put("ok",success);
        }
    }
    // Sessions are bounded; keep going while the previous one was saturated so
    // a large file drains in one WorkManager run instead of one part per wake.
    private void syncMailboxRelation(String relation) throws Exception {
        for(int round=0;round<12 && syncMailboxRound(relation);round++) { }
    }
    private boolean syncMailboxRound(String relation) throws Exception {
        final String local,peer,endpoint,secret;
        synchronized(this) {
            JSONObject c=contact(relation);
            if(!mailboxActive(c)) return false;
            endpoint=c.getString("mailbox_endpoint"); local=c.getString("local_nostr");
            peer=c.getString("peer_nostr"); secret=c.getString("nostr_private");
        }
        final java.util.Map<String,String[]> fileParts=new java.util.HashMap<>();
        return MailboxTransport.sync(NostrBackend.launch(context),endpoint,secret,local,peer,new MailboxTransport.Queue() {
            public boolean enabled() {
                synchronized(AndroidBackend.this) {
                    try { return mailboxActive(contact(relation)); }
                    catch(Exception unavailable) { return false; }
                }
            }
            public JSONObject outgoing() throws Exception {
                synchronized(AndroidBackend.this) {
                    JSONObject c=contact(relation), batch=new JSONObject();
                    if(!mailboxActive(c)) return batch;
                    expireMailbox(relation,c);
                    for (String name:new String[]{"mailbox_receipts","mailbox_out"}) {
                        JSONObject jobs=c.optJSONObject(name);
                        if (jobs==null) continue;
                        for(java.util.Iterator<String> it=jobs.keys();it.hasNext() && batch.length()<100;) {
                            String id=it.next(); JSONObject job=jobs.getJSONObject(id);
                            if (job.optBoolean("publish",true)) batch.put(id,job.getString("cipher"));
                        }
                    }
                    outgoingFileParts(relation,c,batch,fileParts);
                    return batch;
                }
            }
            public void result(String id,String cipher,boolean stored,String code) throws Exception {
                synchronized(AndroidBackend.this) {
                    JSONObject c=contact(relation);
                    JSONObject receipts=table(c,"mailbox_receipts");
                    JSONObject receipt=receipts.optJSONObject(id);
                    if(receipt!=null && cipher.equals(receipt.optString("cipher"))) {
                        if(!stored) throw new java.io.IOException("Publicação de recibo pendente");
                        receipts.remove(id); save();
                        return;
                    }
                    if(fileParts.containsKey(id)) { fileResult(c,fileParts.remove(id),stored,code); return; }
                    JSONObject job=table(c,"mailbox_out").optJSONObject(id);
                    if(job==null || !cipher.equals(job.optString("cipher"))) return;
                    JSONObject m=messageById(c.getJSONArray("messages"),job.getString("target"));
                    if(m==null) return;
                    if(stored) {
                        if("queued".equals(m.optString("delivery"))) m.put("delivery","awaiting_recipient");
                        m.remove("mailbox_issue"); job.put("publish",false);
                    } else if(!"relay_unavailable".equals(code)) {
                        m.put("mailbox_issue","rejected"); job.put("publish",false);
                    } else { throw new java.io.IOException("Relay indisponível"); }
                    save();
                }
            }
            public String receive(String logical,byte[] cipher) throws Exception {
                synchronized(AndroidBackend.this) { return receiveMailbox(relation,logical,cipher); }
            }
        });
    }
    private String queueMailboxReceipt(String relation, JSONObject c, OpenPgp g, String target, String logical,
                                     int level, long revision) throws Exception {
        JSONObject receipts=table(c,"mailbox_receipts");
        // Coalesce retransmissions while an equivalent receipt is still queued.
        for(java.util.Iterator<String> it=receipts.keys();it.hasNext();) {
            String previous=it.next();
            JSONObject pending=receipts.getJSONObject(previous);
            if(target.equals(pending.optString("target")) && pending.optInt("level")==level && pending.optLong("revision")==revision) return previous;
        }
        if(receipts.length()>=500) return null;
        JSONObject body=withMailboxCaps(envelope(relation,c,"mailbox_receipt").put("reference",target)
            .put("logical",logical).put("level",level).put("revision",revision));
        String id=body.getString("id").substring(0,32);
        receipts.put(id,new JSONObject().put("target",target).put("level",level).put("revision",revision)
            .put("cipher",b64(g.seal(body,c.getString("local_fpr"),c.getString("peer_fpr")))));
        return id;
    }
    // Revision zero is the original text. Mailbox v1 does not carry edits.
    static int mailboxReceiptLevel(JSONObject body) {
        Object level=body.opt("level"), revision=body.opt("revision");
        if(!(level instanceof Integer || level instanceof Long) || !(revision instanceof Integer || revision instanceof Long)
                || ((Number)revision).longValue()!=0) return 0;
        long value=((Number)level).longValue();
        return (value==1 || value==2) ? (int)value : 0;
    }
    private String receiveMailbox(String relation,String logical,byte[] cipher) throws Exception {
        OpenPgp g=pgp(relation);
        JSONObject c=contact(relation);
        if(!mailboxActive(c)) return null;
        String deleteAfterReceipt="";
        JSONObject body;
        try {
            body=g.open(cipher,c.getString("peer_fpr"),c.getString("local_fpr"),relation,
                new HashSet<>(java.util.Arrays.asList("text","mailbox_receipt","mailbox_file","mailbox_file_part")),3);
        } catch(OpenPgp.AuthenticationFailure invalid) { return null; }
        String full=body.getString("id");
        if(!logical.equals(full.substring(0,32))) return null;
        if(!c.optBoolean("mailbox_files") && hasCapability(body,MAILBOX_FILES_CAP)) { c.put("mailbox_files",true); save(); }
        if("mailbox_file".equals(body.getString("type"))) { String r=receiveFileManifest(relation,c,g,logical,body); syncPersistence(); return r; }
        if("mailbox_file_part".equals(body.getString("type"))) { String r=receiveFilePart(relation,c,g,logical,body); syncPersistence(); return r; }
        JSONArray history=c.getJSONArray("messages");
        if("mailbox_receipt".equals(body.getString("type"))) {
            int level=mailboxReceiptLevel(body); String target=body.optString("reference");
            if(level==0 || !target.matches("[0-9a-f]{64}") || !target.substring(0,32).equals(body.optString("logical"))) return null;
            JSONObject m=messageById(history,target);
            if(m!=null && "out".equals(m.optString("direction")) && m.has("mailbox_id") &&
                    m.getString("mailbox_id").equals(body.optString("logical"))) {
                if(!"displayed".equals(m.optString("delivery"))) m.put("delivery","delivered");
                if(level==2 && body.optLong("revision",-1)==m.optLong("edit_revision",0)) {
                    m.put("read",true).put("delivery","displayed");
                }
                m.remove("mailbox_issue"); table(c,"mailbox_out").remove(m.getString("mailbox_id"));
                table(c,"mailbox_file_out").remove(m.getString("mailbox_id")); m.remove("mailbox_stored"); save();
            }
        } else {
            if(!logical.equals(body.optString("mailbox_id"))) return null;
            JSONObject seen=table(c,"mailbox_seen");
            boolean fresh=!seen.has(logical);
            if(!fresh && !full.equals(seen.optString(logical))) return null;
            long created=body.optLong("created"), expires=body.optLong("expires");
            String text=body.getString("text");
            if(text.isEmpty() || text.getBytes(StandardCharsets.UTF_8).length>12000 || created>now()+86400 ||
                    expires!=created+QUEUE_AGE || (fresh && expires<=now())) return null;
            String reply=replyReference(body);
            if(full.equals(reply) || (fresh && messageById(history,full)!=null)) return null;
            deleteAfterReceipt=queueMailboxReceipt(relation,c,g,full,logical,1,0);
            if(deleteAfterReceipt==null) return null; // Drain queued receipts first; relay retains this wrap.
            boolean rotated=false;
            if(fresh) {
                JSONObject m=new JSONObject().put("id",full).put("direction","in").put("mailbox_id",logical).put("text",text);
                if(reply!=null) m.put("reply_to",reply);
                rotated=makeHistoryRoom(history); history.put(m); seen.put(logical,full);
            }
            save(); cleanupRotatedAttachments(rotated);
            if(fresh) MessageNotifications.received(context,relation);
        }
        syncPersistence();
        return deleteAfterReceipt;
    }

    // ---- Mailbox files (mailbox-files:v1) --------------------------------
    // A file travels as one OpenPGP-sealed manifest (name, MIME, size, part
    // count, SHA-256 of the plaintext) plus independently sealed parts of
    // MAILBOX_PART bytes. The relay sees only NIP-59 wraps of similar size.
    // Logical IDs are stable: manifest = message[:32], part i = H(manifest:i)[:32].
    static final int MAILBOX_PART = 16 * 1024;
    static final int MAILBOX_FILE_LIMIT = 8 * 1024 * 1024;
    private static final int MAILBOX_FILE_PARTS = MAILBOX_FILE_LIMIT / MAILBOX_PART;
    private static final int MAILBOX_FILES_IN = 8, MAILBOX_PARTS_PER_SESSION = 40;
    static int mailboxParts(long size) { return (int)Math.max(1,(size+MAILBOX_PART-1)/MAILBOX_PART); }
    static String mailboxPartId(String manifest,int index) throws Exception {
        return sha256Hex((manifest+":"+index).getBytes(StandardCharsets.US_ASCII)).substring(0,32);
    }
    private static String stagingId(String message) throws Exception {
        return sha256Hex(("privmsg-mailbox-staging:"+message).getBytes(StandardCharsets.US_ASCII));
    }
    private static String sha256Hex(byte[] data) throws Exception {
        byte[] d=java.security.MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder b=new StringBuilder(64); for(byte x:d) b.append(String.format(java.util.Locale.ROOT,"%02x",x&255)); return b.toString();
    }
    private static String zeros(int n) { char[] z=new char[n]; java.util.Arrays.fill(z,'0'); return new String(z); }
    private static int ones(String bits) { int n=0; for(int i=0;i<bits.length();i++) if(bits.charAt(i)=='1') n++; return n; }
    private static String setBit(String bits,int i) { return bits.substring(0,i)+"1"+bits.substring(i+1); }

    /** Read part i of an outgoing file from its 256 KiB encrypted chunks. */
    private byte[] readMailboxPart(String relation,String message,long size,int index) throws Exception {
        int per=AttachmentStore.CHUNK/MAILBOX_PART, chunkIndex=index/per;
        byte[] chunk=attachments.get(relation,message,chunkIndex);
        try {
            int expectedChunk=(int)Math.min(AttachmentStore.CHUNK,size-(long)chunkIndex*AttachmentStore.CHUNK);
            if(chunk.length!=expectedChunk) throw new Exception("arquivo inválido");
            int offset=(index%per)*MAILBOX_PART, length=(int)Math.min(MAILBOX_PART,size-(long)index*MAILBOX_PART);
            if(offset+length>chunk.length || length<=0) throw new Exception("arquivo inválido");
            return java.util.Arrays.copyOfRange(chunk,offset,offset+length);
        } finally { java.util.Arrays.fill(chunk,(byte)0); }
    }
    /** Seal the manifest and the next unstored parts; only relay-unconfirmed parts are resent. */
    private void outgoingFileParts(String relation,JSONObject c,JSONObject batch,java.util.Map<String,String[]> map) throws Exception {
        JSONObject jobs=c.optJSONObject("mailbox_file_out"); if(jobs==null) return;
        OpenPgp g=null; int added=0;
        java.util.List<String> stale=new java.util.ArrayList<>();
        for(java.util.Iterator<String> it=jobs.keys();it.hasNext();) {
            String logical=it.next(); JSONObject job=jobs.getJSONObject(logical);
            if(!job.optBoolean("publish",true)) continue;
            JSONObject m=messageById(c.getJSONArray("messages"),job.getString("target"));
            if(m==null) { stale.add(logical); continue; }
            if(g==null) { g=pgp(relation); c=contact(relation); }
            long size=m.getLong("size"); int parts=job.getInt("parts");
            if(!job.optBoolean("manifest")) {
                if(batch.length()>=100) break;
                JSONObject body=withMailboxCaps(envelope(relation,c,"mailbox_file").put("id",m.getString("id")).put("mailbox_id",logical)
                    .put("name",m.getString("name")).put("mime",m.getString("mime")).put("size",size).put("parts",parts)
                    .put("sha256",m.getString("sha256")).put("created",job.getLong("created")).put("expires",job.getLong("expires")));
                batch.put(logical,b64(g.seal(body,c.getString("local_fpr"),c.getString("peer_fpr"))));
                map.put(logical,new String[]{logical,"-1"});
            }
            String stored=job.getString("stored");
            for(int i=0;i<parts && added<MAILBOX_PARTS_PER_SESSION && batch.length()<100;i++) {
                if(stored.charAt(i)=='1') continue;
                String part=mailboxPartId(logical,i);
                byte[] data=readMailboxPart(relation,m.getString("id"),size,i);
                try {
                    JSONObject body=envelope(relation,c,"mailbox_file_part").put("id",part+randomId().substring(0,32)).put("mailbox_id",part)
                        .put("file",m.getString("id")).put("index",i).put("created",job.getLong("created")).put("expires",job.getLong("expires"))
                        .put("data",b64(data));
                    byte[] sealed=g.seal(body,c.getString("local_fpr"),c.getString("peer_fpr"));
                    if(sealed.length>28672) throw new Exception("parte excede o envelope");
                    batch.put(part,b64(sealed)); map.put(part,new String[]{logical,String.valueOf(i)}); added++;
                } finally { java.util.Arrays.fill(data,(byte)0); }
            }
            if(added>=MAILBOX_PARTS_PER_SESSION || batch.length()>=100) break;
        }
        for(String logical:stale) jobs.remove(logical);
        if(!stale.isEmpty()) save();
    }
    private void fileResult(JSONObject c,String[] ref,boolean stored,String code) throws Exception {
        JSONObject job=table(c,"mailbox_file_out").optJSONObject(ref[0]); if(job==null) return;
        JSONObject m=messageById(c.getJSONArray("messages"),job.getString("target")); if(m==null) return;
        if(!stored) {
            if("relay_unavailable".equals(code)) throw new java.io.IOException("Relay indisponível");
            m.put("mailbox_issue","rejected"); job.put("publish",false); save(); return;
        }
        int index=Integer.parseInt(ref[1]);
        if(index<0) job.put("manifest",true); else job.put("stored",setBit(job.getString("stored"),index));
        int done=ones(job.getString("stored"));
        m.put("mailbox_stored",done);
        // Every part is on the relay: A may now go offline. Still no ✓.
        if(job.optBoolean("manifest") && done==job.getInt("parts")) {
            job.put("publish",false);
            if("queued".equals(m.optString("delivery"))) m.put("delivery","awaiting_recipient");
        }
        save();
    }
    private void expireMailboxFiles(String relation,JSONObject c) throws Exception {
        boolean changed=false; long time=now();
        JSONObject jobs=c.optJSONObject("mailbox_file_out");
        if(jobs!=null) for(java.util.Iterator<String> it=jobs.keys();it.hasNext();) {
            JSONObject job=jobs.getJSONObject(it.next());
            if(job.optLong("expires")>time) continue;
            JSONObject m=messageById(c.getJSONArray("messages"),job.optString("target"));
            if(m!=null && !"expired".equals(m.optString("mailbox_issue"))) { job.put("publish",false); m.put("mailbox_issue","expired"); changed=true; }
        }
        JSONObject incoming=c.optJSONObject("mailbox_files_in");
        java.util.List<String[]> drop=new java.util.ArrayList<>();
        if(incoming!=null) for(java.util.Iterator<String> it=incoming.keys();it.hasNext();) {
            String message=it.next(); JSONObject r=incoming.getJSONObject(message);
            if(r.optLong("expires")<=time && !r.optBoolean("expired")) { r.put("expired",true).put("have",zeros(r.getInt("parts"))); drop.add(new String[]{message,String.valueOf(r.getInt("parts"))}); changed=true; }
        }
        if(changed) save();
        if(!drop.isEmpty()) {
            syncPersistence();
            for(String[] d:drop) attachments.delete(relation,stagingId(d[0]),Integer.parseInt(d[1]));
        }
    }
    private String receiveFileManifest(String relation,JSONObject c,OpenPgp g,String logical,JSONObject body) throws Exception {
        String message=body.getString("id");
        if(!logical.equals(body.optString("mailbox_id"))) return null;
        String name=attachmentName(body.optString("name")), mime=attachmentMime(body.optString("mime"));
        if(!name.equals(body.optString("name"))) return null;
        Object rawSize=body.opt("size"), rawParts=body.opt("parts");
        if(!(rawSize instanceof Integer || rawSize instanceof Long) || !(rawParts instanceof Integer)) return null;
        long size=((Number)rawSize).longValue(); int parts=(Integer)rawParts;
        long created=body.optLong("created"), expires=body.optLong("expires");
        String sha=body.optString("sha256");
        if(size<1 || size>MAILBOX_FILE_LIMIT || parts!=mailboxParts(size) || !sha.matches("[0-9a-f]{64}")
                || created>now()+86400 || expires!=created+QUEUE_AGE) return null;
        JSONArray history=c.getJSONArray("messages");
        JSONObject done=messageById(history,message);
        if(done!=null) {
            // Already complete: the earlier ✓ may have been lost.
            if(!"in".equals(done.optString("direction")) || !logical.equals(done.optString("mailbox_id"))) return null;
            String r=queueMailboxReceipt(relation,c,g,message,logical,1,0); save(); return r;
        }
        if(expires<=now()) return null;
        JSONObject incoming=table(c,"mailbox_files_in");
        JSONObject r=incoming.optJSONObject(message);
        if(r!=null) {
            if(!sha.equals(r.getString("sha256")) || size!=r.getLong("size") || !name.equals(r.getString("name")) || !mime.equals(r.getString("mime"))) return null;
            if(created>r.getLong("created")) {
                // A resend after expiry or corruption renews the deadline;
                // already validated parts are kept unless the file was corrupt.
                r.put("created",created).put("expires",expires).remove("expired");
                if(r.optBoolean("corrupt")) { r.remove("corrupt"); r.put("have",zeros(parts)); }
                save();
            }
            return "";
        }
        if(incoming.length()>=MAILBOX_FILES_IN || attachmentUsage()+size>ATTACHMENT_TOTAL) return null; // retained on the relay
        incoming.put(message,new JSONObject().put("logical",logical).put("name",name).put("mime",mime).put("size",size).put("parts",parts)
            .put("sha256",sha).put("created",created).put("expires",expires).put("have",zeros(parts)));
        save();
        return "";
    }
    private String receiveFilePart(String relation,JSONObject c,OpenPgp g,String logical,JSONObject body) throws Exception {
        String message=body.optString("file"); Object rawIndex=body.opt("index");
        if(!message.matches("[0-9a-f]{64}") || !(rawIndex instanceof Integer) || !logical.equals(body.optString("mailbox_id"))) return null;
        int index=(Integer)rawIndex; String manifest=message.substring(0,32);
        if(index<0 || index>=MAILBOX_FILE_PARTS || !logical.equals(mailboxPartId(manifest,index))) return null;
        JSONObject done=messageById(c.getJSONArray("messages"),message);
        if(done!=null) return "in".equals(done.optString("direction")) ? "" : null; // duplicate of a complete file
        JSONObject r=table(c,"mailbox_files_in").optJSONObject(message);
        if(r==null || r.optBoolean("expired")) return null; // manifest not yet processed: keep the wrap
        if(body.optLong("created")!=r.getLong("created") && body.optLong("expires")<=now()) return null;
        int parts=r.getInt("parts"); long size=r.getLong("size");
        if(index>=parts) return null;
        String have=r.getString("have");
        if(have.charAt(index)=='1') return ""; // duplicate part
        String encoded=body.optString("data");
        if(encoded.length()>((MAILBOX_PART+2)/3)*4) return null;
        byte[] data; try { data=un64(encoded); } catch(Exception invalid) { return null; }
        try {
            int expected=(int)Math.min(MAILBOX_PART,size-(long)index*MAILBOX_PART);
            if(data.length!=expected) return null;
            // Durable encrypted chunk first, then the bit: a crash in between only re-stores it.
            attachments.put(relation,stagingId(message),index,data);
        } finally { java.util.Arrays.fill(data,(byte)0); }
        have=setBit(have,index); r.put("have",have); save();
        if(ones(have)<parts) return "";
        return finishMailboxFile(relation,c,g,message,r);
    }
    /** Re-chunk staged parts into the normal store, verifying size and SHA-256 with bounded memory. */
    private String finishMailboxFile(String relation,JSONObject c,OpenPgp g,String message,JSONObject r) throws Exception {
        long size=r.getLong("size"); int parts=r.getInt("parts"), per=AttachmentStore.CHUNK/MAILBOX_PART;
        java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
        int chunks=partCount(size); boolean ok=true;
        byte[] buffer=new byte[AttachmentStore.CHUNK];
        try {
            for(int k=0;k<chunks && ok;k++) {
                int length=0;
                for(int i=k*per;i<Math.min(parts,(k+1)*per);i++) {
                    byte[] part=attachments.get(relation,stagingId(message),i);
                    try {
                        int expected=(int)Math.min(MAILBOX_PART,size-(long)i*MAILBOX_PART);
                        if(part.length!=expected) { ok=false; break; }
                        System.arraycopy(part,0,buffer,length,part.length); length+=part.length;
                    } finally { java.util.Arrays.fill(part,(byte)0); }
                }
                if(!ok) break;
                digest.update(buffer,0,length);
                attachments.put(relation,message,k,java.util.Arrays.copyOf(buffer,length));
            }
        } finally { java.util.Arrays.fill(buffer,(byte)0); }
        byte[] expectedHash=new byte[32];
        for(int i=0;i<32;i++) expectedHash[i]=(byte)Integer.parseInt(r.getString("sha256").substring(2*i,2*i+2),16);
        if(!ok || !java.security.MessageDigest.isEqual(digest.digest(),expectedHash)) {
            // Never release a damaged file. Keep the record so the UI can ask for a resend.
            attachments.delete(relation,message,chunks); attachments.delete(relation,stagingId(message),parts);
            r.put("corrupt",true).put("have",zeros(parts)); save();
            return "";
        }
        JSONArray history=c.getJSONArray("messages");
        String receipt=queueMailboxReceipt(relation,c,g,message,r.getString("logical"),1,0);
        if(receipt==null) { attachments.delete(relation,message,chunks); return null; } // receipts full: retry later
        boolean rotated=makeHistoryRoom(history);
        history.put(new JSONObject().put("id",message).put("type","attachment").put("direction","in").put("name",r.getString("name"))
            .put("mime",r.getString("mime")).put("size",size).put("mailbox_id",r.getString("logical")));
        table(c,"mailbox_files_in").remove(message);
        save(); syncPersistence();
        attachments.delete(relation,stagingId(message),parts);
        cleanupRotatedAttachments(rotated);
        MessageNotifications.received(context,relation);
        return receipt;
    }
    private static JSONArray incomingFileProgress(JSONObject c) throws Exception {
        JSONArray out=new JSONArray(); JSONObject in=c.optJSONObject("mailbox_files_in"); if(in==null) return out;
        for(java.util.Iterator<String> it=in.keys();it.hasNext();) {
            String id=it.next(); JSONObject r=in.getJSONObject(id);
            out.put(new JSONObject().put("id",id).put("name",r.getString("name")).put("mime",r.getString("mime")).put("size",r.getLong("size"))
                .put("parts",r.getInt("parts")).put("have",ones(r.getString("have")))
                .put("issue",r.optBoolean("corrupt") ? "corrupt" : r.optBoolean("expired") ? "expired" : ""));
        }
        return out;
    }

    private static boolean inviteAvailable(JSONObject c,long time) {
        return c.has("invite_text") && !c.optBoolean("invite_used",true) && !c.optBoolean("invite_expired")
            && !c.optBoolean("blocked") && c.optLong("invite_expires")>time;
    }
    private JSONObject showInvite(String id) throws Exception {
        JSONObject c=contact(id);
        if(!inviteAvailable(c,now())) throw new Exception("convite indisponível");
        return okay().put("invite",c.getString("invite_text")).put("expires",c.getLong("invite_expires"));
    }
    private JSONObject conversation(String id) throws Exception {
        JSONObject c=contact(id); expireMailbox(id,c);
        return okay().put("alias",c.getString("alias")).put("state",contactState(id,c)).put("transport",transportName(c))
            .put("local_nickname",c.opt("local_nickname")).put("peer_nickname",c.opt("peer_nickname"))
            .put("local_fingerprint",c.optString("local_fpr","")).put("peer_fingerprint",c.optString("peer_fpr",""))
            .put("local_verified",c.optBoolean("local_verified")).put("peer_verified",c.optBoolean("peer_verified"))
            .put("messages",c.getJSONArray("messages")).put("delivery_phases",deliveryPhases(id))
            .put("mailbox_incoming",incomingFileProgress(c)).put("mailbox_files",c.optBoolean("mailbox_files"))
            .put("invite_available",inviteAvailable(c,now()));
    }
    private JSONObject confirm(String id) throws Exception {
        JSONObject c=contact(id);
        if (c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || c.optBoolean("join_rejected")
                || acceptancePending(c) || (c.has("invite_expires") && !c.optBoolean("invite_used")) || !hasComparisonFingerprints(c))
            throw new Exception("contato indisponível");
        c.put("local_verified",true); save();
        // Transmission is scheduled separately to avoid declaring remote confirmation prematurely.
        schedulePump(id); return okay();
    }
    // A reply contains only the referenced ID; the preview is resolved locally.
    // Never trust or copy a peer-supplied quotation into the conversation.
    private static String replyReference(JSONObject message) throws Exception {
        if (!message.has("reply_to")) return null;
        Object value=message.get("reply_to");
        if (!(value instanceof String) || !((String)value).matches("[a-f0-9]{64}")) throw new Exception("referência inválida");
        return (String)value;
    }
    // The queue includes multipart attachments, which have no cipher field.
    // Unknown or incomplete outgoing states are kept rather than silently lost.
    private static boolean pending(JSONObject m) {
        return "out".equals(m.optString("direction")) &&
            (m.has("cipher") || "queued".equals(m.optString("delivery")));
    }
    private void ensureQueueSpace(JSONArray list) throws Exception {
        int count=0; boolean changed=false; long time=now();
        for(int i=0;i<list.length();i++) {
            JSONObject m=list.getJSONObject(i);
            if(!pending(m)) continue;
            if(m.has("expires") && m.optLong("expires")<=time) {
                m.remove("cipher"); m.remove("part_ids"); m.remove("next_part");
                m.put("delivery","expired"); changed=true;
            } else count++;
        }
        // Expiry must survive even if a later send fails or the queue stays full.
        if(changed) save();
        if(count>=MAX_PENDING) throw new Exception("limite da fila pendente");
    }
    private static boolean removable(JSONObject m) {
        if("queued".equals(m.optString("edit_delivery"))) return false;
        if(pending(m) || (m.has("mailbox_id") && "awaiting_recipient".equals(m.optString("delivery")))) return false;
        if("in".equals(m.optString("direction"))) return true;
        return "out".equals(m.optString("direction")) &&
            ("delivered".equals(m.optString("delivery")) || "displayed".equals(m.optString("delivery")) || "expired".equals(m.optString("delivery")));
    }
    // Call immediately before appending and saving. Never evict queued data.
    // Return true when encrypted attachment chunks may have become orphaned.
    private static boolean makeHistoryRoom(JSONArray list) throws Exception {
        boolean attachmentRemoved=false;
        while(list.length()>=MAX_HISTORY) {
            boolean removed=false;
            for(int i=0;i<list.length();i++) {
                JSONObject item=list.getJSONObject(i);
                if(removable(item)) {
                    attachmentRemoved |= "attachment".equals(item.optString("type"));
                    list.remove(i); removed=true; break;
                }
            }
            // A legacy state may already have 500 queued items. Keep them all
            // and accept new incoming data until that backlog is delivered.
            if(!removed) break;
        }
        return attachmentRemoved;
    }
    private void cleanupRotatedAttachments(boolean changed) {
        if(!changed) return;
        // Never remove chunks before the state removing their references is durable.
        // If cleanup fails, a later startup sweep will remove the orphaned chunks.
        try { syncPersistence(); sweepAttachments(); } catch(Exception ignored) { }
    }
    private JSONObject sendMessage(String id,String text,String replyTo) throws Exception {
        contact(id);
        OpenPgp g=pgp(id);
        // Migration releases this monitor; reacquire the durable contact before
        // constructing an envelope or retaining its message list.
        JSONObject c=contact(id); if (!verifiedForTraffic(c) || c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired")) throw new Exception("contato não verificado");
        if (text == null || text.isEmpty() || text.getBytes(StandardCharsets.UTF_8).length>12000) throw new Exception("mensagem inválida");
        JSONArray list=c.getJSONArray("messages"); ensureQueueSpace(list);
        if (replyTo != null) {
            boolean found=false;
            for(int i=0;i<list.length();i++) if(replyTo.equals(list.getJSONObject(i).optString("id"))) { found=true; break; }
            if (!found) throw new Exception("mensagem de referência indisponível");
        }
        long created=now();
        JSONObject m=envelope(id,c,"text").put("text",text).put("created",created).put("expires",created+QUEUE_AGE);
        if (replyTo != null) m.put("reply_to",replyTo);
        boolean mailbox=negotiated(c);
        if(mailbox) withMailboxCaps(m);
        String logical=m.getString("id").substring(0,32);
        if(mailbox) {
            if(!mailboxActive(c)) throw new Exception("Caixa postal desativada");
            if(table(c,"mailbox_out").length()>=MAX_PENDING) throw new Exception("Fila cheia");
            m.put("mailbox_id",logical);
        }
        byte[] cipher=g.seal(m,c.getString("local_fpr"),c.getString("peer_fpr"));
        JSONObject stored=new JSONObject().put("id",m.getString("id")).put("direction","out").put("text",text).put("delivery","queued").put("cipher",b64(cipher)).put("expires",m.getLong("expires"));
        if(mailbox) {
            stored.remove("cipher"); stored.remove("expires"); stored.put("mailbox_id",logical);
            table(c,"mailbox_out").put(logical,new JSONObject().put("target",m.getString("id")).put("expires",m.getLong("expires")).put("cipher",b64(cipher)));
        }
        if (replyTo != null) stored.put("reply_to",replyTo);
        boolean rotated=makeHistoryRoom(list);
        list.put(stored);
        save(); cleanupRotatedAttachments(rotated); if(!mailbox) schedulePump(id); return okay();
    }
    private static JSONObject messageById(JSONArray messages,String id) {
        if(messages!=null) for(int i=0;i<messages.length();i++) {
            JSONObject item=messages.optJSONObject(i);
            if(item!=null && id.equals(item.optString("id"))) return item;
        }
        return null;
    }
    // Expiry must not depend on a working Tor/relay connection. Caller holds
    // the backend monitor; save() restores durable state on a failed commit.
    private void pruneExpiredEdits(JSONObject c) throws Exception {
        JSONArray edits=c.optJSONArray("pending_edits"); if(edits==null) return;
        JSONArray messages=c.getJSONArray("messages"); boolean changed=false; long time=now();
        for(int i=edits.length()-1;i>=0;i--) {
            JSONObject edit=edits.getJSONObject(i), target=messageById(messages,edit.getString("target"));
            if(target!=null && target.has("cipher") && target.has("expires") && target.optLong("expires")<=time) {
                target.remove("cipher"); target.put("delivery","expired"); changed=true;
            }
            if(edit.optLong("expires")<=time || target==null || "expired".equals(target.optString("delivery"))) {
                edits.remove(i); changed=true;
                if(target!=null && target.optLong("edit_revision",0)==edit.getLong("revision")) target.put("edit_delivery","expired");
            }
        }
        if(changed) { if(edits.length()==0) c.remove("pending_edits"); save(); }
    }
    // Each edit has a separate signed envelope and authenticated receipt.
    // Keeping it out of the visible history also allows an older peer to keep
    // receiving ordinary text even if it doesn't understand edits.
    private JSONObject editMessage(String id,String target,String text) throws Exception {
        contact(id); OpenPgp g=pgp(id); JSONObject c=contact(id);
        if(!verifiedForTraffic(c) || c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired")) throw new Exception("contato não verificado");
        if(target==null || !target.matches("[a-f0-9]{64}") || text==null || text.isEmpty() || text.getBytes(StandardCharsets.UTF_8).length>12000) throw new Exception("mensagem inválida");
        JSONObject item=messageById(c.getJSONArray("messages"),target);
        if(item==null || !"out".equals(item.optString("direction")) || "attachment".equals(item.optString("type")) || !item.has("text") || "expired".equals(item.optString("delivery"))) throw new Exception("mensagem indisponível");
        if(item.has("mailbox_id")) throw new Exception("Edição indisponível para texto da caixa postal");
        if(text.equals(item.optString("text"))) return okay();
        pruneExpiredEdits(c);
        if("expired".equals(item.optString("delivery"))) throw new Exception("mensagem indisponível");
        JSONArray edits=c.optJSONArray("pending_edits");
        if(edits!=null && edits.length()>=MAX_PENDING) throw new Exception("limite da fila pendente");
        long rev=item.optLong("edit_revision",0)+1;
        if(rev<=0 || rev>1000000) throw new Exception("limite de edições");
        long created=now();
        JSONObject change=envelope(id,c,"text_edit").put("target",target).put("revision",rev).put("text",text).put("created",created).put("expires",created+QUEUE_AGE);
        byte[] cipher=g.seal(change,c.getString("local_fpr"),c.getString("peer_fpr"));
        if(edits==null) { edits=new JSONArray(); c.put("pending_edits",edits); }
        edits.put(new JSONObject().put("id",change.getString("id")).put("target",target).put("revision",rev).put("cipher",b64(cipher)).put("expires",change.getLong("expires")));
        item.put("text",text).put("edited",true).put("edit_revision",rev).put("edit_delivery","queued");
        item.remove("read");
        save(); schedulePump(id); return okay();
    }
    // Only the active UI may report the revisions it has actually displayed.
    // Group visible items into an authenticated event; the queue stores only
    // ciphertext in addition to the already-encrypted local state metadata.
    private JSONObject markRead(String id,JSONArray visible) throws Exception {
        if(visible==null || visible.length()>100) throw new Exception("lista inválida");
        contact(id); OpenPgp g=pgp(id); JSONObject c=contact(id);
        if(!verifiedForTraffic(c) || c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired")) throw new Exception("contato não verificado");
        pruneExpiredReads(c);
        JSONArray queue=c.optJSONArray("pending_reads");
        if(queue!=null && queue.length()>=MAX_PENDING) throw new Exception("fila de leitura cheia");
        JSONArray targets=new JSONArray(); java.util.ArrayList<JSONObject> marked=new java.util.ArrayList<>();
        java.util.HashSet<String> unique=new java.util.HashSet<>();
        JSONArray messages=c.getJSONArray("messages");
        for(int i=0;i<visible.length();i++) {
            JSONObject shown=visible.optJSONObject(i); if(shown==null) continue;
            String target=shown.optString("id",""); Object raw=shown.opt("revision"); long rev=shown.optLong("revision",-1);
            if(!target.matches("[a-f0-9]{64}") || !(raw instanceof Integer || raw instanceof Long) || rev<0 || rev>1000000 || !unique.add(target)) continue;
            JSONObject item=messageById(messages,target);
            if(item==null || !"in".equals(item.optString("direction")) || item.optLong("edit_revision",0)!=rev || item.optLong("read_marked_revision",-1)>=rev) continue;
            if(item.has("mailbox_id")) {
                if(!mailboxActive(c)) continue;
                if(queueMailboxReceipt(id,c,g,target,item.getString("mailbox_id"),2,rev)==null)
                    throw new Exception("Fila de recibos cheia");
                item.put("read_marked_revision",rev); save(); continue;
            }
            targets.put(new JSONObject().put("id",target).put("revision",rev)); marked.add(item);
        }
        if(targets.length()==0) return okay();
        long created=now(); JSONObject receipt=envelope(id,c,"read_receipt").put("items",targets).put("created",created).put("expires",created+QUEUE_AGE);
        byte[] cipher=g.seal(receipt,c.getString("local_fpr"),c.getString("peer_fpr"));
        if(queue==null) { queue=new JSONArray(); c.put("pending_reads",queue); }
        queue.put(new JSONObject().put("id",receipt.getString("id")).put("cipher",b64(cipher)).put("expires",receipt.getLong("expires")).put("items",targets));
        for(int i=0;i<marked.size();i++) marked.get(i).put("read_marked_revision",targets.getJSONObject(i).getLong("revision"));
        save(); schedulePump(id); return okay();
    }
    private void pruneExpiredReads(JSONObject c) throws Exception {
        JSONArray queue=c.optJSONArray("pending_reads"); if(queue==null) return;
        JSONArray messages=c.getJSONArray("messages"); boolean changed=false; long time=now();
        for(int i=queue.length()-1;i>=0;i--) {
            JSONObject receipt=queue.getJSONObject(i); if(receipt.optLong("expires")>time) continue;
            JSONArray items=receipt.optJSONArray("items");
            if(items!=null) for(int j=0;j<items.length();j++) {
                JSONObject ref=items.optJSONObject(j); if(ref==null) continue;
                JSONObject item=messageById(messages,ref.optString("id",""));
                if(item!=null && item.optLong("read_marked_revision",-1)==ref.optLong("revision",-2)) item.remove("read_marked_revision");
            }
            queue.remove(i); changed=true;
        }
        if(changed) { if(queue.length()==0) c.remove("pending_reads"); save(); }
    }
    private JSONObject block(String id) throws Exception {
        JSONObject c=contact(id); c.put("blocked",true); save(); cancelPump(id);
        PeerTransport connection=connections.get(id);
        if (connection!=null) { closeOutsideMonitor(connection::close); connections.remove(id,connection); }
        return okay();
    }
    private JSONObject end(String id) throws Exception {
        contact(id).put("blocked",true); save(); cancelPump(id);
        audioGrants.keySet().removeIf(key -> key.startsWith(id+":"));
        closeAllConnections();
        try {
            // closeAllConnections waits outside the monitor. A callback could
            // have left persistence uncertain while we waited; never delete a
            // keyring using stale state and then lose the relation tombstone.
            if (!contact(id).optBoolean("blocked")) throw new Exception("contato indisponível");
            keyrings.remove(id);
            authGates.remove(id);
            rejectionGates.remove(id);
            nostrJoinGates.remove(id);
            GpgEngine.deleteRelation(context,id);
            ArtiBackend.deleteRelation(context,id);
            JSONObject ended=state.optJSONObject("ended"); if(ended==null){ ended=new JSONObject(); state.put("ended",ended); }
            ended.put(id,now()+INVITE_AGE+INVITE_CLOCK_SKEW); contacts().remove(id); save(); sweepAttachments(); return okay();
        } finally { restartOtherConnections(id); }
    }
    // A timer only submits work; slow Tor/GPG calls never block the timer.
    // One slot per relation coalesces concurrent wakeups and keeps retries bounded.
    private static final java.util.concurrent.ScheduledThreadPoolExecutor DELIVERY_TIMER =
        new java.util.concurrent.ScheduledThreadPoolExecutor(1, task -> {
            Thread t = new Thread(task, "privmsg-delivery-timer"); t.setDaemon(true); return t;
        });
    private static final java.util.concurrent.ThreadPoolExecutor DELIVERY_WORKERS =
        new java.util.concurrent.ThreadPoolExecutor(0, 16, 60, java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.SynchronousQueue<>(), task -> {
                Thread t = new Thread(task, "privmsg-delivery"); t.setDaemon(true); return t;
            });
    static { DELIVERY_TIMER.setRemoveOnCancelPolicy(true); }
    private static final long RETRY_MIN_MS = 5000, RETRY_MAX_MS = 300000;
    private static final long RETRY_TOR_PENDING_BASE_MS = 60000, RETRY_TOR_PENDING_MAX_MS = 72000;
    private static final class PumpSlot {
        java.util.concurrent.ScheduledFuture<?> timer;
        boolean running, requested;
        int failures;
    }
    private final java.util.Map<String, PumpSlot> delivery = new java.util.HashMap<>();

    // Observation only: never persisted or used to decide trust, retries or
    // delivery. A lost process/connection simply returns an item to the queue.
    private static final class DeliveryAttempt { String phase="sending"; }
    private final java.util.Map<String,java.util.Map<String,DeliveryAttempt>> deliveryAttempts=new java.util.HashMap<>();
    private synchronized DeliveryAttempt beginDelivery(String relation,String message) {
        DeliveryAttempt attempt=new DeliveryAttempt();
        deliveryAttempts.computeIfAbsent(relation,ignored -> new java.util.HashMap<>()).put(message,attempt);
        return attempt;
    }
    private synchronized void submittedDelivery(String relation,String message,DeliveryAttempt attempt) {
        java.util.Map<String,DeliveryAttempt> attempts=deliveryAttempts.get(relation);
        if(attempts!=null && attempts.get(message)==attempt) attempt.phase="awaiting_ack";
    }
    private synchronized void finishDelivery(String relation,String message,DeliveryAttempt attempt) {
        java.util.Map<String,DeliveryAttempt> attempts=deliveryAttempts.get(relation);
        if(attempts!=null && attempts.get(message)==attempt) {
            attempts.remove(message); if(attempts.isEmpty()) deliveryAttempts.remove(relation);
        }
    }
    private synchronized JSONObject deliveryPhases(String relation) throws Exception {
        JSONObject result=new JSONObject(); java.util.Map<String,DeliveryAttempt> attempts=deliveryAttempts.get(relation);
        if(attempts!=null) for(java.util.Map.Entry<String,DeliveryAttempt> entry:attempts.entrySet()) result.put(entry.getKey(),entry.getValue().phase);
        return result;
    }

    private synchronized void cancelPump(String id) {
        deliveryAttempts.remove(id);
        PumpSlot slot = delivery.remove(id);
        if (slot != null && slot.timer != null) slot.timer.cancel(false);
    }
    private synchronized void schedulePump(String id) {
        if (stateUncertain) return;
        JSONObject all=state.optJSONObject("contacts");
        JSONObject c=all == null ? null : all.optJSONObject(id);
        if (c == null || c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || c.optBoolean("join_rejected")) return;
        PumpSlot slot=delivery.get(id);
        if (slot==null) { slot=new PumpSlot(); delivery.put(id,slot); }
        slot.failures=0;
        if (slot.running) { slot.requested=true; return; }
        if (slot.timer!=null) slot.timer.cancel(false);
        queuePump(id,slot,0);
    }
    // Caller holds this monitor. Stale callbacks cannot restart a blocked relation.
    private void queuePump(String id, PumpSlot slot, long delay) {
        slot.timer=DELIVERY_TIMER.schedule(() -> {
            synchronized (AndroidBackend.this) {
                if (delivery.get(id)!=slot || slot.running) return;
                slot.timer=null; slot.running=true;
                try { DELIVERY_WORKERS.execute(() -> runPump(id,slot)); }
                catch (java.util.concurrent.RejectedExecutionException busy) {
                    slot.running=false; queuePump(id,slot,RETRY_MIN_MS);
                }
            }
        },delay,java.util.concurrent.TimeUnit.MILLISECONDS);
    }
    private void runPump(String id, PumpSlot slot) {
        boolean failed=false;
        try { pump(id); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); failed=true; }
        catch (Exception retryLater) { failed=true; }
        synchronized (this) {
            if (delivery.get(id)!=slot) return;
            slot.running=false;
            if (stateUncertain) { queuePump(id,slot,RETRY_MIN_MS); return; }
            JSONObject all=state.optJSONObject("contacts");
            JSONObject c=all==null ? null : all.optJSONObject(id);
            if (c==null || c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || c.optBoolean("join_rejected")) { cancelPump(id); return; }
            if (slot.requested) { slot.requested=false; slot.failures=0; queuePump(id,slot,0); return; }
            boolean pendingWork=failed || hasPendingWork(c);
            if (!pendingWork) { slot.failures=0; queuePump(id,slot,RETRY_MAX_MS); return; }
            long delay=retryDelayMillis(c,slot.failures,now());
            slot.failures=Math.min(slot.failures+1,6);
            queuePump(id,slot,delay);
        }
    }
    private static long retryDelayMillis(JSONObject c,int failures,long time) {
        boolean expedited=hasPendingTorDelivery(c,time);
        long cap=expedited ? RETRY_TOR_PENDING_BASE_MS : RETRY_MAX_MS;
        long ceiling=expedited ? RETRY_TOR_PENDING_MAX_MS : RETRY_MAX_MS;
        long base=Math.min(cap, RETRY_MIN_MS << Math.min(failures,6));
        long spread=Math.min(base/5,ceiling-base);
        return base + java.util.concurrent.ThreadLocalRandom.current().nextLong(spread+1);
    }
    private static boolean hasPendingTorDelivery(JSONObject c,long time) {
        int version=c.optInt("protocol_v",1);
        if ((version!=1 && version!=2) || !verifiedForTraffic(c)) return false;
        JSONArray messages=c.optJSONArray("messages");
        if (messages==null) return false;
        for(int i=0;i<messages.length();i++) {
            JSONObject message=messages.optJSONObject(i);
            if (message!=null && !message.has("mailbox_id") && pending(message)
                    && (!message.has("expires") || message.optLong("expires")>time)) return true;
        }
        return false;
    }
    private boolean hasPendingWork(JSONObject c) {
        if(c.optBoolean("invite_expired") || c.optBoolean("join_rejected")) return false;
        if (acceptancePending(c) || c.optBoolean("local_verified") && !c.optBoolean("peer_notified")) return true;
        if (verifiedForTraffic(c) && (c.has("pending_nickname_update") || isLegacyAnonymous(c.optString("local_nickname")))) return true;
        JSONArray edits=c.optJSONArray("pending_edits");
        if(verifiedForTraffic(c) && edits!=null && edits.length()>0) return true;
        JSONArray reads=c.optJSONArray("pending_reads");
        if(verifiedForTraffic(c) && reads!=null && reads.length()>0) return true;
        JSONArray messages=c.optJSONArray("messages");
        if (messages!=null) for(int i=0;i<messages.length();i++) {
            JSONObject m=messages.optJSONObject(i);
            if (m!=null && !m.has("mailbox_id") && pending(m)) return true;
        }
        return false;
    }
    private static boolean isLegacyAnonymous(String name) {
        return name != null && name.matches("Anônimo [0-9a-f]{8}");
    }

    // The state created before 0.7.3 did not retain the anonymous choice.
    // A name matching its generated format is therefore the only available hint.
    private synchronized JSONObject prepareNicknameMigration(String id) throws Exception {
        JSONObject c=contact(id);
        if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired")
                || !verifiedForTraffic(c)) return new JSONObject(c.toString());
        String old=c.optString("local_nickname","");
        if(isLegacyAnonymous(old) && !c.has("pending_nickname_update")) {
            String nickname=requestedNickname(new JSONObject().put("anonymous",true));
            c.put("pending_nickname_update",new JSONObject().put("id",randomId()).put("old",old).put("nickname",nickname));
            c.put("local_nickname",nickname);
            save();
        }
        return new JSONObject(c.toString());
    }
    private boolean expireAcceptance(JSONObject c) throws Exception {
        if(!((c.has("accept_token") && c.optLong("accept_expires")<=now())
            || (c.has("pending_join") && c.has("join_expires") && c.optLong("join_expires")<=now()))) return false;
        c.remove("accept_token");c.remove("accept_expires");c.remove("pending_join");c.remove("join_id");c.remove("join_expires");c.remove("grant_auth_private");
        c.put("invite_expired",true);c.remove("invite_text");save();return true;
    }
    // Acknowledged text messages can be committed in small batches: if the
    // process stops first, the recipient's durable deduplication makes a
    // resend safe. No recipient acknowledgement or attachment data is batched.
    private static final int DELIVERY_BATCH_SIZE = 4;
    private static void requestDeletion(PeerTransport transport) {
        // Failure to delete at a relay does not undo an authenticated receipt.
        try { transport.acknowledge(); } catch(Exception ignored) { }
    }
    private static void cancelResponse(PeerTransport transport) {
        try { transport.cancel(); } catch(Exception ignored) { }
    }
    private void sendPendingReads(String id,JSONObject snapshot,OpenPgp g,PeerTransport network) throws Exception {
        while(true) {
            JSONObject receipt;
            synchronized(this) {
                JSONObject current=contact(id); JSONArray queue=current.optJSONArray("pending_reads");
                if(current.optBoolean("blocked") || current.optBoolean("key_changed") || !verifiedForTraffic(current) ||
                   !snapshot.getString("local_fpr").equals(current.optString("local_fpr")) || !snapshot.getString("peer_fpr").equals(current.optString("peer_fpr")) ||
                   !peerAddress(snapshot).equals(peerAddress(current)) || queue==null || queue.length()==0) return;
                receipt=new JSONObject(queue.getJSONObject(0).toString());
            }
            JSONObject packet=new JSONObject().put("kind","message").put("payload",receipt.getString("cipher"));
            authenticatedResponse(network,snapshot,id,bytes(packet),g,Collections.singleton("ack"),receipt.getString("id"));
            boolean saved=false;
            try { synchronized(this) {
                JSONObject current=contact(id); JSONArray queue=current.optJSONArray("pending_reads");
                if(current.optBoolean("blocked") || current.optBoolean("key_changed") || !verifiedForTraffic(current) ||
                   !snapshot.getString("local_fpr").equals(current.optString("local_fpr")) || !snapshot.getString("peer_fpr").equals(current.optString("peer_fpr")) ||
                   !peerAddress(snapshot).equals(peerAddress(current)) || queue==null || queue.length()==0 ||
                   !receipt.getString("id").equals(queue.getJSONObject(0).optString("id")) || !receipt.getString("cipher").equals(queue.getJSONObject(0).optString("cipher"))) return;
                queue.remove(0); if(queue.length()==0) current.remove("pending_reads"); save(); saved=true;
            } if(saved) requestDeletion(network); } finally { cancelResponse(network); }
        }
    }
    private void sendPendingEdits(String id,JSONObject snapshot,OpenPgp g,PeerTransport network) throws Exception {
        while(true) {
            JSONObject edit;
            synchronized(this) {
                JSONObject current=contact(id); JSONArray pending=current.optJSONArray("pending_edits");
                if(current.optBoolean("blocked") || current.optBoolean("key_changed") || !verifiedForTraffic(current) ||
                   !snapshot.getString("local_fpr").equals(current.optString("local_fpr")) || !snapshot.getString("peer_fpr").equals(current.optString("peer_fpr")) ||
                   !peerAddress(snapshot).equals(peerAddress(current)) || pending==null || pending.length()==0) return;
                edit=new JSONObject(pending.getJSONObject(0).toString());
                JSONObject target=messageById(current.getJSONArray("messages"),edit.getString("target"));
                if(target==null || "expired".equals(target.optString("delivery")) || edit.optLong("expires")<=now()) {
                    pending.remove(0);
                    if(target!=null && target.optLong("edit_revision",0)==edit.getLong("revision")) target.put("edit_delivery","expired");
                    if(pending.length()==0) current.remove("pending_edits");
                    save(); continue;
                }
                // Even if the first ciphertext reached the recipient while its
                // ACK was lost, resend it unchanged until its ACK is durable.
                if(!"delivered".equals(target.optString("delivery")) && !"displayed".equals(target.optString("delivery"))) return;
            }
            JSONObject packet=new JSONObject().put("kind","message").put("payload",edit.getString("cipher"));
            authenticatedResponse(network,snapshot,id,bytes(packet),g,Collections.singleton("ack"),edit.getString("id"));
            boolean saved=false;
            try { synchronized(this) {
                JSONObject current=contact(id); JSONArray pending=current.optJSONArray("pending_edits");
                if(current.optBoolean("blocked") || current.optBoolean("key_changed") || !verifiedForTraffic(current) ||
                   !snapshot.getString("local_fpr").equals(current.optString("local_fpr")) || !snapshot.getString("peer_fpr").equals(current.optString("peer_fpr")) ||
                   !peerAddress(snapshot).equals(peerAddress(current)) || pending==null || pending.length()==0 ||
                   !edit.getString("id").equals(pending.getJSONObject(0).optString("id")) || !edit.getString("cipher").equals(pending.getJSONObject(0).optString("cipher"))) return;
                pending.remove(0);
                JSONObject target=messageById(current.getJSONArray("messages"),edit.getString("target"));
                if(target!=null && target.optLong("edit_revision",0)==edit.getLong("revision")) target.put("edit_delivery","delivered");
                if(pending.length()==0) current.remove("pending_edits");
                save(); saved=true;
            } if(saved) requestDeletion(network); } finally { cancelResponse(network); }
        }
    }
    private JSONObject authenticatedResponse(PeerTransport network,JSONObject contact,String id,byte[] packet,OpenPgp g,Set<String> types,String reference) throws Exception {
        return authenticatedResponse(network,contact,id,packet,g,types,reference,null);
    }
    private JSONObject authenticatedResponse(PeerTransport network,JSONObject contact,String id,byte[] packet,OpenPgp g,Set<String> types,String reference,String messageId) throws Exception {
        boolean valid=false;
        DeliveryAttempt attempt=messageId==null ? null : beginDelivery(id,messageId);
        try {
            JSONObject response=object(attempt==null ? network.send(peerAddress(contact),packet)
                : network.send(peerAddress(contact),packet,() -> submittedDelivery(id,messageId,attempt)));
            JSONObject ack=g.open(un64(response.getString("payload")),contact.getString("peer_fpr"),contact.getString("local_fpr"),id,types,protocolVersion(contact));
            if(!reference.equals(ack.optString("reference"))) throw new Exception("recibo inválido");
            valid=true;
            return ack;
        } finally {
            // Do not retain an invalid request, and never report it delivered.
            if(!valid) cancelResponse(network);
            if(attempt!=null) finishDelivery(id,messageId,attempt);
        }
    }
    private static final class DeliveryUpdate {
        final String id, cipher, delivery;
        DeliveryUpdate(String id, String cipher, String delivery) {
            this.id=id; this.cipher=cipher; this.delivery=delivery;
        }
    }
    private synchronized boolean flushDeliveries(String id,JSONObject snapshot,java.util.List<DeliveryUpdate> updates) throws Exception {
        if(updates.isEmpty()) return false;
        ensureDurableState();
        JSONObject all=state.optJSONObject("contacts"), current=all==null ? null : all.optJSONObject(id);
        if(current==null || initializing.contains(id) || current.optBoolean("blocked") || current.optBoolean("key_changed")
                || !current.optBoolean("local_verified") || !current.optBoolean("peer_verified")
                || !snapshot.optString("local_fpr").equals(current.optString("local_fpr"))
                || !snapshot.optString("peer_fpr").equals(current.optString("peer_fpr"))
                || !peerAddress(snapshot).equals(peerAddress(current))) {
            updates.clear(); return false;
        }
        JSONArray messages=current.getJSONArray("messages"); boolean changed=false;
        for(DeliveryUpdate update:updates) for(int n=0;n<messages.length();n++) {
            JSONObject item=messages.getJSONObject(n);
            if(update.id.equals(item.optString("id")) && "out".equals(item.optString("direction"))
                    && update.cipher.equals(item.optString("cipher"))) {
                item.remove("cipher"); item.put("delivery",update.delivery); changed=true; break;
            }
        }
        try { if(changed) save(); }
        catch(Exception failure) { updates.clear(); throw failure; }
        updates.clear();
        return changed;
    }
    private void pump(String id) throws Exception {
        JSONObject c; PeerTransport network;
        synchronized (lifecycle) { synchronized (this) {
            c=contact(id);
            if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || c.optBoolean("join_rejected")) return;
            if(expireAcceptance(c)) return;
            pruneExpiredEdits(c);
            pruneExpiredReads(c);
            c=prepareNicknameMigration(id);
            network=activate(id);
            // activate waits outside this monitor while Tor starts. Another
            // callback can reload or change state in that interval.
            c=contact(id);
            if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || c.optBoolean("join_rejected")) return;
            syncPersistence();
            c=new JSONObject(c.toString());
        } }
        if (peerAddress(c).isEmpty()) return;
        OpenPgp g=pgp(id);
        synchronized(this) {
            JSONObject current=contact(id);
            if(current.optBoolean("blocked") || current.optBoolean("key_changed") || current.optBoolean("invite_expired") || current.optBoolean("join_rejected")) return;
            if(expireAcceptance(current)) return;
            c=new JSONObject(current.toString());
        }
        if (peerAddress(c).isEmpty()) return;
        int version=protocolVersion(c);
        if(version==2) {
            String key=c.optString("peer_auth_private","");
            if(!validAuthKey(key)) throw new Exception("autorização indisponível");
            network.setPeerAuth(c.getString("peer_onion"),key);
        }
        if(version==3) network.setPeer(peerAddress(c));
        if(c.has("accept_token") && !c.has("pending_join")) {
            String token=c.getString("accept_token");long expires=c.optLong("accept_expires");
            if(!token.matches("[a-f0-9]{64}") || expires<=now()) throw new Exception("convite expirado");
            JSONObject join=envelope(id,c,"join").put("token",token).put("nickname",c.opt("local_nickname"));
            if(version==3) { join.put("nostr",network.address()); advertiseMailbox(join,c); } else join.put("onion",network.address());
            if(version==2) {
                String grant=c.optString("grant_auth_private","");
                if(!validAuthKey(grant)) throw new Exception("autorização indisponível");
                join.put("auth_private",grant);
            }
            byte[] sealed=g.seal(join,c.getString("local_fpr"),c.getString("peer_fpr"));
            JSONObject packet=new JSONObject().put("kind","join").put("public_key",b64(g.exportPublic(c.getString("local_fpr")))).put("payload",b64(sealed));
            synchronized(this) {
                JSONObject current=contact(id);
                if(current.optBoolean("blocked") || current.optBoolean("key_changed") || current.has("pending_join")
                    || !secretEquals(token,current.optString("accept_token")) || expires!=current.optLong("accept_expires") || expires<=now()
                    || !c.getString("local_fpr").equals(current.optString("local_fpr")) || !c.getString("peer_fpr").equals(current.optString("peer_fpr")))
                    throw new Exception("contato indisponível");
                current.put("pending_join",b64(bytes(packet))).put("join_id",join.getString("id")).put("join_expires",expires);
                current.remove("accept_token");current.remove("accept_expires");if(version==2)current.remove("grant_auth_private");
                save();c=new JSONObject(current.toString());
            }
        }
        if (c.has("pending_join")) {
            JSONObject ack=authenticatedResponse(network,c,id,un64(c.getString("pending_join")),g,new java.util.HashSet<>(java.util.Arrays.asList("joined","join_rejected")),c.getString("join_id"));
            boolean rejected=false;
            try { synchronized (this) {
                JSONObject current=contact(id);
                if(current.optBoolean("blocked") || current.optBoolean("key_changed") || current.optBoolean("invite_expired")
                    || current.optBoolean("join_rejected") || protocolVersion(current)!=version
                    || !c.getString("local_fpr").equals(current.optString("local_fpr")) || !c.getString("peer_fpr").equals(current.optString("peer_fpr"))
                    || !c.getString("join_id").equals(current.optString("join_id")) || !c.getString("pending_join").equals(current.optString("pending_join"))) return;
                current.remove("pending_join");current.remove("join_expires");
                if ("join_rejected".equals(ack.optString("type"))) {
                    current.put("join_rejected",true).put("invite_used",true); current.remove("invite_text");
                    current.remove("grant_auth_private");
                    save(); cancelPump(id); rejected=true;
                } else {
                    if(version==3 && current.has("mailbox_endpoint"))
                    { current.put("mailbox_peer",current.optBoolean("mailbox_peer") && supportsMailbox(ack));
                        if(current.optBoolean("mailbox_peer") && hasCapability(ack,MAILBOX_FILES_CAP)) current.put("mailbox_files",true); }
                    current.put("joined",true); save(); c=new JSONObject(current.toString());
                }
            } requestDeletion(network); } finally { cancelResponse(network); }
            if(rejected) return;
        }
        if(c.optBoolean("local_verified") && !c.optBoolean("peer_notified")) {
            JSONObject confirmation=envelope(id,c,"confirm");
            byte[] cipher=g.seal(confirmation,c.getString("local_fpr"),c.getString("peer_fpr"));
            JSONObject packet=new JSONObject().put("kind","message").put("payload",b64(cipher));
            JSONObject ack=authenticatedResponse(network,c,id,bytes(packet),g,Collections.singleton("confirm_ack"),confirmation.getString("id"));
            try { synchronized (this) {
                JSONObject current=contact(id); if(current.optBoolean("blocked")) return;
                current.put("peer_notified",true);
                if(ack.optBoolean("confirmed")) current.put("peer_verified",true);
                save();
                c=new JSONObject(current.toString());
            } requestDeletion(network); } finally { cancelResponse(network); }
        }
        if(!c.optBoolean("local_verified") || !c.optBoolean("peer_verified")) return;
        c=prepareNicknameMigration(id);
        if(!verifiedForTraffic(c)) return;
        JSONArray list=c.getJSONArray("messages");
        java.util.List<DeliveryUpdate> delivered=new java.util.ArrayList<>();
        try { for(int i=0;i<list.length();i++) {
            JSONObject m=list.getJSONObject(i);
            if(!"out".equals(m.optString("direction"))) continue;
            if("attachment".equals(m.optString("type")) && m.has("mailbox_id")) continue;
            if("attachment".equals(m.optString("type")) && "queued".equals(m.optString("delivery"))) {
                if(m.optLong("expires")<=now()) {
                    synchronized(this) { JSONArray current=contact(id).getJSONArray("messages"); for(int n=0;n<current.length();n++) { JSONObject item=current.getJSONObject(n); if(m.getString("id").equals(item.optString("id"))) { item.put("delivery","expired"); item.remove("part_ids"); item.remove("next_part"); save(); break; } } }
                } else {
                    try { sendAttachmentPart(id,c,m,g,network); }
                    catch (Exception retryLater) {
                        // A peer may be offline or may not support attachments.
                        // Keep this file queued but still try later messages.
                    }
                }
                continue;
            }
            if(!m.has("cipher")) continue;
            if(m.optLong("expires")<=now()) {
                delivered.add(new DeliveryUpdate(m.getString("id"),m.getString("cipher"),"expired"));
                if(delivered.size()>=DELIVERY_BATCH_SIZE) flushDeliveries(id,c,delivered);
                continue;
            }
            JSONObject packet=new JSONObject().put("kind","message").put("payload",m.getString("cipher"));
            authenticatedResponse(network,c,id,bytes(packet),g,Collections.singleton("ack"),m.getString("id"),m.getString("id"));
            try {
                delivered.add(new DeliveryUpdate(m.getString("id"),m.getString("cipher"),"delivered"));
                boolean persisted=version!=3;
                if(version==3 || delivered.size()>=DELIVERY_BATCH_SIZE) persisted=flushDeliveries(id,c,delivered);
                if(persisted) requestDeletion(network);
            } finally { cancelResponse(network); }
        } } finally {
            // Also persist verified ACKs when a later transmission fails. A
            // failed commit reloads the durable state in save(); the queue is
            // then retried without fabricating delivery.
            flushDeliveries(id,c,delivered);
        }
        // Older peers do not recognize read receipts. Keep those queued, but
        // do not let their failure stop ordinary messages or pending edits.
        try { sendPendingReads(id,c,g,network); }
        catch(InterruptedException interrupted) { throw interrupted; }
        catch(Exception retryLater) { /* keep ciphertext for a later retry */ }
        // Text and attachments always go first. A peer on an older version may
        // reject this optional event; retries must never prevent later text.
        sendPendingEdits(id,c,g,network);
        JSONObject update=c.optJSONObject("pending_nickname_update");
        long retryAt=update==null ? 0 : update.optLong("retry_after",0), time=now();
        if(update!=null && (retryAt<=time || retryAt>time+60)) {
            synchronized(this) {
                JSONObject current=contact(id), pending=current.optJSONObject("pending_nickname_update");
                if(current.optBoolean("blocked") || current.optBoolean("key_changed") || !verifiedForTraffic(current)
                        || pending==null || !update.getString("id").equals(pending.optString("id"))
                        || !c.getString("local_fpr").equals(current.optString("local_fpr"))
                        || !c.getString("peer_fpr").equals(current.optString("peer_fpr"))
                        || !peerAddress(c).equals(peerAddress(current))) return;
                // Older peers do not recognize this type. Limit retries even
                // when ordinary messages repeatedly schedule the delivery worker.
                pending.put("retry_after",now()+60);
                save();
            }
            JSONObject announcement=envelope(id,c,"nickname_update").put("id",update.getString("id"))
                .put("old",update.getString("old")).put("nickname",update.getString("nickname"));
            byte[] cipher=g.seal(announcement,c.getString("local_fpr"),c.getString("peer_fpr"));
            JSONObject packet=new JSONObject().put("kind","message").put("payload",b64(cipher));
            authenticatedResponse(network,c,id,bytes(packet),g,Collections.singleton("ack"),update.getString("id"));
            boolean saved=false;
            try { synchronized(this) {
                JSONObject current=contact(id), pending=current.optJSONObject("pending_nickname_update");
                if(!current.optBoolean("blocked") && !current.optBoolean("key_changed") && verifiedForTraffic(current)
                        && c.getString("local_fpr").equals(current.optString("local_fpr"))
                        && c.getString("peer_fpr").equals(current.optString("peer_fpr"))
                        && peerAddress(c).equals(peerAddress(current))
                        && pending!=null && update.getString("id").equals(pending.optString("id"))
                        && update.getString("old").equals(pending.optString("old"))
                        && update.getString("nickname").equals(pending.optString("nickname"))) {
                    current.remove("pending_nickname_update");
                    save(); saved=true;
                }
            } if(saved) requestDeletion(network); } finally { cancelResponse(network); }
        }
    }
    // Reject invalid and oversized input before looking up or invoking GnuPG.
    // Base64 bounds follow OpenPgp's decoded limits, including attachment parts.
    private static final int MAX_WIRE_CIPHER = 512 * 1024, MAX_WIRE_KEY = 65536;
    static final class IncomingFrame {
        final String kind;
        final byte[] payload, publicKey;
        IncomingFrame(String kind, byte[] payload, byte[] publicKey) {
            this.kind=kind; this.payload=payload; this.publicKey=publicKey;
        }
    }
    private static byte[] decodeWireField(JSONObject packet, String name, int maxBytes) throws Exception {
        Object value=packet.opt(name);
        if (!(value instanceof String)) throw new Exception("mensagem inválida");
        String encoded=(String)value;
        int length=encoded.length(), limit=((maxBytes+2)/3)*4;
        if (length==0 || length>limit || length%4==1) throw new Exception("mensagem inválida");
        int padding=0;
        for(int i=0;i<length;i++) {
            char ch=encoded.charAt(i);
            if(ch=='=') { padding++; if(padding>2) throw new Exception("mensagem inválida"); }
            else if(padding!=0 || !(ch>='A'&&ch<='Z' || ch>='a'&&ch<='z' || ch>='0'&&ch<='9' || ch=='-' || ch=='_')) throw new Exception("mensagem inválida");
        }
        if(padding>0 && length%4!=0) throw new Exception("mensagem inválida");
        try {
            byte[] decoded=un64(encoded);
            if(decoded.length==0 || decoded.length>maxBytes) throw new Exception("mensagem inválida");
            return decoded;
        } catch(IllegalArgumentException invalid) { throw new Exception("mensagem inválida"); }
    }
    static IncomingFrame parseIncomingFrame(byte[] frame) throws Exception {
        if(frame==null) throw new Exception("mensagem inválida");
        JSONObject packet=object(frame);
        Object value=packet.opt("kind");
        if(!(value instanceof String)) throw new Exception("mensagem inválida");
        String kind=(String)value;
        if(!"join".equals(kind) && !"message".equals(kind)) throw new Exception("mensagem inválida");
        byte[] payload=decodeWireField(packet,"payload",MAX_WIRE_CIPHER);
        byte[] publicKey="join".equals(kind) ? decodeWireField(packet,"public_key",MAX_WIRE_KEY) : null;
        return new IncomingFrame(kind,payload,publicKey);
    }
    // An unauthenticated party knowing an onion can still trigger this short
    // cooldown. It bounds GnuPG work; it is not a substitute for client auth.
    static final class AuthenticationGate {
        static final long WINDOW = java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        static final long COOLDOWN = java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        private int failures;
        private long started, blockedUntil;
        private boolean activeWindow, blocked;
        synchronized boolean allow(long now) {
            if (blocked && now-blockedUntil<0) return false;
            if (blocked) { blocked=false; activeWindow=false; failures=0; }
            return true;
        }
        synchronized void failed(long now) {
            if (!activeWindow || now-started>=WINDOW) { activeWindow=true; started=now; failures=0; }
            if (++failures>=8) { blocked=true; blockedUntil=now+COOLDOWN; activeWindow=false; failures=0; }
        }
        synchronized void succeeded() { blocked=false; activeWindow=false; failures=0; }
    }
    private final java.util.Map<String,AuthenticationGate> authGates=new java.util.HashMap<>();
    private final java.util.Map<String,AuthenticationGate> rejectionGates=new java.util.HashMap<>();
    private final java.util.Map<String,AuthenticationGate> nostrJoinGates=new java.util.HashMap<>();
    private static final class JoinGate { int users; }
    private final java.util.Map<String,JoinGate> joinGates=new java.util.HashMap<>();
    private byte[] receive(String id,byte[] frame) throws Exception { return receive(id,frame,null); }
    private byte[] receive(String id,byte[] frame,String author) throws Exception {
        IncomingFrame packet=parseIncomingFrame(frame);
        if("join".equals(packet.kind)) return receiveJoin(id,packet,author);
        final String peer,local; final int version; final OpenPgp g; final AuthenticationGate gate;
        synchronized(this) {
            JSONObject c=contact(id);
            if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || !c.has("peer_fpr")) throw new Exception("contato indisponível");
            if(protocolVersion(c)==3 && (!validNostrKey(author) || !author.equals(c.optString("peer_nostr","")))) throw new Exception("autor Nostr inválido");
            gate=authGates.computeIfAbsent(id, ignored -> new AuthenticationGate());
            if(!gate.allow(System.nanoTime())) throw new Exception("tentativas temporariamente limitadas");
            peer=c.getString("peer_fpr"); local=c.getString("local_fpr"); version=protocolVersion(c); g=pgp(id);
        }
        Set<String> types=new HashSet<>(); types.add("confirm"); types.add("text"); types.add("text_edit"); types.add("read_receipt"); types.add("attachment_part"); types.add("nickname_update");
        // Verify expensive GnuPG work outside the state monitor.  No plaintext
        // is committed until the currently pinned identity is checked again.
        final JSONObject msg;
        try { msg=g.open(packet.payload,peer,local,id,types,version); }
        catch (OpenPgp.AuthenticationFailure invalid) { gate.failed(System.nanoTime()); throw invalid; }
        gate.succeeded();
        JSONObject reply;
        synchronized(this) {
            JSONObject c=contact(id);
            if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || protocolVersion(c)!=version || !peer.equals(c.optString("peer_fpr")) || !local.equals(c.optString("local_fpr"))) throw new Exception("contato indisponível");
            if("confirm".equals(msg.getString("type"))) {
                c.put("peer_verified",true); save();
                // Keep a local comparison, but announce it only once this
                // device has received the authenticated join receipt.
                boolean confirmed = c.optBoolean("local_verified") && !acceptancePending(c);
                reply=envelope(id,c,"confirm_ack").put("reference",msg.getString("id")).put("confirmed",confirmed);
            } else if("nickname_update".equals(msg.getString("type"))) {
                if(!verifiedForTraffic(c)) throw new Exception("contato não verificado");
                String old=msg.optString("old",""), nickname=signedNickname(msg), updateId=msg.getString("id");
                if(!isLegacyAnonymous(old) || nickname==null || !nickname.matches("[A-Z][a-z]+[A-Z][a-z]+")) throw new Exception("apelido inválido");
                JSONObject last=c.optJSONObject("last_nickname_update");
                boolean duplicate=last!=null && updateId.equals(last.optString("id"))
                    && old.equals(last.optString("old")) && nickname.equals(last.optString("nickname"));
                if(!duplicate) {
                    if(!old.equals(c.optString("peer_nickname",""))) throw new Exception("apelido divergente");
                    if(!c.has("invite_expires") && old.equals(c.optString("alias",""))) c.put("alias",nickname);
                    c.put("peer_nickname",nickname);
                    c.put("last_nickname_update",new JSONObject().put("id",updateId).put("old",old).put("nickname",nickname));
                    save();
                }
                reply=envelope(id,c,"ack").put("reference",updateId);
            } else if("read_receipt".equals(msg.getString("type"))) {
                if(!verifiedForTraffic(c)) throw new Exception("contato não verificado");
                long time=now(), created=msg.getLong("created"), expires=msg.getLong("expires");
                JSONArray refs=msg.getJSONArray("items"); String receiptId=msg.getString("id");
                if(created>time+86400 || expires!=created+QUEUE_AGE || expires<=time || refs.length()==0 || refs.length()>100) throw new Exception("recibo inválido");
                java.util.HashSet<String> unique=new java.util.HashSet<>();
                for(int i=0;i<refs.length();i++) {
                    JSONObject ref=refs.getJSONObject(i); String target=ref.getString("id"); Object raw=ref.opt("revision"); long rev=ref.optLong("revision",-1);
                    if(!target.matches("[a-f0-9]{64}") || target.equals(receiptId) || !(raw instanceof Integer || raw instanceof Long) || rev<0 || rev>1000000 || !unique.add(target)) throw new Exception("recibo inválido");
                    JSONObject item=messageById(c.getJSONArray("messages"),target);
                    if(item!=null && (item.has("mailbox_id") || !"out".equals(item.optString("direction")))) throw new Exception("recibo inválido");
                }
                JSONObject seen=c.getJSONObject("seen"); pruneSeen(c,time);
                if(!seen.has(receiptId)) {
                    if(seen.length()>=20000) throw new Exception("limite de registros");
                    for(int i=0;i<refs.length();i++) {
                        JSONObject ref=refs.getJSONObject(i); JSONObject item=messageById(c.getJSONArray("messages"),ref.getString("id"));
                        if(item!=null && ref.getLong("revision")==item.optLong("edit_revision",0)) item.put("read",true);
                    }
                    seen.put(receiptId,time+DEDUP_AGE); save();
                }
                reply=envelope(id,c,"ack").put("reference",receiptId);
            } else if("text_edit".equals(msg.getString("type"))) {
                if(!verifiedForTraffic(c)) throw new Exception("contato não verificado");
                long time=now(), created=msg.getLong("created"), expires=msg.getLong("expires");
                String target=msg.getString("target"), editId=msg.getString("id"), text=msg.getString("text");
                Object revisionValue=msg.opt("revision"); long revision=msg.optLong("revision",0);
                if(!(revisionValue instanceof Integer || revisionValue instanceof Long) || revision<1 || revision>1000000 ||
                   !target.matches("[a-f0-9]{64}") || target.equals(editId) || text.isEmpty() || text.getBytes(StandardCharsets.UTF_8).length>12000 ||
                   created>time+86400 || expires!=created+QUEUE_AGE || expires<=time) throw new Exception("edição inválida");
                JSONObject item=messageById(c.getJSONArray("messages"),target);
                // The verified sender may only edit a message received from them.
                if(item==null || item.has("mailbox_id") || !"in".equals(item.optString("direction")) || "attachment".equals(item.optString("type")) || !item.has("text")) throw new Exception("edição inválida");
                JSONObject seen=c.getJSONObject("seen"); pruneSeen(c,time);
                if(!seen.has(editId)) {
                    if(seen.length()>=20000) throw new Exception("limite de registros");
                    if(revision>item.optLong("edit_revision",0)) item.put("text",text).put("edited",true).put("edit_revision",revision);
                    seen.put(editId,time+DEDUP_AGE); save();
                }
                reply=envelope(id,c,"ack").put("reference",editId);
            } else if("attachment_part".equals(msg.getString("type"))) {
                expirePartialAttachments();
                if(!verifiedForTraffic(c)) throw new Exception("contato não verificado");
                receiveAttachment(id,c,msg,now());
                reply=envelope(id,c,"ack").put("reference",msg.getString("id"));
            } else {
                if(!verifiedForTraffic(c)) throw new Exception("contato não verificado");
                if(negotiated(c) || msg.has("mailbox_id")) throw new Exception("Transporte inválido");
                long created=msg.getLong("created"), expires=msg.getLong("expires"), time=now();
                String text=msg.getString("text");
                if(created>time+86400 || expires!=created+QUEUE_AGE || expires<=time || text.getBytes(StandardCharsets.UTF_8).length>12000) throw new Exception("mensagem inválida");
                JSONObject seen=c.getJSONObject("seen"); String messageId=msg.getString("id");
                String replyTo=replyReference(msg);
                if(messageId.equals(replyTo)) throw new Exception("referência inválida");
                pruneSeen(c,time);
                if(!seen.has(messageId)) {
                    if(seen.length()>=20000) throw new Exception("limite de registros");
                    JSONArray history=c.getJSONArray("messages");
                    JSONObject received=new JSONObject().put("id",messageId).put("direction","in").put("text",text);
                    if(replyTo!=null) received.put("reply_to",replyTo);
                    boolean rotated=makeHistoryRoom(history);
                    history.put(received);
                    seen.put(messageId,time+DEDUP_AGE);
                    java.util.Iterator<String> it=seen.keys(); java.util.ArrayList<String> expired=new java.util.ArrayList<>();
                    while(it.hasNext()) { String k=it.next(); if(seen.optLong(k)<=time) expired.add(k); }
                    for(String k:expired) { seen.remove(k); JSONObject attachmentSeen=c.optJSONObject("attachment_seen"); if(attachmentSeen!=null) attachmentSeen.remove(k); }
                    save(); cleanupRotatedAttachments(rotated);
                    MessageNotifications.received(context,id);
                }
                reply=envelope(id,c,"ack").put("reference",messageId);
            }
            syncPersistence();
            schedulePump(id);
        }
        byte[] sealed=g.seal(reply,local,peer);
        synchronized(this) {
            JSONObject c=contact(id);
            if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired") || protocolVersion(c)!=version || !peer.equals(c.optString("peer_fpr")) || !local.equals(c.optString("local_fpr"))) throw new Exception("contato indisponível");
            if(!"confirm".equals(msg.getString("type")) && !verifiedForTraffic(c)) throw new Exception("contato não verificado");
        }
        return bytes(new JSONObject().put("payload",b64(sealed)));
    }
    private byte[] receiveJoin(String id,IncomingFrame packet,String author) throws Exception {
        AuthenticationGate gate=null;
        synchronized(this) {
            JSONObject c=contact(id);
            if(protocolVersion(c)==3) {
                gate=nostrJoinGates.computeIfAbsent(id,ignored -> new AuthenticationGate());
                if(!gate.allow(System.nanoTime())) throw new Exception("tentativas temporariamente limitadas");
            }
        }
        try {
            byte[] result=receiveJoinValidated(id,packet,author);
            if(gate!=null) gate.succeeded();
            return result;
        } catch(Exception failure) {
            if(gate!=null) gate.failed(System.nanoTime());
            throw failure;
        }
    }
    private byte[] receiveJoinValidated(String id,IncomingFrame packet,String author) throws Exception {
        final OpenPgp g; final JoinGate joinGate;
        synchronized(this) {
            JSONObject c=contact(id);
            if(c.optBoolean("blocked") || c.optBoolean("key_changed")) throw new Exception("contato indisponível");
            boolean alreadyUsed=c.optBoolean("invite_used",true);
            if(c.optLong("invite_expires")<=now() || (!alreadyUsed && protocolVersion(c)!=3 && c.optInt("attempts")>=8) || (alreadyUsed && !c.has("peer_fpr"))) throw new Exception("convite indisponível");
            g=pgp(id);
            joinGate=joinGates.computeIfAbsent(id, ignored -> new JoinGate());
            joinGate.users++;
        }
        try { synchronized(joinGate) {
            // A relation's joins are serialized without holding either the
            // global monitor or OpenPgp's lock while waiting on each other.
            final boolean used; final int version; final String local, pinned, token; final long expiry;
            synchronized(this) {
                JSONObject c=contact(id);
                if(c.optBoolean("blocked") || c.optBoolean("key_changed")) throw new Exception("contato indisponível");
                used=c.optBoolean("invite_used",true); expiry=c.optLong("invite_expires");
                version=protocolVersion(c);
                if(expiry<=now() || (!used && version!=3 && c.optInt("attempts")>=8) || (used && !c.has("peer_fpr"))) throw new Exception("convite indisponível");
                local=c.getString("local_fpr"); pinned=used ? c.getString("peer_fpr") : "";
                token=used ? "" : c.getString("token");
                if(!used && version!=3) { c.put("attempts",c.optInt("attempts")+1); save(); }
            }
            String peer=g.inspectPublic(packet.publicKey);
            if(used && !pinned.equals(peer)) {
                final String tokenHash;
                synchronized(this) {
                    JSONObject current=contact(id);
                    tokenHash=current.optString("invite_token_hash","");
                    AuthenticationGate gate=rejectionGates.computeIfAbsent(id, ignored -> new AuthenticationGate());
                    long time=System.nanoTime();
                    if(!gate.allow(time)) throw new Exception("tentativas temporariamente limitadas");
                    gate.failed(time);
                }
                if(tokenHash.isEmpty()) throw new Exception("convite indisponível");
                JSONObject rejectedJoin=g.openUnpinnedJoin(packet.payload,packet.publicKey,peer,local,id,context.getFilesDir(),version);
                byte[] expectedHash;
                try { expectedHash=un64(tokenHash); }
                catch(IllegalArgumentException invalid) { throw new Exception("convite indisponível"); }
                if(!java.security.MessageDigest.isEqual(expectedHash,inviteTokenHash(rejectedJoin.optString("token")))) throw new Exception("convite indisponível");
                joinAddress(rejectedJoin,version,author);
                signedNickname(rejectedJoin);
                synchronized(this) {
                    JSONObject current=contact(id);
                    if(current.optBoolean("blocked") || current.optBoolean("key_changed") || current.optLong("invite_expires")<=now()
                        || current.optLong("invite_expires")!=expiry || !current.optBoolean("invite_used",true)
                        || protocolVersion(current)!=version || !local.equals(current.optString("local_fpr"))
                        || !pinned.equals(current.optString("peer_fpr")) || !tokenHash.equals(current.optString("invite_token_hash"))) throw new Exception("contato indisponível");
                    // Only the already pinned Nostr transport identity can
                    // authenticate a contradictory OpenPGP identity. Possession
                    // of a leaked invitation alone must not suspend a contact.
                    if(version==3 && validNostrKey(author) && author.equals(current.optString("peer_nostr",""))) {
                        current.put("key_changed",true).put("local_verified",false).put("peer_verified",false);
                        save(); cancelPump(id);
                        throw new Exception("identidade alterada");
                    }
                }
                JSONObject rejection=new JSONObject().put("v",version).put("conversation",id).put("sender",local)
                    .put("recipient",peer).put("type","join_rejected").put("id",randomId()).put("reference",rejectedJoin.getString("id"));
                byte[] sealed=g.sealUnpinnedJoinReply(rejection,local,peer,packet.publicKey,context.getFilesDir());
                synchronized(this) {
                    JSONObject current=contact(id);
                    if(current.optBoolean("blocked") || current.optBoolean("key_changed") || current.optLong("invite_expires")<=now()
                        || current.optLong("invite_expires")!=expiry || !current.optBoolean("invite_used",true)
                        || protocolVersion(current)!=version || !local.equals(current.optString("local_fpr"))
                        || !pinned.equals(current.optString("peer_fpr")) || !tokenHash.equals(current.optString("invite_token_hash"))) throw new Exception("contato indisponível");
                }
                return bytes(new JSONObject().put("payload",b64(sealed)));
            }
            JSONObject msg=used ? g.open(packet.payload,peer,local,id,Collections.singleton("join"),version)
                : g.openUnpinnedJoin(packet.payload,packet.publicKey,peer,local,id,context.getFilesDir(),version);
            String address=joinAddress(msg,version,author);
            String peerAuth=version==2 ? msg.optString("auth_private","") : "";
            if(!used && !secretEquals(token,msg.optString("token"))) throw new Exception("convite inválido");
            String peerNickname=signedNickname(msg);
            synchronized(this) {
                JSONObject c=contact(id);
                if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optLong("invite_expires")<=now()
                    || c.optLong("invite_expires")!=expiry || protocolVersion(c)!=version || !local.equals(c.optString("local_fpr"))) throw new Exception("contato indisponível");
                if(used) {
                    if(!c.optBoolean("invite_used",true) || !peer.equals(c.optString("peer_fpr"))
                       || !c.optString("accepted_join_id").equals(msg.optString("id")) || !peerAddress(c).equals(address)
                       || !matchesAcceptedNickname(c,peerNickname) || (version==2 && !peerAuth.equals(c.optString("peer_auth_private")))) throw new Exception("convite já utilizado");
                } else if(c.optBoolean("invite_used",true) || !secretEquals(token,c.optString("token"))) throw new Exception("convite já utilizado");
            }
            // This is done only after validating the sender, context and token.
            // It may take several GnuPG processes, so keep the global monitor free.
            if(!used) g.importPublic(packet.publicKey,peer);
            JSONObject ack;
            synchronized(this) {
                JSONObject c=contact(id);
                if(c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optLong("invite_expires")<=now()
                    || c.optLong("invite_expires")!=expiry || protocolVersion(c)!=version || !local.equals(c.optString("local_fpr"))) throw new Exception("contato indisponível");
                if(used) {
                    if(!c.optBoolean("invite_used",true) || !peer.equals(c.optString("peer_fpr"))
                       || !c.optString("accepted_join_id").equals(msg.optString("id")) || !peerAddress(c).equals(address)
                       || !matchesAcceptedNickname(c,peerNickname) || (version==2 && !peerAuth.equals(c.optString("peer_auth_private")))) throw new Exception("convite já utilizado");
                } else {
                    if(c.optBoolean("invite_used",true) || !secretEquals(token,c.optString("token"))) throw new Exception("convite já utilizado");
                    if(version==3 && c.has("mailbox_endpoint")) {
                        c.put("mailbox_peer",supportsMailbox(msg));
                        if(supportsMailbox(msg) && hasCapability(msg,MAILBOX_FILES_CAP)) c.put("mailbox_files",true);
                    }
                    c.put("peer_fpr",peer).put(version==3 ? "peer_nostr" : "peer_onion",address).put("peer_nickname",peerNickname).put("join_nickname_checked",true)
                        .put("invite_used",true).put("accepted_join_id",msg.getString("id")).put("invite_token_hash",b64(inviteTokenHash(token))).remove("token");
                    c.remove("invite_text");
                    if(version==2) { c.put("peer_auth_private",peerAuth); c.remove("grant_auth_private"); }
                    save();
                }
                ack=envelope(id,c,"joined").put("reference",msg.getString("id"));
                if(negotiated(c)) advertiseMailbox(ack,c);
                syncPersistence(); schedulePump(id);
            }
            byte[] sealed=g.seal(ack,local,peer);
            synchronized(this) {
                JSONObject c=contact(id);
                if(c.optBoolean("blocked") || c.optBoolean("key_changed") || protocolVersion(c)!=version || !local.equals(c.optString("local_fpr"))
                   || !peer.equals(c.optString("peer_fpr")) || !msg.getString("id").equals(c.optString("accepted_join_id"))) throw new Exception("contato indisponível");
            }
            return bytes(new JSONObject().put("payload",b64(sealed)));
        } } finally {
            synchronized(this) {
                if (--joinGate.users == 0) joinGates.remove(id,joinGate);
            }
        }
    }
    private static final int ATTACHMENT_LIMIT = 50 * 1024 * 1024;
    private static final int VOICE_LIMIT = 4 * 1024 * 1024;
    private static final long ATTACHMENT_TOTAL = 200L * 1024 * 1024;
    private static int partCount(long size) { return (int)Math.max(1, (size + AttachmentStore.CHUNK - 1) / AttachmentStore.CHUNK); }
    private static String attachmentName(String name) throws Exception {
        if (name == null) throw new Exception("Nome inválido");
        name = name.trim().replaceAll("[\\p{Cntrl}/\\\\]", "_");
        if (name.isEmpty() || name.length() > 180) throw new Exception("Nome inválido");
        return name;
    }
    private static String attachmentMime(String mime) throws Exception {
        if (mime == null || !mime.matches("[A-Za-z0-9!#$&^_.+-]{1,64}/[A-Za-z0-9!#$&^_.+-]{1,64}")) throw new Exception("Tipo inválido");
        return mime;
    }
    private long attachmentUsage() throws Exception {
        long total=0; JSONObject all=contacts();
        for (java.util.Iterator<String> it=all.keys(); it.hasNext();) {
            JSONObject c=all.getJSONObject(it.next()); JSONArray messages=c.getJSONArray("messages");
            for(int i=0;i<messages.length();i++) { JSONObject m=messages.getJSONObject(i); if("attachment".equals(m.optString("type"))) total+=m.optLong("size"); }
            JSONObject partial=c.optJSONObject("attachment_in");
            if(partial!=null) for(java.util.Iterator<String> p=partial.keys();p.hasNext();) total+=partial.getJSONObject(p.next()).getLong("size");
            JSONObject staged=c.optJSONObject("mailbox_files_in");
            if(staged!=null) for(java.util.Iterator<String> p=staged.keys();p.hasNext();) total+=staged.getJSONObject(p.next()).getLong("size");
        }
        return total;
    }
    private void sweepAttachments() throws Exception {
        Set<String> keep=new HashSet<>(); JSONObject all=contacts();
        for(java.util.Iterator<String> it=all.keys();it.hasNext();) {
            String relation=it.next(); JSONObject c=all.getJSONObject(relation); JSONArray messages=c.getJSONArray("messages");
            for(int i=0;i<messages.length();i++) { JSONObject m=messages.getJSONObject(i); if("attachment".equals(m.optString("type")))
                for(int n=0;n<partCount(m.getLong("size"));n++) keep.add(AttachmentStore.chunkName(relation,m.getString("id"),n)); }
            JSONObject partial=c.optJSONObject("attachment_in");
            if(partial!=null) for(java.util.Iterator<String> p=partial.keys();p.hasNext();) { String message=p.next(); JSONObject m=partial.getJSONObject(message);
                for(int n=0;n<m.getInt("next");n++) keep.add(AttachmentStore.chunkName(relation,message,n)); }
            JSONObject staged=c.optJSONObject("mailbox_files_in");
            if(staged!=null) for(java.util.Iterator<String> p=staged.keys();p.hasNext();) { String message=p.next(); String have=staged.getJSONObject(message).getString("have");
                for(int n=0;n<have.length();n++) if(have.charAt(n)=='1') keep.add(AttachmentStore.chunkName(relation,stagingId(message),n)); }
        }
        attachments.sweep(keep);
    }
    private JSONObject sendAttachment(String id, String name, String mime, String uri, byte[] memory) throws Exception {
        JSONObject c=contact(id);
        if(!verifiedForTraffic(c) || c.optBoolean("blocked") || c.optBoolean("key_changed") || c.optBoolean("invite_expired")) throw new Exception("contato não verificado");
        name=attachmentName(name); mime=attachmentMime(mime);
        // Mailbox contacts never fall back silently: files use the mailbox only
        // when both sides announced mailbox-files:v1; otherwise the item says
        // it still needs both devices online (the transport used before).
        boolean mailbox=negotiated(c), mailboxFiles=mailbox && c.optBoolean("mailbox_files");
        if(mailbox && !mailboxActive(c)) throw new Exception("Caixa postal desativada");
        if(mailboxFiles && table(c,"mailbox_file_out").length()>=MAX_PENDING) throw new Exception("Fila cheia");
        long limit=mailboxFiles ? MAILBOX_FILE_LIMIT : ATTACHMENT_LIMIT;
        java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
        JSONArray list=c.getJSONArray("messages"); ensureQueueSpace(list);
        long available=ATTACHMENT_TOTAL-attachmentUsage(); if(available<0) throw new Exception("armazenamento cheio");
        String message=randomId(); JSONArray ids=new JSONArray(); int parts=0; long total=0; boolean committed=false;
        try {
            try(java.io.InputStream in=memory == null ? AttachmentFiles.read(context,uri) : new java.io.ByteArrayInputStream(memory)) {
                byte[] buffer=new byte[AttachmentStore.CHUNK];
                try { while(true) {
                    int size=0; while(size<buffer.length) { int n=in.read(buffer,size,buffer.length-size); if(n<0) break; if(n==0) { int b=in.read(); if(b<0) break; buffer[size++]=(byte)b; } else size+=n; }
                    if(size==0 && parts>0) break;
                    total+=size;
                    if(mailboxFiles && total>limit) throw new Exception("Arquivo acima de 8 MiB não cabe na caixa postal");
                    if(total>ATTACHMENT_LIMIT || total>available || parts>=200) throw new Exception("arquivo excede o limite");
                    digest.update(buffer,0,size);
                    byte[] chunk=java.util.Arrays.copyOf(buffer,size);
                    try { attachments.put(id,message,parts,chunk); } finally { java.util.Arrays.fill(chunk,(byte)0); }
                    ids.put(randomId()); parts++;
                    if(size<buffer.length) break;
                } } finally { java.util.Arrays.fill(buffer,(byte)0); }
            }
            long created=now();
            boolean rotated=makeHistoryRoom(list);
            if(mailboxFiles) {
                if(total==0) throw new Exception("arquivo vazio");
                String logical=message.substring(0,32); int n=mailboxParts(total);
                StringBuilder hex=new StringBuilder(64); for(byte x:digest.digest()) hex.append(String.format(java.util.Locale.ROOT,"%02x",x&255));
                list.put(new JSONObject().put("id",message).put("type","attachment").put("direction","out").put("name",name).put("mime",mime).put("size",total)
                    .put("created",created).put("delivery","queued").put("mailbox_id",logical).put("sha256",hex.toString())
                    .put("mailbox_parts",n).put("mailbox_stored",0));
                table(c,"mailbox_file_out").put(logical,new JSONObject().put("target",message).put("parts",n).put("created",created)
                    .put("expires",created+QUEUE_AGE).put("stored",zeros(n)).put("manifest",false).put("publish",true));
                save(); committed=true; cleanupRotatedAttachments(rotated);
                return okay();
            }
            JSONObject item=new JSONObject().put("id",message).put("type","attachment").put("direction","out").put("name",name).put("mime",mime).put("size",total)
                .put("created",created).put("expires",created+QUEUE_AGE).put("part_ids",ids).put("next_part",0).put("delivery","queued");
            if(mailbox) item.put("mailbox_limitation","live_only");
            list.put(item);
            save(); committed=true; cleanupRotatedAttachments(rotated); schedulePump(id); return okay();
        } finally {
            if(!committed) {
                // save() can throw after rename: keep data whenever the reloaded state
                // refers to it, or whenever its persistence status is uncertain.
                boolean referenced=true;
                try {
                    referenced=false; JSONArray current=contact(id).getJSONArray("messages");
                    for(int i=0;i<current.length();i++) if(message.equals(current.getJSONObject(i).optString("id"))) {referenced=true;break;}
                } catch(Exception uncertain) { referenced=true; }
                if(!referenced) attachments.delete(id,message,parts);
            }
        }
    }
    // Voice notes have a deliberately narrow, bounded format. They never need a
    // plaintext temporary file: the normal attachment pipeline encrypts chunks.
    private static void validateVoice(byte[] audio) throws Exception {
        if(audio == null || audio.length < 46 || audio.length > VOICE_LIMIT || (audio.length & 1) != 0)
            throw new Exception("áudio inválido");
        java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(audio).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int rate=b.getInt(24);
        if(!waveTag(audio,0,"RIFF") || b.getInt(4)!=audio.length-8 || !waveTag(audio,8,"WAVE")
            || !waveTag(audio,12,"fmt ") || b.getInt(16)!=16 || b.getShort(20)!=1 || b.getShort(22)!=1
            || (rate!=16000 && rate!=12000) || b.getInt(28)!=rate*2 || b.getShort(32)!=2 || b.getShort(34)!=16
            || !waveTag(audio,36,"data") || b.getInt(40)!=audio.length-44)
            throw new Exception("áudio inválido");
    }
    private static boolean waveTag(byte[] data,int offset,String tag) {
        for(int i=0;i<4;i++) if(data[offset+i]!=(byte)tag.charAt(i)) return false;
        return true;
    }
    private JSONObject sendVoice(String id,Object value) throws Exception {
        if(!(value instanceof byte[])) throw new Exception("áudio inválido");
        byte[] audio=(byte[])value;
        validateVoice(audio);
        return sendAttachment(id,"Áudio.wav","audio/wav",null,audio);
    }
    // Incoming attachments enter the history only after their last fragment;
    // outgoing attachments enter it after every local fragment is stored.
    private JSONObject audioAttachment(String id,String message) throws Exception {
        if(message==null || !message.matches("[a-f0-9]{64}")) throw new Exception("áudio indisponível");
        JSONArray list=contact(id).getJSONArray("messages");
        for(int i=0;i<list.length();i++) {
            JSONObject item=list.getJSONObject(i);
            if(!"attachment".equals(item.optString("type")) || !message.equals(item.optString("id"))) continue;
            String mime=attachmentMime(item.optString("mime",""));
            Object rawSize=item.opt("size");
            if(!AudioFormats.supports(mime) || !(rawSize instanceof Integer || rawSize instanceof Long)) throw new Exception("áudio indisponível");
            long size=((Number)rawSize).longValue();
            if(size<1 || size>ATTACHMENT_LIMIT) throw new Exception("áudio indisponível");
            return item;
        }
        throw new Exception("áudio indisponível");
    }
    // A validated header authorizes subsequent chunk reads for this attachment.
    // This is a snapshot: later damage to chunk 0 is detected on its next read
    // or audio_info call, while each requested chunk is authenticated itself.
    // Calls are serialized by the backend monitor and grants are bounded.
    private final java.util.LinkedHashMap<String,String> audioGrants = new java.util.LinkedHashMap<String,String>(128,0.75f,true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String,String> eldest) { return size()>128; }
    };
    private static String audioGrantKey(String id,String message) { return id+":"+message; }
    private static String audioGrantValue(JSONObject item) throws Exception { return item.getString("mime")+":"+item.getLong("size"); }
    private JSONObject audioInfo(String id,String message) throws Exception {
        String key=audioGrantKey(id,message); audioGrants.remove(key);
        JSONObject item=audioAttachment(id,message);
        byte[] first=attachments.get(id,message,0);
        try { validateAudioFirst(item,first); }
        finally { java.util.Arrays.fill(first,(byte)0); }
        JSONObject info=okay().put("size",item.getLong("size")).put("chunk_size",AttachmentStore.CHUNK);
        audioGrants.put(key,audioGrantValue(item)); return info;
    }
    private void validateAudioFirst(JSONObject item,byte[] first) throws Exception {
        int expected=(int)Math.min(AttachmentStore.CHUNK,item.getLong("size"));
        if(first.length!=expected || !AudioFormats.validPrefix(item.getString("mime"),first)) throw new Exception("áudio indisponível");
    }
    private JSONObject audioChunk(String id,String message,Object rawIndex) throws Exception {
        if(!(rawIndex instanceof Integer)) throw new Exception("fragmento inválido");
        int index=(Integer)rawIndex;
        JSONObject item=audioAttachment(id,message); long size=item.getLong("size");
        if(index<0 || index>=partCount(size)) throw new Exception("fragmento inválido");
        String key=audioGrantKey(id,message);
        if(index!=0 && !audioGrantValue(item).equals(audioGrants.get(key))) throw new Exception("áudio indisponível");
        // Fragment 0 (the audio header) is validated by audio_info before
        // playback; every fragment is GCM-authenticated with AAD bound to the
        // relation, message and index, so re-decrypting fragment 0 for every
        // read only doubled the work under the backend lock.
        byte[] chunk;
        try { chunk=attachments.get(id,message,index); }
        catch(Exception failure) { if(index==0) audioGrants.remove(key); throw failure; }
        try {
            int expected=(int)Math.min(AttachmentStore.CHUNK,size-(long)index*AttachmentStore.CHUNK);
            if(chunk.length!=expected) throw new Exception("fragmento inválido");
            if(index==0) validateAudioFirst(item,chunk);
            return okay().put("data",chunk);
        } catch(Exception failure) { if(index==0) audioGrants.remove(key); java.util.Arrays.fill(chunk,(byte)0); throw failure; }
    }
    private JSONObject previewVoice(String id,String message) throws Exception {
        JSONObject c=contact(id); JSONArray list=c.getJSONArray("messages"); JSONObject found=null;
        for(int i=0;i<list.length();i++) {
            JSONObject m=list.getJSONObject(i);
            if("attachment".equals(m.optString("type")) && message.equals(m.optString("id"))) { found=m; break; }
        }
        if(found==null || !"audio/wav".equals(found.optString("mime"))) throw new Exception("áudio indisponível");
        long size=found.getLong("size");
        if(size<46 || size>VOICE_LIMIT) throw new Exception("áudio inválido");
        byte[] audio=new byte[(int)size]; int written=0;
        try {
            for(int i=0;i<partCount(size);i++) {
                byte[] chunk=attachments.get(id,message,i);
                try {
                    int expected=(int)Math.min(AttachmentStore.CHUNK,size-written);
                    if(chunk.length!=expected) throw new Exception("áudio inválido");
                    System.arraycopy(chunk,0,audio,written,chunk.length); written+=chunk.length;
                } finally { java.util.Arrays.fill(chunk,(byte)0); }
            }
            validateVoice(audio);
            return okay().put("audio",audio);
        } catch(Exception failure) { java.util.Arrays.fill(audio,(byte)0); throw failure; }
    }
    private JSONObject saveAttachment(String id,String message,String uri) throws Exception {
        JSONObject c=contact(id); JSONArray list=c.getJSONArray("messages"); JSONObject found=null;
        for(int i=0;i<list.length();i++) { JSONObject m=list.getJSONObject(i); if("attachment".equals(m.optString("type")) && message.equals(m.optString("id"))) {found=m;break;} }
        if(found==null) throw new Exception("arquivo indisponível");
        long size=found.getLong("size"), written=0; int count=partCount(size);
        boolean complete=false;
        try {
            try(java.io.OutputStream out=AttachmentFiles.write(context,uri)) {
                for(int i=0;i<count;i++) {
                    byte[] chunk=attachments.get(id,message,i);
                    try {
                        int expected=(int)Math.min(AttachmentStore.CHUNK,size-written);
                        if(chunk.length!=expected) throw new Exception("arquivo inválido");
                        out.write(chunk); written+=chunk.length;
                    } finally { java.util.Arrays.fill(chunk,(byte)0); }
                }
                out.flush();
            }
            complete=true;
        } finally {
            // Never leave a silently truncated copy that looks like a valid file.
            if(!complete) try(java.io.OutputStream wipe=AttachmentFiles.write(context,uri)) { wipe.flush(); } catch(Exception ignored) { }
        }
        return okay();
    }
    private JSONObject deleteAttachment(String id, String message) throws Exception {
        JSONArray list=contact(id).getJSONArray("messages");
        for(int i=0;i<list.length();i++) {
            JSONObject m=list.getJSONObject(i);
            if("attachment".equals(m.optString("type")) && message.equals(m.optString("id"))) {
                int count=partCount(m.getLong("size"));
                // Commit removal before deleting encrypted chunks. An in-flight
                // sender checks the saved item before advancing its cursor.
                list.remove(i);
                if(m.has("mailbox_id")) table(contact(id),"mailbox_file_out").remove(m.getString("mailbox_id"));
                save(); audioGrants.remove(audioGrantKey(id,message));
                attachments.delete(id,message,count);
                return okay();
            }
        }
        throw new Exception("arquivo indisponível");
    }
    private void sendAttachmentPart(String id, JSONObject c, JSONObject m, OpenPgp g, PeerTransport network) throws Exception {
        long size=m.getLong("size"); int count=partCount(size); JSONArray ids=m.getJSONArray("part_ids");
        if(ids.length()!=count) throw new Exception("fila inválida");
        int part=m.getInt("next_part");
        if(part<0 || part>=count) throw new Exception("fila inválida");
            final byte[] chunk;
            synchronized(this) {
                JSONObject current=contact(id);
                if(current.optBoolean("blocked") || current.optBoolean("key_changed")) return;
                JSONArray messages=current.getJSONArray("messages"); JSONObject item=null;
                for(int n=0;n<messages.length();n++) {
                    JSONObject candidate=messages.getJSONObject(n);
                    if(m.getString("id").equals(candidate.optString("id"))) { item=candidate; break; }
                }
                if(item==null || !"queued".equals(item.optString("delivery")) || item.optInt("next_part",-1)!=part) return;
                // Once read, this fragment is considered in flight and can still
                // arrive if the user cancels during encryption or transmission.
                chunk=attachments.get(id,m.getString("id"),part);
            }
            byte[] cipher;
            try {
                int expected=(int)Math.min(AttachmentStore.CHUNK,size-(long)part*AttachmentStore.CHUNK);
                if(chunk.length!=expected || m.getLong("expires")<=now()) throw new Exception("arquivo expirado ou inválido");
                JSONObject envelope=envelope(id,c,"attachment_part").put("id",ids.getString(part)).put("attachment",m.getString("id"))
                    .put("part",part).put("parts",count).put("name",m.getString("name")).put("mime",m.getString("mime")).put("size",size)
                    .put("created",m.getLong("created")).put("expires",m.getLong("expires")).put("data",b64(chunk));
                cipher=g.seal(envelope,c.getString("local_fpr"),c.getString("peer_fpr"));
            } finally { java.util.Arrays.fill(chunk,(byte)0); }
            JSONObject packet=new JSONObject().put("kind","message").put("payload",b64(cipher));
            authenticatedResponse(network,c,id,bytes(packet),g,Collections.singleton("ack"),ids.getString(part),m.getString("id"));
            boolean saved=false;
            try { synchronized(this) {
                JSONObject current=contact(id); if(current.optBoolean("blocked") || current.optBoolean("key_changed")) return;
                JSONArray messages=current.getJSONArray("messages");
                for(int n=0;n<messages.length();n++) { JSONObject item=messages.getJSONObject(n);
                    if(m.getString("id").equals(item.optString("id"))) {
                        // Only this sender owns the pump, but checking the persisted
                        // cursor avoids advancing a changed or cancelled queue item.
                        if(!"queued".equals(item.optString("delivery")) || item.optInt("next_part",-1)!=part) return;
                        item.put("next_part",part+1);
                        if(part+1==count) {item.put("delivery","delivered"); item.remove("part_ids"); item.remove("next_part");}
                        save(); saved=true;
                        // Yield to the other queued messages before the next part.
                        if(part+1<count) schedulePump(id);
                        break;
                    }
                }
            } if(saved) requestDeletion(network); } finally { cancelResponse(network); }
    }
    private void receiveAttachment(String id, JSONObject c, JSONObject msg, long time) throws Exception {
        String attachment=msg.getString("attachment"), messageId=msg.getString("id");
        if(!attachment.matches("[a-f0-9]{64}")) throw new Exception("arquivo inválido");
        String name=attachmentName(msg.getString("name")), mime=attachmentMime(msg.getString("mime"));
        if(!name.equals(msg.getString("name"))) throw new Exception("nome inválido");
        long size=msg.getLong("size"), created=msg.getLong("created"), expires=msg.getLong("expires");
        int part=msg.getInt("part"), count=msg.getInt("parts");
        if(size<0 || size>ATTACHMENT_LIMIT || count!=partCount(size) || part<0 || part>=count || created>time+86400 || expires!=created+QUEUE_AGE || expires<=time) throw new Exception("arquivo inválido");
        String encoded=msg.getString("data"); if(encoded.length() > ((AttachmentStore.CHUNK+2)/3)*4) throw new Exception("fragmento inválido");
        byte[] chunk=un64(encoded); int expected=(int)Math.min(AttachmentStore.CHUNK,size-(long)part*AttachmentStore.CHUNK);
        if(chunk.length!=expected) throw new Exception("fragmento inválido");
        JSONObject seen=c.getJSONObject("seen");
        pruneSeen(c,time);
        JSONObject attachmentSeen=c.optJSONObject("attachment_seen");
        if(seen.has(messageId)) {
            if(attachmentSeen==null || !(attachment+":"+part).equals(attachmentSeen.optString(messageId))) throw new Exception("identificador repetido");
            return;
        }
        if(seen.length()>=20000) throw new Exception("limite de registros");
        if(attachmentSeen==null) { attachmentSeen=new JSONObject(); c.put("attachment_seen",attachmentSeen); }
        JSONObject incoming=c.optJSONObject("attachment_in"); if(incoming==null) { incoming=new JSONObject(); c.put("attachment_in",incoming); }
        JSONObject partial=incoming.optJSONObject(attachment);
        boolean isNew=partial==null;
        if(isNew) {
            JSONArray history=c.getJSONArray("messages");
            for(int i=0;i<history.length();i++) if(attachment.equals(history.getJSONObject(i).optString("id"))) throw new Exception("arquivo repetido");
            if(part!=0 || incoming.length()>=8 || attachmentUsage()+size>ATTACHMENT_TOTAL) throw new Exception("limite de arquivos");
            partial=new JSONObject().put("name",name).put("mime",mime).put("size",size).put("created",created).put("expires",expires).put("next",0);
        }
        if(partial.getInt("next")!=part || !name.equals(partial.getString("name")) || !mime.equals(partial.getString("mime")) || size!=partial.getLong("size") || created!=partial.getLong("created") || expires!=partial.getLong("expires")) throw new Exception("fragmento fora de ordem");
        attachments.put(id,attachment,part,chunk);
        // Reserve room only when the complete attachment becomes visible.
        boolean rotated=part+1==count && makeHistoryRoom(c.getJSONArray("messages"));
        if(isNew) incoming.put(attachment,partial);
        partial.put("next",part+1); seen.put(messageId,time+DEDUP_AGE); attachmentSeen.put(messageId,attachment+":"+part);
        if(part+1==count) {
            incoming.remove(attachment); c.getJSONArray("messages").put(new JSONObject().put("id",attachment).put("type","attachment").put("direction","in").put("name",name).put("mime",mime).put("size",size));
        }
        save(); cleanupRotatedAttachments(rotated);
        if(part+1==count) MessageNotifications.received(context,id);
    }

    /** Constant-time comparison for invitation/acceptance tokens. */
    private static boolean secretEquals(String a,String b) {
        if(a==null || b==null) return false;
        return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8));
    }
    private void pruneSeen(JSONObject c,long time) throws Exception {
        JSONObject seen=c.getJSONObject("seen"), attachmentSeen=c.optJSONObject("attachment_seen");
        java.util.ArrayList<String> expired=new java.util.ArrayList<>();
        for(java.util.Iterator<String> it=seen.keys();it.hasNext();) { String k=it.next(); if(seen.optLong(k)<=time) expired.add(k); }
        for(String k:expired) { seen.remove(k); if(attachmentSeen!=null) attachmentSeen.remove(k); }
    }
    private void expirePartialAttachments() throws Exception {
        JSONObject all=contacts(); boolean changed=false; long time=now();
        for(java.util.Iterator<String> it=all.keys();it.hasNext();) {
            JSONObject partial=all.getJSONObject(it.next()).optJSONObject("attachment_in"); if(partial==null) continue;
            java.util.ArrayList<String> expired=new java.util.ArrayList<>();
            for(java.util.Iterator<String> p=partial.keys();p.hasNext();) { String k=p.next(); if(partial.getJSONObject(k).optLong("expires")<=time) expired.add(k); }
            for(String k:expired) { partial.remove(k); changed=true; }
        }
        if(changed) { save(); sweepAttachments(); }
    }

}

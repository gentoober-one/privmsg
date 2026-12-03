package one.gentoober.privmsg;

import android.content.Context;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.security.keystore.StrongBoxUnavailableException;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted, authenticated local application state; callers serialize transactions. */
public final class SecureStore {
    private static final String ALIAS_V1 = "privmsg-state-v1", ALIAS_V2 = "privmsg-state-v2";
    private static final byte[] MAGIC_V1 = new byte[]{'P','M','S',1}, MAGIC_V2 = new byte[]{'P','M','S',2};
    private static final int MAX_FILE = 16 * 1024 * 1024;
    // A second backend cannot observe a half-migrated keyring in this process.
    private static final Object MIGRATION_LOCK = new Object();
    private final AtomicFile file;
    private final File attachmentDir;
    private final SecretKey key, legacyKey;

    public SecureStore(Context context) throws Exception {
        synchronized (MIGRATION_LOCK) {
            file = new AtomicFile(new File(context.getFilesDir(), "state.bin"));
            attachmentDir = new File(context.getFilesDir(), "attachments");
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            legacyKey = (SecretKey) ks.getKey(ALIAS_V1, null);
            SecretKey current = (SecretKey) ks.getKey(ALIAS_V2, null);
            if (current == null) {
                // Never replace an identity or a partly migrated store whose
                // Keystore entry was lost. A v2 header proves v2 existed.
                if ((legacyKey == null && (hasStateFiles() || hasAttachmentFiles())) || hasV2Artifacts())
                    throw new IllegalStateException("Chave local indisponível");
                current = createKey(context);
            }
            key = current;
            if (legacyKey != null) {
                // Read/authenticate the old state before changing any chunk.
                if (!hasStateFiles() && hasAttachmentFiles()) throw new IllegalStateException("Estado local indisponível");
                JSONObject state = loadInternal();
                AttachmentStore chunks = new AttachmentStore(attachmentDir, key, legacyKey);
                chunks.migrateLegacy();
                saveInternal(state);
                // openRead resolves AtomicFile recovery before we delete v1.
                JSONObject reread = loadInternal();
                if (!reread.toString().equals(state.toString()) || recoveryFilesExist()) throw new IllegalStateException("Migração local incompleta");
                ks.deleteEntry(ALIAS_V1);
            }
        }
    }

    private static SecretKey createKey(Context context) throws Exception {
        boolean strongbox = context.getPackageManager().hasSystemFeature("android.hardware.strongbox_keystore");
        try { return generateKey(strongbox); }
        catch (StrongBoxUnavailableException unavailable) {
            if (!strongbox) throw unavailable;
            return generateKey(false);
        }
    }
    private static SecretKey generateKey(boolean strongbox) throws Exception {
        KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(ALIAS_V2, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true);
        if (strongbox) spec.setIsStrongBoxBacked(true);
        // Android 12–14 can delete keys on screen-lock changes. Use this
        // restriction only on Android 15+, as recommended by Android.
        if (Build.VERSION.SDK_INT >= 35) spec.setUnlockedDeviceRequired(true);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(spec.build()); return generator.generateKey();
    }

    AttachmentStore attachmentStore(Context context) throws Exception {
        return new AttachmentStore(attachmentDir, key, legacyKey);
    }
    void sync() throws Exception { DirectorySync.sync(file.getBaseFile().getParentFile()); }
    private boolean recoveryFilesExist() {
        String path = file.getBaseFile().getAbsolutePath();
        return new File(path + ".bak").exists() || new File(path + ".new").exists();
    }
    private boolean hasStateFiles() { return file.getBaseFile().exists() || recoveryFilesExist(); }
    private boolean hasAttachmentFiles() throws Exception {
        if (!attachmentDir.exists()) return false;
        File[] files=attachmentDir.listFiles();
        if(files==null) throw new IllegalStateException("Armazenamento indisponível");
        return files.length != 0;
    }
    private static boolean headerIs(File file, byte[] magic) throws Exception {
        if (!file.exists()) return false;
        if (!file.isFile() || Files.isSymbolicLink(file.toPath())) throw new IllegalStateException("Arquivo local inválido");
        try (FileInputStream in=new FileInputStream(file)) {
            for(byte b:magic) if(in.read()!=(b&255)) return false;
            return true;
        }
    }
    private boolean hasV2Artifacts() throws Exception {
        String path=file.getBaseFile().getAbsolutePath();
        for(File f:new File[]{file.getBaseFile(),new File(path+".bak"),new File(path+".new")}) if(headerIs(f,MAGIC_V2)) return true;
        if (!attachmentDir.exists()) return false;
        File[] files=attachmentDir.listFiles(); if(files==null) throw new IllegalStateException("Armazenamento indisponível");
        byte[] chunkV2={'P','M','A',2};
        for(File f:files) if(headerIs(f,chunkV2)) return true;
        return false;
    }
    private static boolean startsWith(byte[] data, byte[] magic) {
        if(data.length<magic.length) return false;
        for(int i=0;i<magic.length;i++) if(data[i]!=magic[i]) return false;
        return true;
    }
    public synchronized JSONObject load() throws Exception { return loadInternal(); }
    private JSONObject loadInternal() throws Exception {
        String path = file.getBaseFile().getAbsolutePath();
        if (!file.getBaseFile().exists() && !new File(path + ".bak").exists()) {
            if (new File(path + ".new").exists()) throw new IllegalStateException("Estado local incompleto");
            return new JSONObject();
        }
        byte[] data;
        try (FileInputStream in = file.openRead(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = in.read(buffer)) != -1) {
                if (out.size() + n > MAX_FILE) throw new IllegalStateException("Estado local excede o limite");
                out.write(buffer, 0, n);
            }
            data = out.toByteArray();
        }
        if (data.length < 4 + 12 + 16) throw new IllegalStateException("Estado local inválido");
        byte[] magic; SecretKey decryptionKey;
        if (startsWith(data,MAGIC_V2)) { magic=MAGIC_V2; decryptionKey=key; }
        else if (startsWith(data,MAGIC_V1) && legacyKey!=null) { magic=MAGIC_V1; decryptionKey=legacyKey; }
        else throw new IllegalStateException("Estado local inválido ou chave anterior indisponível");
        byte[] iv = new byte[12]; System.arraycopy(data, 4, iv, 0, iv.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, decryptionKey, new GCMParameterSpec(128, iv)); cipher.updateAAD(magic);
        byte[] plain = cipher.doFinal(data, 4 + iv.length, data.length - 4 - iv.length);
        return new JSONObject(new String(plain, StandardCharsets.UTF_8));
    }
    public synchronized void save(JSONObject state) throws Exception { saveInternal(state); }
    private void saveInternal(JSONObject state) throws Exception {
        byte[] plain = state.toString().getBytes(StandardCharsets.UTF_8);
        if (plain.length > MAX_FILE - 64) throw new IllegalArgumentException("Estado local excede o limite");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV(); if (iv.length != 12) throw new IllegalStateException("IV inválido");
        cipher.updateAAD(MAGIC_V2); byte[] encrypted = cipher.doFinal(plain);
        FileOutputStream out = null;
        try {
            out = file.startWrite(); out.write(MAGIC_V2); out.write(iv); out.write(encrypted); out.getFD().sync();
            file.finishWrite(out); out = null; DirectorySync.sync(file.getBaseFile().getParentFile());
        } catch (Exception error) { if (out != null) file.failWrite(out); throw error; }
    }
}

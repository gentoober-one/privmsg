package one.gentoober.privmsg;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted, authenticated local application state; callers serialize transactions. */
public final class SecureStore {
    private static final String ALIAS = "privmsg-state-v1";
    private static final byte[] MAGIC = new byte[]{'P','M','S',1};
    private static final int MAX_FILE = 16 * 1024 * 1024;
    private final AtomicFile file;
    private final SecretKey key;

    public SecureStore(Context context) throws Exception {
        file = new AtomicFile(new File(context.getFilesDir(), "state.bin"));
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey existing = (SecretKey) ks.getKey(ALIAS, null);
        if (existing == null) {
            // Losing a key must not silently replace an existing identity.
            if (hasStateFiles()) throw new IllegalStateException("Chave local indisponível");
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
            existing = generator.generateKey();
        }
        key = existing;
    }

    AttachmentStore attachmentStore(Context context) throws Exception {
        return new AttachmentStore(new File(context.getFilesDir(), "attachments"), key);
    }

    void sync() throws Exception { DirectorySync.sync(file.getBaseFile().getParentFile()); }

    private boolean hasStateFiles() {
        String path = file.getBaseFile().getAbsolutePath();
        return file.getBaseFile().exists() || new File(path + ".bak").exists() || new File(path + ".new").exists();
    }

    public synchronized JSONObject load() throws Exception {
        String path = file.getBaseFile().getAbsolutePath();
        if (!file.getBaseFile().exists() && !new File(path + ".bak").exists()) {
            if (new File(path + ".new").exists()) throw new IllegalStateException("Estado local incompleto");
            return new JSONObject();
        }
        byte[] data;
        try (FileInputStream in = file.openRead(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (out.size() + n > MAX_FILE) throw new IllegalStateException("Estado local excede o limite");
                out.write(buffer, 0, n);
            }
            data = out.toByteArray();
        }
        if (data.length < MAGIC.length + 12 + 16) throw new IllegalStateException("Estado local inválido");
        for (int i = 0; i < MAGIC.length; i++) if (data[i] != MAGIC[i]) throw new IllegalStateException("Estado local inválido");
        byte[] iv = new byte[12];
        System.arraycopy(data, MAGIC.length, iv, 0, iv.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        cipher.updateAAD(MAGIC);
        byte[] plain = cipher.doFinal(data, MAGIC.length + iv.length, data.length - MAGIC.length - iv.length);
        return new JSONObject(new String(plain, StandardCharsets.UTF_8));
    }

    public synchronized void save(JSONObject state) throws Exception {
        byte[] plain = state.toString().getBytes(StandardCharsets.UTF_8);
        if (plain.length > MAX_FILE - 64) throw new IllegalArgumentException("Estado local excede o limite");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new IllegalStateException("IV inválido");
        cipher.updateAAD(MAGIC);
        byte[] encrypted = cipher.doFinal(plain);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(MAGIC);
            out.write(iv);
            out.write(encrypted);
            out.getFD().sync();
            file.finishWrite(out);
            out = null;
            DirectorySync.sync(file.getBaseFile().getParentFile());
        } catch (Exception error) {
            if (out != null) file.failWrite(out);
            throw error;
        }
    }
}

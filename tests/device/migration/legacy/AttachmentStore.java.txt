package one.gentoober.privmsg;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted authenticated chunks; names reveal only random protocol IDs and indexes. */
final class AttachmentStore {
    static final int CHUNK = 256 * 1024;
    private static final byte[] MAGIC = {'P', 'M', 'A', 1};
    private final File root;
    private final SecretKey key;
    AttachmentStore(File root, SecretKey key) throws IOException {
        if (root == null || key == null || (!root.isDirectory() && !root.mkdirs())) throw new IOException("Armazenamento indisponível");
        this.root = root; this.key = key;
    }
    private static void validate(String relation, String message, int part) throws IOException {
        if (relation == null || !relation.matches("[a-f0-9]{64}") || message == null || !message.matches("[a-f0-9]{64}") || part < 0 || part >= 200)
            throw new IOException("Identificador inválido");
    }
    private File path(String relation, String message, int part) throws IOException {
        validate(relation, message, part);
        return new File(root, relation + "-" + message + "-" + part);
    }
    private byte[] aad(String relation, String message, int part) {
        return ("privmsg-attachment-v1:" + relation + ":" + message + ":" + part).getBytes(StandardCharsets.US_ASCII);
    }
    void put(String relation, String message, int part, byte[] data) throws Exception {
        File target = path(relation, message, part);
        if (data == null || data.length > CHUNK) throw new IOException("Fragmento inválido");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key); cipher.updateAAD(aad(relation, message, part));
        byte[] nonce = cipher.getIV(); if (nonce.length != 12) throw new IOException("IV inválido");
        byte[] encrypted = cipher.doFinal(data);
        File temporary = File.createTempFile("chunk-", ".new", root);
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(MAGIC); out.write(nonce); out.write(encrypted); out.getFD().sync();
            }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            DirectorySync.sync(root);
        } finally { Files.deleteIfExists(temporary.toPath()); }
    }
    byte[] get(String relation, String message, int part) throws Exception {
        File source = path(relation, message, part);
        long length = source.length();
        if (length < 32 || length > CHUNK + 32) throw new IOException("Fragmento indisponível");
        byte[] blob = new byte[(int) length];
        try (FileInputStream in = new FileInputStream(source)) {
            int off = 0, n;
            while (off < blob.length && (n = in.read(blob, off, blob.length - off)) != -1) off += n;
            if (off != blob.length || in.read() != -1) throw new IOException("Fragmento incompleto");
        }
        for (int i = 0; i < MAGIC.length; i++) if (blob[i] != MAGIC[i]) throw new IOException("Fragmento inválido");
        byte[] nonce = java.util.Arrays.copyOfRange(blob, 4, 16);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce)); cipher.updateAAD(aad(relation, message, part));
        return cipher.doFinal(blob, 16, blob.length - 16);
    }
    void sync() throws IOException { DirectorySync.sync(root); }
    void sweep(java.util.Set<String> keep) throws IOException {
        File[] files = root.listFiles(); if (files == null) throw new IOException("Armazenamento indisponível");
        boolean changed = false;
        for (File file : files) {
            if (!keep.contains(file.getName())) changed |= Files.deleteIfExists(file.toPath());
        }
        if (changed) DirectorySync.sync(root);
    }
    static String chunkName(String relation, String message, int part) throws IOException {
        validate(relation, message, part); return relation + "-" + message + "-" + part;
    }
    void delete(String relation, String message, int parts) throws IOException {
        boolean changed = false;
        for (int i = 0; i < parts; i++) changed |= Files.deleteIfExists(path(relation, message, i).toPath());
        if (changed) DirectorySync.sync(root);
    }
}

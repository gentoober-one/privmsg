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
    private static final byte[] MAGIC_V1 = {'P', 'M', 'A', 1};
    private static final byte[] MAGIC_V2 = {'P', 'M', 'A', 2};
    private final File root;
    private final SecretKey key;
    private final SecretKey legacyKey;
    AttachmentStore(File root, SecretKey key) throws IOException { this(root, key, null); }
    AttachmentStore(File root, SecretKey key, SecretKey legacyKey) throws IOException {
        if (root == null || key == null || (!root.isDirectory() && !root.mkdirs())) throw new IOException("Armazenamento indisponível");
        this.root = root; this.key = key; this.legacyKey = legacyKey;
    }
    private static void validate(String relation, String message, int part) throws IOException {
        if (relation == null || !relation.matches("[a-f0-9]{64}") || message == null || !message.matches("[a-f0-9]{64}") || part < 0 || part >= 1024)
            throw new IOException("Identificador inválido");
    }
    private File path(String relation, String message, int part) throws IOException {
        validate(relation, message, part);
        return new File(root, relation + "-" + message + "-" + part);
    }
    private byte[] aad(String relation, String message, int part, int version) {
        return ("privmsg-attachment-v" + version + ":" + relation + ":" + message + ":" + part).getBytes(StandardCharsets.US_ASCII);
    }
    void put(String relation, String message, int part, byte[] data) throws Exception {
        File target = path(relation, message, part);
        if (data == null || data.length > CHUNK) throw new IOException("Fragmento inválido");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key); cipher.updateAAD(aad(relation, message, part, 2));
        byte[] nonce = cipher.getIV(); if (nonce.length != 12) throw new IOException("IV inválido");
        byte[] encrypted = cipher.doFinal(data);
        File temporary = File.createTempFile("chunk-", ".new", root);
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(MAGIC_V2); out.write(nonce); out.write(encrypted); out.getFD().sync();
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
        int version;
        if (hasMagic(blob, MAGIC_V2)) version = 2;
        else if (hasMagic(blob, MAGIC_V1) && legacyKey != null) version = 1;
        else throw new IOException("Fragmento inválido ou chave anterior indisponível");
        byte[] nonce = java.util.Arrays.copyOfRange(blob, 4, 16);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, version == 1 ? legacyKey : key, new GCMParameterSpec(128, nonce)); cipher.updateAAD(aad(relation, message, part, version));
        return cipher.doFinal(blob, 16, blob.length - 16);
    }
    private static boolean hasMagic(byte[] data, byte[] magic) {
        if (data.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) if (data[i] != magic[i]) return false;
        return true;
    }

    // Called only while SecureStore constructs the new version, before exposing
    // the store to callers. Each rename leaves either the old or the new chunk.
    void migrateLegacy() throws Exception {
        File[] files = root.listFiles();
        if (files == null) throw new IOException("Armazenamento indisponível");
        boolean removedTemporary = false;
        for (File item : files) {
            String name = item.getName();
            if (name.matches("chunk-[A-Za-z0-9-]+\\.new")) {
                if (!item.isFile() || Files.isSymbolicLink(item.toPath())) throw new IOException("Fragmento inválido");
                removedTemporary |= Files.deleteIfExists(item.toPath());
                continue;
            }
            if (!item.isFile() || Files.isSymbolicLink(item.toPath()) || !name.matches("[a-f0-9]{64}-[a-f0-9]{64}-(?:0|[1-9][0-9]{0,2})"))
                throw new IOException("Arquivo desconhecido no armazenamento");
            String relation=name.substring(0,64), message=name.substring(65,129);
            int part=Integer.parseInt(name.substring(130));
            // get authenticates both formats; re-encrypt only legacy chunks.
            byte[] header=new byte[4];
            try (FileInputStream in=new FileInputStream(item)) {
                if (in.read(header)!=header.length) throw new IOException("Fragmento inválido");
            }
            byte[] plain=get(relation,message,part);
            if (hasMagic(header,MAGIC_V1)) put(relation,message,part,plain);
            else if (!hasMagic(header,MAGIC_V2)) throw new IOException("Fragmento inválido");
        }
        if (removedTemporary) DirectorySync.sync(root);
        // Verify the final durable form before the old Keystore alias is removed.
        files=root.listFiles(); if (files==null) throw new IOException("Armazenamento indisponível");
        for (File item:files) {
            String name=item.getName();
            if (!item.isFile() || Files.isSymbolicLink(item.toPath()) || !name.matches("[a-f0-9]{64}-[a-f0-9]{64}-(?:0|[1-9][0-9]{0,2})")) throw new IOException("Arquivo desconhecido no armazenamento");
            byte[] header=new byte[4]; try(FileInputStream in=new FileInputStream(item)) { if(in.read(header)!=4 || !hasMagic(header,MAGIC_V2)) throw new IOException("Fragmento antigo"); }
            get(name.substring(0,64),name.substring(65,129),Integer.parseInt(name.substring(130)));
        }
        DirectorySync.sync(root);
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

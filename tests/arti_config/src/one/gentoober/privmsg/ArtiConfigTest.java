package one.gentoober.privmsg;

import android.content.Context;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Exercises the actual generated TOML against a separately built Arti. */
public final class ArtiConfigTest {
    private static void field(String name, Object target, Object value) throws Exception {
        Field field = ArtiBackend.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        File root = new File(args[0]), state = new File(root, "state"), cache = new File(root, "cache"), auth = new File(root, "auth");
        check(state.mkdir() && cache.mkdir() && auth.mkdir(), "diretórios de teste indisponíveis");
        Files.setPosixFilePermissions(state.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        Files.setPosixFilePermissions(cache.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        Files.setPosixFilePermissions(auth.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        field("state", null, state); field("cache", null, cache); field("clientAuthDir", null, auth);
        File ports = new File(root, "ports.json");
        Context context = new Context(new File(root, "context"), root.toString());
        String first = "a".repeat(64), second = "b".repeat(64);
        try (ServerSocket one = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
             ServerSocket two = new ServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
            ArtiBackend a = new ArtiBackend(context, first, data -> data);
            ArtiBackend b = new ArtiBackend(context, second, data -> data,"A".repeat(52),null,null);
            field("listener", a, one); field("listener", b, two);
            Map<String, ArtiBackend> relations = new LinkedHashMap<>();
            relations.put(first, a); relations.put(second, b);
            Method config = ArtiBackend.class.getDeclaredMethod("config", Map.class, File.class);
            config.setAccessible(true);
            String toml = (String) config.invoke(null, relations, ports);
            for (String id : new String[]{first, second}) {
                String section = toml.split("\\[onion_services\\.\\\"" + id + "\\\"\\]", 2)[1].split("\\[onion_services\\.", 2)[0];
                check(section.contains("max_concurrent_streams_per_circuit=8\n"), "limite ausente");
                check(section.contains("rate_limit_at_intro=[25,200]\n"), "taxa ausente");
            }
            check(!toml.contains("enable_pow"), "PoW não está disponível nesta compilação");
            check(toml.contains("[onion_services.\""+second+"\".restricted_discovery]\nenabled=true"), "serviço restrito ausente");
            check(toml.contains("[[storage.keystore.ctor.clients]]"), "keyring cliente ausente");
            File conf = new File(root, "active.toml");
            Files.write(conf.toPath(), toml.getBytes(StandardCharsets.UTF_8));
            File log = new File(root, "arti.log");
            Process key = new ProcessBuilder(args[1], "-c", conf.toString(), "hss", "-n", first,
                    "onion-address", "--generate", "if-needed").redirectErrorStream(true).redirectOutput(log).start();
            check(key.waitFor(30, TimeUnit.SECONDS), "validação da configuração excedeu o prazo");
            check(key.exitValue() == 0, "Arti recusou a configuração do serviço: " + Files.readString(log.toPath()));
            Process proxy = new ProcessBuilder(args[1], "-c", conf.toString(), "proxy")
                    .redirectErrorStream(true).redirectOutput(log).start();
            try {
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
                while (proxy.isAlive() && !ports.isFile() && System.nanoTime() < until) Thread.sleep(100);
                check(proxy.isAlive() && ports.isFile(), "Arti não iniciou com os limites");
            } finally {
                proxy.destroy();
                if (!proxy.waitFor(10, TimeUnit.SECONDS)) { proxy.destroyForcibly(); proxy.waitFor(); }
            }
        }
        System.out.println("PASS: limites em ambos serviços e inicialização com Arti real");
    }
}

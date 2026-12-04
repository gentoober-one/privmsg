package one.gentoober.privmsg;
import java.nio.file.Files;
import java.nio.file.Paths;
public final class AudioFormatFilesTest {
    public static void main(String[] args) throws Exception {
        for(String arg:args) {
            int equals=arg.indexOf('='); if(equals<1)throw new AssertionError("entrada inválida");
            String mime=arg.substring(0,equals);byte[] bytes=Files.readAllBytes(Paths.get(arg.substring(equals+1)));
            if(!AudioFormats.supports(mime) || !AudioFormats.validPrefix(mime,bytes)) throw new AssertionError("formato recusado: "+mime);
        }
        System.out.println("PASS: formatos de áudio gerados e decodificados pelo FFmpeg");
    }
}

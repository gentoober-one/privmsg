package one.gentoober.privmsg;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class AudioFormatsTest {
    private static void check(boolean value,String why) { if(!value)throw new AssertionError(why); }
    private static byte[] ascii(String value) { return value.getBytes(StandardCharsets.US_ASCII); }
    private static void good(String mime,byte[] prefix) {
        check(AudioFormats.supports(mime),"MIME recusado: "+mime);
        check(AudioFormats.validPrefix(mime,prefix),"prefixo recusado: "+mime);
        check(AudioFormats.validPrefix(mime.toUpperCase(java.util.Locale.ROOT),prefix),"MIME maiúsculo recusado: "+mime);
    }
    private static void bad(String mime,byte[] prefix) { check(!AudioFormats.validPrefix(mime,prefix),"prefixo inválido aceito: "+mime); }
    public static void main(String[] args) {
        byte[] wav=ascii("RIFF1234WAVE");
        for(String type:new String[]{"audio/wav","audio/x-wav","audio/wave","audio/vnd.wave"})good(type,wav);
        byte[] frame={(byte)0xff,(byte)0xfb,(byte)0x90,0x64};byte[] id3={'I','D','3',4,0,0,0,0,0,0};
        for(String type:new String[]{"audio/mpeg","audio/mp3","audio/x-mp3"}) {good(type,frame);good(type,id3);}
        byte[] mp4={0,0,0,24,'f','t','y','p','M','4','A',' ',0,0,0,0};
        for(String type:new String[]{"audio/mp4","audio/m4a","audio/x-m4a","audio/3gpp","audio/3gpp2"})good(type,mp4);
        byte[] ogg=new byte[27];System.arraycopy(ascii("OggS"),0,ogg,0,4);ogg[5]=2;
        for(String type:new String[]{"audio/ogg","audio/opus","audio/vorbis","audio/x-vorbis+ogg"})good(type,ogg);
        byte[] flac=ascii("fLaC0000");good("audio/flac",flac);good("audio/x-flac",flac);
        good("audio/amr",ascii("#!AMR\n"));good("audio/amr-wb",ascii("#!AMR-WB\n"));
        byte[] aac={(byte)0xff,(byte)0xf1,0x50,(byte)0x80,0,(byte)0xff,(byte)0xfc};
        for(String type:new String[]{"audio/aac","audio/aacp","audio/x-aac"})good(type,aac);
        byte[] webm={0x1a,0x45,(byte)0xdf,(byte)0xa3,0,0,'w','e','b','m'};good("audio/webm",webm);
        byte[] playlist=ascii("#EXTM3U\nhttps://example.invalid/stream\n"), url=ascii("https://example.invalid/audio");
        for(String type:new String[]{"audio/wav","audio/mpeg","audio/mp4","audio/ogg","audio/flac","audio/amr","audio/aac","audio/webm"}) {
            bad(type,playlist);bad(type,url);bad(type,new byte[0]);bad(type,null);
        }
        for(String type:new String[]{"audio/x-mpegurl","audio/mpegurl","application/vnd.apple.mpegurl","audio/x-scpls","text/plain","application/octet-stream"}) {
            check(!AudioFormats.supports(type),"playlist aceita: "+type);bad(type,wav);
        }
        byte[] broken=Arrays.copyOf(id3,id3.length);broken[6]=(byte)128;bad("audio/mpeg",broken);
        broken=Arrays.copyOf(frame,frame.length);broken[1]=(byte)0xe9;bad("audio/mpeg",broken);
        broken=Arrays.copyOf(mp4,mp4.length);broken[3]=12;bad("audio/mp4",broken);
        broken=Arrays.copyOf(ogg,ogg.length);broken[4]=1;bad("audio/ogg",broken);
        broken=Arrays.copyOf(aac,aac.length);broken[2]=(byte)0x7c;bad("audio/aac",broken);
        broken=Arrays.copyOf(webm,webm.length);broken[6]='x';bad("audio/webm",broken);
        bad("audio/opus",Arrays.copyOf(ogg,26));bad("audio/wav",Arrays.copyOf(wav,11));
        check(!AudioFormats.supports(null),"MIME nulo aceito");
        System.out.println("PASS: WAV, MP3, MP4/M4A, Ogg/Opus, FLAC, AMR, AAC e WebM; playlists e cabeçalhos inválidos recusados");
    }
}

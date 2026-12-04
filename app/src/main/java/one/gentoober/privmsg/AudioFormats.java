package one.gentoober.privmsg;

import java.util.Locale;

/** Bounded, conservative media-container sniffing. This is not a decoder or a
 * proof that arbitrary input is safe; the platform still validates the media. */
final class AudioFormats {
    private AudioFormats() { }

    private static String group(String mime) {
        if (mime == null || mime.length() > 100) return "";
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "audio/wav": case "audio/x-wav": case "audio/wave": case "audio/vnd.wave": return "wav";
            case "audio/mpeg": case "audio/mp3": case "audio/x-mp3": return "mp3";
            case "audio/mp4": case "audio/m4a": case "audio/x-m4a": case "audio/3gpp": case "audio/3gpp2": return "mp4";
            case "audio/ogg": case "audio/opus": case "audio/vorbis": case "audio/x-vorbis+ogg": return "ogg";
            case "audio/flac": case "audio/x-flac": return "flac";
            case "audio/amr": return "amr";
            case "audio/amr-wb": return "amr-wb";
            case "audio/aac": case "audio/aacp": case "audio/x-aac": return "aac";
            case "audio/webm": return "webm";
            default: return "";
        }
    }
    static boolean supports(String mime) { return !group(mime).isEmpty(); }
    private static boolean ascii(byte[] data, int offset, String text) {
        if (data == null || offset < 0 || offset > data.length - text.length()) return false;
        for (int i = 0; i < text.length(); i++) if ((data[offset+i] & 255) != text.charAt(i)) return false;
        return true;
    }
    private static int u(byte value) { return value & 255; }

    /** prefix is a bounded initial read of the attachment, not a full parse. */
    static boolean validPrefix(String mime, byte[] prefix) {
        if (prefix == null) return false;
        switch (group(mime)) {
            case "wav":
                return prefix.length >= 12 && ascii(prefix,0,"RIFF") && ascii(prefix,8,"WAVE");
            case "mp3":
                if (prefix.length >= 10 && ascii(prefix,0,"ID3")) {
                    int version=u(prefix[3]);
                    if (version < 2 || version > 4 || u(prefix[4]) == 255) return false;
                    for (int i=6; i<10; i++) if ((u(prefix[i]) & 128) != 0) return false;
                    return true;
                }
                if (prefix.length < 4 || u(prefix[0]) != 255 || (u(prefix[1]) & 224) != 224) return false;
                int version = (u(prefix[1]) >> 3) & 3, layer = (u(prefix[1]) >> 1) & 3;
                int bitrate = (u(prefix[2]) >> 4) & 15, rate = (u(prefix[2]) >> 2) & 3;
                return version != 1 && layer != 0 && bitrate != 0 && bitrate != 15 && rate != 3;
            case "mp4":
                if (prefix.length < 12 || !ascii(prefix,4,"ftyp")) return false;
                long box = ((long)u(prefix[0]) << 24) | ((long)u(prefix[1]) << 16) | ((long)u(prefix[2]) << 8) | u(prefix[3]);
                return box >= 16 && box <= 1024 * 1024 && (box & 3) == 0;
            case "ogg":
                return prefix.length >= 27 && ascii(prefix,0,"OggS") && u(prefix[4]) == 0 && (u(prefix[5]) & 248) == 0;
            case "flac":
                return prefix.length >= 8 && ascii(prefix,0,"fLaC");
            case "amr": return ascii(prefix,0,"#!AMR\n");
            case "amr-wb": return ascii(prefix,0,"#!AMR-WB\n");
            case "aac":
                if (prefix.length < 7 || u(prefix[0]) != 255 || (u(prefix[1]) & 246) != 240) return false;
                int frequency = (u(prefix[2]) >> 2) & 15;
                int frame = ((u(prefix[3]) & 3) << 11) | (u(prefix[4]) << 3) | (u(prefix[5]) >> 5);
                return frequency < 13 && frame >= ((u(prefix[1]) & 1) == 0 ? 9 : 7);
            case "webm":
                if (prefix.length < 8 || u(prefix[0]) != 0x1a || u(prefix[1]) != 0x45 || u(prefix[2]) != 0xdf || u(prefix[3]) != 0xa3) return false;
                int bound = Math.min(prefix.length, 256);
                for (int i=4; i<=bound-4; i++) if (ascii(prefix,i,"webm")) return true;
                return false;
            default: return false;
        }
    }
}

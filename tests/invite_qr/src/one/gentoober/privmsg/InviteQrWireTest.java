package one.gentoober.privmsg;

import android.content.Context;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import org.json.JSONObject;
import java.io.File;
import java.util.EnumMap;

/** Real signed v1/v2 invitations with disposable GnuPG homes, Tor stub. */
public final class InviteQrWireTest {
    private static void roundtrip(String value) throws Exception {
        EnumMap<EncodeHintType,Object> hints=new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.L);
        hints.put(EncodeHintType.MARGIN,4);
        hints.put(EncodeHintType.CHARACTER_SET,"UTF-8");
        BitMatrix bits=new QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,1,1,hints);
        int width=bits.getWidth(),height=bits.getHeight(), scale=4;
        int[] pixels=new int[width*height*scale*scale];
        for(int y=0;y<height*scale;y++) for(int x=0;x<width*scale;x++) pixels[y*width*scale+x]=bits.get(x/scale,y/scale)?0xff000000:0xffffffff;
        String decoded=new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width*scale,height*scale,pixels)))).getText();
        if(!value.equals(decoded))throw new AssertionError("QR não preservou convite");
        System.out.println("PASS: convite " + (value.startsWith("privmsg2:") ? "v2" : "v1") + ", " + value.length() + " caracteres, QR íntegro");
    }
    public static void main(String[] args) throws Exception {
        AndroidBackend backend=new AndroidBackend(new Context(new File(args[0],"profile")));
        backend.call("create_profile",new JSONObject());
        roundtrip(backend.call("create_invite",new JSONObject().put("alias","TesteA")).getString("invite"));
        roundtrip(backend.call("create_invite_v2",new JSONObject().put("alias","TesteB")).getString("invite"));
    }
}

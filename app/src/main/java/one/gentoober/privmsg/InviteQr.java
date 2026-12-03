package one.gentoober.privmsg;

import android.graphics.Bitmap;
import android.graphics.Color;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;

/** Creates an invitation QR only in memory; oversized invitations are never truncated. */
final class InviteQr {
    // Maximum data bytes of a version-40 QR in byte mode at error correction L.
    static final int MAX_BYTES = 2953;
    static Bitmap encode(String invite) throws WriterException {
        if (invite == null || invite.isEmpty() || invite.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new WriterException("Convite grande demais para um QR");
        EnumMap<EncodeHintType,Object> hints=new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.L);
        hints.put(EncodeHintType.MARGIN,4);
        hints.put(EncodeHintType.CHARACTER_SET,"UTF-8");
        BitMatrix matrix=new QRCodeWriter().encode(invite,BarcodeFormat.QR_CODE,1,1,hints);
        int width=matrix.getWidth(), height=matrix.getHeight();
        int[] pixels=new int[width*height];
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) pixels[y*width+x]=matrix.get(x,y)?Color.BLACK:Color.WHITE;
        Bitmap small=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888);
        Bitmap enlarged=Bitmap.createScaledBitmap(small,width*4,height*4,false);
        if(enlarged!=small) small.recycle();
        return enlarged;
    }
}

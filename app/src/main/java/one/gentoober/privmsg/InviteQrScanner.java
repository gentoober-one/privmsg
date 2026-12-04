package one.gentoober.privmsg;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Bounded in-memory QR decoding; never writes image or decoded content to disk. */
final class InviteQrScanner {
    private static final int MAX_PIXELS=4*1024*1024;
    private InviteQrScanner() { }

    static byte[] copyLuma(ByteBuffer source,int rowStride,int pixelStride,int width,int height) {
        if(source==null || rowStride<=0 || pixelStride<=0 || width<=0 || height<=0
                || (long)width*height>MAX_PIXELS || (long)(width-1)*pixelStride>=rowStride)
            throw new IllegalArgumentException("Imagem indisponível");
        int base=source.position();
        long last=(long)base+(long)(height-1)*rowStride+(long)(width-1)*pixelStride;
        if(last>=source.limit()) throw new IllegalArgumentException("Imagem indisponível");
        byte[] result=new byte[width*height];
        ByteBuffer data=source.duplicate();
        for(int y=0;y<height;y++) {
            int row=base+y*rowStride, target=y*width;
            if(pixelStride==1) { data.position(row); data.get(result,target,width); }
            else for(int x=0;x<width;x++) result[target+x]=data.get(row+x*pixelStride);
        }
        return result;
    }

    static String decode(byte[] luminance,int width,int height) {
        if(luminance==null || width<=0 || height<=0 || (long)width*height>MAX_PIXELS || luminance.length!=width*height)
            return null;
        Map<DecodeHintType,Object> hints=new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS,Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER,Boolean.TRUE);
        // Try the camera frame as-is first. Some rotated high-density QRs are
        // not detected in that orientation, so rotate only after a failed try.
        byte[] current=luminance;
        try {
            for(int turn=0;turn<4;turn++) {
                QRCodeReader reader=new QRCodeReader();
                try {
                    PlanarYUVLuminanceSource source=new PlanarYUVLuminanceSource(current,width,height,0,0,width,height,false);
                    return reader.decode(new BinaryBitmap(new HybridBinarizer(source)),hints).getText();
                } catch(ReaderException | IllegalArgumentException invalid) { /* Try next orientation. */ }
                finally { reader.reset(); }
                if(turn<3) {
                    byte[] next=new byte[current.length];
                    for(int y=0;y<height;y++)for(int x=0;x<width;x++)next[x*height+(height-1-y)]=current[y*width+x];
                    if(current!=luminance)java.util.Arrays.fill(current,(byte)0);
                    current=next;int t=width;width=height;height=t;
                }
            }
            return null;
        } finally { if(current!=luminance)java.util.Arrays.fill(current,(byte)0); }
    }
}

package one.gentoober.privmsg;

import android.content.Context;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import org.json.JSONObject;

/** Real backend/GnuPG invitations, synthetic Tor and Nostr transports. */
public final class RealInviteQrTest {
    static void check(boolean value,String reason) {if(!value)throw new AssertionError(reason);}
    static void exercise(String invite,int version) throws Exception {
        check(InviteInput.looksComplete(invite),"incomplete backend invitation v"+version);
        EnumMap<EncodeHintType,Object> hints=new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.L);
        hints.put(EncodeHintType.MARGIN,4);
        hints.put(EncodeHintType.CHARACTER_SET,"UTF-8");
        BitMatrix matrix;
        try {matrix=new QRCodeWriter().encode(invite,BarcodeFormat.QR_CODE,1,1,hints);}
        catch(WriterException tooLarge) {
            check(invite.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>2953,"unexpected QR failure v"+version);
            System.out.println("v"+version+": convite real excede capacidade de QR ("+invite.length()+" caracteres); cópia necessária");
            return;
        }
        int width=matrix.getWidth()*4, height=matrix.getHeight()*4,stride=width*2+8;
        ByteBuffer padded=ByteBuffer.allocate(7+stride*height);padded.position(7);
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)padded.put(7+y*stride+x*2,matrix.get(x/4,y/4)?(byte)0:(byte)255);
        byte[] luminance=InviteQrScanner.copyLuma(padded,stride,2,width,height);
        check(invite.equals(InviteQrScanner.decode(luminance,width,height)),"QR perdeu bytes v"+version);
        byte[] rotated=luminance;
        for(int turn=1;turn<=3;turn++) {
            byte[] next=new byte[rotated.length];
            for(int y=0;y<height;y++)for(int x=0;x<width;x++)next[x*height+(height-1-y)]=rotated[y*width+x];
            int t=width;width=height;height=t;rotated=next;
            check(invite.equals(InviteQrScanner.decode(rotated,width,height)),"QR girado perdeu bytes v"+version);
        }
        System.out.println("v"+version+": convite real " + invite.length() + " caracteres decodificado sem alteração nos quatro giros");
    }
    public static void main(String[] args) throws Exception {
        Context context=new Context(new File(args[0],"qr-real"));
        AndroidBackend backend=new AndroidBackend(context);
        backend.call("create_profile",new JSONObject());
        String[] actions={"create_invite","create_invite_v2","create_invite_v3"};
        for(int i=0;i<actions.length;i++) {
            JSONObject options=new JSONObject().put("alias","Sintético");
            if(i==2)options.put("relay","wss://relay.nostr.net");
            exercise(backend.call(actions[i],options).getString("invite"),i+1);
        }
        check(InviteQrScanner.decode(new byte[256],16,16)==null,"QR inexistente aceito");
        ByteBuffer row=ByteBuffer.wrap(new byte[]{9,1,2,3,0,4,5,6});row.position(1);
        check(java.util.Arrays.equals(new byte[]{1,2,3,4,5,6},InviteQrScanner.copyLuma(row,4,1,3,2)),"rowStride/pixelStride=1 incorreto");
        BitMatrix other=new QRCodeWriter().encode("https://example.invalid",BarcodeFormat.QR_CODE,256,256);
        byte[] pixels=new byte[256*256];for(int i=0;i<pixels.length;i++)pixels[i]=other.get(i%256,i/256)?(byte)0:(byte)255;
        check(!InviteInput.looksComplete(InviteQrScanner.decode(pixels,256,256)),"URL aceita como convite");
        System.out.println("Scanner de convites: testes concluídos; transportes simulados, GnuPG real.");
    }
}

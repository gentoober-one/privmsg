package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.common.BitMatrix;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Isolated scanner probe. No camera frames, contacts or invitation values are written. */
public final class QrCameraProbe extends Instrumentation {
    private boolean physical;
    @Override public void onCreate(Bundle args) {super.onCreate(args);physical=args!=null && "physical".equals(args.getString("mode"));start();}
    private <T> T ui(Callable<T> fn) throws Exception {FutureTask<T> task=new FutureTask<>(fn);runOnMainSync(task);return task.get();}
    private static void check(boolean value,String why) {if(!value)throw new AssertionError(why);}
    private void cameraReady(InviteScanActivity activity,Field field) throws Exception {
        long deadline=SystemClock.uptimeMillis()+12000;
        while(SystemClock.uptimeMillis()<deadline) {
            if(ui(()->field.get(activity)!=null))return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Camera2 did not open a capture session");
    }
    @Override public void onStart() {
        Bundle result=new Bundle();InviteScanActivity activity=null;
        try {
            if(physical) {
                Intent hostIntent=new Intent(getTargetContext(),QrProbeHost.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                QrProbeHost host=(QrProbeHost)startActivitySync(hostIntent);
                long deadline=SystemClock.uptimeMillis()+120000;
                while(!host.done && SystemClock.uptimeMillis()<deadline)SystemClock.sleep(100);
                String wrapper="{\"public_key\":\"YQ==\",\"signed\":\"Yg==\"}";
                String expected="privmsg3:"+Base64.getUrlEncoder().encodeToString(wrapper.getBytes(StandardCharsets.UTF_8));
                boolean passed=host.done && host.result==android.app.Activity.RESULT_OK && expected.equals(host.invite);
                ui(()->{host.finish();return null;});
                check(passed,"Physical QR was not read exactly within deadline");
                result.putString("result","PASS: physical synthetic QR returned intact");finish(0,result);return;
            }
            for(int version=1;version<=3;version++) {
                String wrapper="{\"public_key\":\"YQ==\",\"signed\":\"Yg==\"}";
                String value="privmsg"+version+":"+Base64.getUrlEncoder().encodeToString(wrapper.getBytes(StandardCharsets.UTF_8));
                BitMatrix m=new QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,512,512);
                byte[] y=new byte[512*512];for(int p=0;p<y.length;p++)y[p]=m.get(p%512,p/512)?(byte)0:(byte)255;
                String decoded=InviteQrScanner.decode(y,512,512);
                check(value.equals(decoded) && InviteInput.looksComplete(decoded),"Synthetic QR decoding failed");
            }
            Intent intent=new Intent(getTargetContext(),InviteScanActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity=(InviteScanActivity)startActivitySync(intent);waitForIdleSync();
            final InviteScanActivity screen=activity;
            check(ui(()->(screen.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0),"Scanner did not protect screenshots by default");
            Field session=InviteScanActivity.class.getDeclaredField("session");session.setAccessible(true);
            Method close=InviteScanActivity.class.getDeclaredMethod("closeCamera");close.setAccessible(true);
            Method start=InviteScanActivity.class.getDeclaredMethod("startIfReady");start.setAccessible(true);
            for(int i=0;i<8;i++) {
                cameraReady(screen,session);SystemClock.sleep(120);
                ui(()->{close.invoke(screen);start.invoke(screen);return null;});
            }
            cameraReady(screen,session);
            ui(()->{screen.finish();return null;});waitForIdleSync();activity=null;
            result.putString("result","PASS: synthetic v1/v2/v3; Camera2 session, eight close/reopen cycles, default FLAG_SECURE");
            finish(0,result);
        } catch(Throwable error) {
            if(activity!=null){InviteScanActivity a=activity;try{ui(()->{a.finish();return null;});}catch(Exception ignored){}}
            result.putString("result","FAIL: "+error.getClass().getSimpleName()+" "+String.valueOf(error.getMessage()));finish(1,result);
        }
    }
}

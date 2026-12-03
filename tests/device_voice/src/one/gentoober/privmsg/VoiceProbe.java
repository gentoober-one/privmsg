package one.gentoober.privmsg;

import android.app.Instrumentation;
import android.content.pm.PackageManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.SystemClock;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Separate test package: no production profile or audio file is touched. */
public final class VoiceProbe extends Instrumentation {
    private String mode;
    @Override public void onCreate(Bundle args) { super.onCreate(args); mode=args.getString("mode", "wav"); start(); }
    private static void check(boolean ok, String reason) throws Exception { if(!ok) throw new Exception(reason); }
    private static void testWav(byte[] pcm, boolean distorted) throws Exception {
        byte[] data=VoiceRecording.wav(pcm,distorted);
        ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        check(data.length==44+pcm.length && b.getInt(4)==36+pcm.length && b.getInt(40)==pcm.length,"wrong WAV size");
        check(b.getInt(0)==0x46464952 && b.getInt(8)==0x45564157 && b.getInt(12)==0x20746d66 && b.getInt(36)==0x61746164,"wrong WAV signature");
        int rate=distorted?12000:16000;
        check(b.getInt(16)==16 && b.getShort(20)==1 && b.getShort(22)==1 && b.getInt(24)==rate && b.getInt(28)==rate*2 && b.getShort(32)==2 && b.getShort(34)==16,"wrong WAV format");
        check(Arrays.equals(pcm,Arrays.copyOfRange(data,44,data.length)),"sample data changed");
    }
    private static void rejected(byte[] pcm) throws Exception {
        try { VoiceRecording.wav(pcm,false); throw new Exception("invalid PCM accepted"); }
        catch(IllegalArgumentException expected) { }
    }
    private static void zeroed(VoiceRecording recording) throws Exception {
        Field field=VoiceRecording.class.getDeclaredField("pcm"); field.setAccessible(true);
        for(byte value:(byte[])field.get(recording)) check(value==0,"cancelled PCM still in buffer");
    }
    private void playback(byte[] data) throws Exception {
        CountDownLatch complete=new CountDownLatch(1);
        AtomicReference<String> failure=new AtomicReference<>();
        AtomicReference<MediaPlayer> playerRef=new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                MediaPlayer player=new MediaPlayer(); playerRef.set(player);
                player.setDataSource(new MediaDataSource() {
                    @Override public int readAt(long position,byte[] target,int offset,int size) {
                        if(position>=data.length) return -1;
                        int count=Math.min(size,data.length-(int)position);
                        System.arraycopy(data,(int)position,target,offset,count); return count;
                    }
                    @Override public long getSize() { return data.length; }
                    @Override public void close() { }
                });
                player.setOnPreparedListener(MediaPlayer::start);
                player.setOnCompletionListener(p -> complete.countDown());
                player.setOnErrorListener((p,what,extra) -> { failure.set(what+":"+extra); complete.countDown(); return true; });
                player.prepareAsync();
            } catch(Exception error) { failure.set(error.toString()); complete.countDown(); }
        });
        boolean finished=complete.await(10,TimeUnit.SECONDS);
        runOnMainSync(() -> { if(playerRef.get()!=null) playerRef.get().release(); });
        check(finished,"playback timeout");
        check(failure.get()==null,"playback error " + failure.get());
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            byte[] pcm=new byte[]{0,0,127,1,-1,-1,0,64};
            testWav(pcm,false); testWav(pcm,true); rejected(null); rejected(new byte[0]); rejected(new byte[3]);
            if("denied".equals(mode)) {
                check(getTargetContext().checkSelfPermission("android.permission.RECORD_AUDIO")!=PackageManager.PERMISSION_GRANTED,"permission unexpectedly granted");
                boolean refused=false;
                try { VoiceRecording recording=new VoiceRecording(() -> {}); recording.cancel(); }
                // Some devices return an uninitialized AudioRecord instead of throwing SecurityException.
                catch(SecurityException | IllegalStateException expected) { refused=true; }
                check(refused,"microphone worked without permission");
            } else if("microphone".equals(mode)) {
                check(getTargetContext().checkSelfPermission("android.permission.RECORD_AUDIO")==PackageManager.PERMISSION_GRANTED,"permission missing");
                VoiceRecording recording=new VoiceRecording(() -> {});
                SystemClock.sleep(700);
                byte[] captured=recording.finish(false);
                check(captured.length>44 && captured.length<=VoiceRecording.MAX_PCM_BYTES+44,"recording empty or oversized");
                byte[] samples=Arrays.copyOfRange(captured,44,captured.length);
                testWav(samples,false); testWav(samples,true); zeroed(recording);
                playback(VoiceRecording.wav(samples,false));
                playback(VoiceRecording.wav(samples,true));
                Arrays.fill(captured,(byte)0); Arrays.fill(samples,(byte)0);
                VoiceRecording cancelled=new VoiceRecording(() -> {});
                SystemClock.sleep(300); cancelled.cancel(); cancelled.cancel(); zeroed(cancelled);
            }
            result.putString("result","PASS: voice " + mode + "; PCM kept in memory only");
            finish(0,result);
        } catch(Throwable failure) {
            result.putString("error",failure.toString()); finish(1,result);
        }
    }
}

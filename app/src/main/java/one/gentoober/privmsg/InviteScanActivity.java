package one.gentoober.privmsg;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Internal camera scanner. Camera frames and decoded invitations stay in memory. */
public final class InviteScanActivity extends Activity {
    public static final String EXTRA_INVITE="one.gentoober.privmsg.SCANNED_INVITE";
    private static final int CAMERA_PERMISSION=74;
    private static final int MAX_AREA=1280*720;
    private final Object cameraLock=new Object();
    private final AtomicBoolean completed=new AtomicBoolean();
    private volatile boolean active;
    private volatile int generation;
    private volatile long lastInvalidNotice,lastDecode;
    private boolean permissionRequested, opening;
    private TextureView preview;
    private TextView status;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader images;
    private volatile Size imageSize,previewSize;
    private volatile int sensorOrientation=90;
    private volatile boolean frontFacing;
    private volatile int autofocusMode=CaptureRequest.CONTROL_AF_MODE_OFF;

    private String text(String portuguese,String english) { return AppLanguage.english(this) ? english : portuguese; }
    private int dp(int size) { return (int)(size*getResources().getDisplayMetrics().density+.5f); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        ScreenCaptureSettings.apply(this,getWindow());
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        preview=new TextureView(this);
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface,int width,int height) { startIfReady(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface,int width,int height) { configureTransform(width,height); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { closeCamera();return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { }
        });
        root.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        root.addView(new Finder(this),new FrameLayout.LayoutParams(-1,-1));
        LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.VERTICAL);header.setBackgroundColor(0xb9000000);
        header.setPadding(dp(18),dp(14),dp(18),dp(14));
        TextView title=new TextView(this);title.setTextColor(Color.WHITE);title.setTextSize(20);title.setText(text("Ler convite por QR","Scan invitation QR"));
        status=new TextView(this);status.setTextColor(0xffddd4ec);status.setTextSize(14);
        status.setText(text("Aponte a câmera para o QR do convite.","Point the camera at the invitation QR."));
        header.addView(title);header.addView(status);
        FrameLayout.LayoutParams top=new FrameLayout.LayoutParams(-1,-2,Gravity.TOP);root.addView(header,top);
        Button cancel=new Button(this);cancel.setAllCaps(false);cancel.setText(text("Cancelar","Cancel"));
        cancel.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams bottom=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        bottom.bottomMargin=dp(20);root.addView(cancel,bottom);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int left,topInset,right,bottomInset;
            if(Build.VERSION.SDK_INT>=30) {
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                left=bars.left;topInset=bars.top;right=bars.right;bottomInset=bars.bottom;
            } else {
                left=insets.getSystemWindowInsetLeft();topInset=insets.getSystemWindowInsetTop();
                right=insets.getSystemWindowInsetRight();bottomInset=insets.getSystemWindowInsetBottom();
            }
            header.setPadding(dp(18)+left,dp(14)+topInset,dp(18)+right,dp(14));
            FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)cancel.getLayoutParams();p.bottomMargin=dp(20)+bottomInset;cancel.setLayoutParams(p);
            return insets;
        });
        setContentView(root);root.requestApplyInsets();
    }

    @Override protected void onResume() {
        super.onResume();ScreenCaptureSettings.apply(this,getWindow());active=true;
        startThread();
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) {
            if(!permissionRequested) { permissionRequested=true;requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA_PERMISSION); }
        } else startIfReady();
    }
    @Override protected void onPause() {
        active=false;closeCamera();stopThread();super.onPause();
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if(request!=CAMERA_PERMISSION)return;
        boolean granted=permissions.length>0 && results.length>0 && Manifest.permission.CAMERA.equals(permissions[0])
                && results[0]==PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED;
        if(granted)startIfReady();
        else showStatus(text("Câmera não permitida. Volte e cole o convite manualmente.","Camera permission denied. Go back and paste the invitation manually."));
    }
    private void startThread() {
        synchronized(cameraLock) {
            if(cameraThread!=null)return;
            cameraThread=new HandlerThread("privmsg-qr-camera");cameraThread.start();cameraHandler=new Handler(cameraThread.getLooper());
        }
    }
    private void stopThread() {
        HandlerThread thread;
        synchronized(cameraLock) { thread=cameraThread;cameraThread=null;cameraHandler=null; }
        if(thread!=null) {
            // Discard queued frame callbacks; an already running decode checks generation.
            thread.quit();
            if(Thread.currentThread()!=thread)try { thread.join(1000); } catch(InterruptedException error) { Thread.currentThread().interrupt(); }
        }
    }
    private void showStatus(String value) { runOnUiThread(()->{if(!isFinishing())status.setText(value);}); }

    private static Size chooseSize(Size[] sizes,Size preferred) {
        if(sizes==null)return null;
        Size best=null;long bestArea=0;double bestRatio=Double.MAX_VALUE;
        for(Size a:sizes) {
            long area=(long)a.getWidth()*a.getHeight();
            if(area>MAX_AREA || area<320L*240)continue;
            double ratio=preferred==null?0:Math.abs((double)a.getWidth()/a.getHeight()-(double)preferred.getWidth()/preferred.getHeight());
            if(ratio<bestRatio || (ratio==bestRatio && area>bestArea)) {best=a;bestArea=area;bestRatio=ratio;}
        }
        return best;
    }
    private void startIfReady() {
        if(!active || !preview.isAvailable() || checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED || completed.get())return;
        final Handler worker;final int epoch;
        synchronized(cameraLock) {
            if(cameraHandler==null || opening || camera!=null)return;
            opening=true;worker=cameraHandler;epoch=++generation;
        }
        try {
            CameraManager manager=(CameraManager)getSystemService(CAMERA_SERVICE);
            if(manager==null)throw new CameraAccessException(CameraAccessException.CAMERA_ERROR);
            String selected=null;CameraCharacteristics chosen=null;
            for(String id:manager.getCameraIdList()) {
                CameraCharacteristics candidate=manager.getCameraCharacteristics(id);
                Integer facing=candidate.get(CameraCharacteristics.LENS_FACING);
                if(selected==null || (facing!=null && facing==CameraCharacteristics.LENS_FACING_BACK)) {selected=id;chosen=candidate;}
                if(facing!=null && facing==CameraCharacteristics.LENS_FACING_BACK)break;
            }
            if(selected==null || chosen==null)throw new CameraAccessException(CameraAccessException.CAMERA_ERROR);
            int[] modes=chosen.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            int focus=CaptureRequest.CONTROL_AF_MODE_OFF;
            if(modes!=null) for(int mode:modes) {
                if(mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {focus=mode;break;}
                if(mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)focus=mode;
            }
            StreamConfigurationMap config=chosen.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size size=config==null?null:chooseSize(config.getOutputSizes(ImageFormat.YUV_420_888),null);
            Size displaySize=config==null || size==null?null:chooseSize(config.getOutputSizes(SurfaceTexture.class),size);
            if(size==null || displaySize==null)throw new CameraAccessException(CameraAccessException.CAMERA_ERROR);
            Integer orientation=chosen.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Integer facing=chosen.get(CameraCharacteristics.LENS_FACING);
            synchronized(cameraLock) {
                if(!active || epoch!=generation || worker!=cameraHandler) {if(epoch==generation)opening=false;return;}
                autofocusMode=focus;
                imageSize=size;previewSize=displaySize;sensorOrientation=orientation==null?90:orientation;
                frontFacing=facing!=null && facing==CameraCharacteristics.LENS_FACING_FRONT;
                images=ImageReader.newInstance(size.getWidth(),size.getHeight(),ImageFormat.YUV_420_888,2);
                images.setOnImageAvailableListener(reader -> readImage(reader,epoch),worker);
            }
            configureTransform(preview.getWidth(),preview.getHeight());
            manager.openCamera(selected,new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice device) {
                    synchronized(cameraLock) {
                        if(epoch==generation)opening=false;
                        if(!active || epoch!=generation || worker!=cameraHandler) {device.close();return;}
                        camera=device;
                    }
                    startPreview(device,worker,epoch);
                }
                @Override public void onDisconnected(CameraDevice device) { cameraFailure(device,epoch); }
                @Override public void onError(CameraDevice device,int error) { cameraFailure(device,epoch); }
            },worker);
        } catch(Exception failure) {
            boolean current;
            synchronized(cameraLock) { current=epoch==generation; if(current)opening=false; }
            if(current) {closeCamera();showStatus(text("Não foi possível abrir a câmera. Volte e cole o convite manualmente.","Could not open the camera. Go back and paste the invitation manually."));}
        }
    }
    private void startPreview(CameraDevice device,Handler worker,int epoch) {
        Surface pending=null;
        try {
            SurfaceTexture texture=preview.getSurfaceTexture();ImageReader reader;
            synchronized(cameraLock) {reader=images;}
            Size displaySize=previewSize;
            if(texture==null || reader==null || displaySize==null)throw new IllegalStateException();
            texture.setDefaultBufferSize(displaySize.getWidth(),displaySize.getHeight());
            Surface surface=new Surface(texture);
            pending=surface;
            CaptureRequest.Builder request=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(surface);request.addTarget(reader.getSurface());
            request.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);
            request.set(CaptureRequest.CONTROL_AF_MODE,autofocusMode);
            device.createCaptureSession(Arrays.asList(surface,reader.getSurface()),new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession configured) {
                    synchronized(cameraLock) {
                        if(!active || epoch!=generation || camera!=device) {configured.close();surface.release();return;}
                        session=configured;
                    }
                    try { configured.setRepeatingRequest(request.build(),null,worker); }
                    catch(CameraAccessException | IllegalStateException error) { cameraFailure(device,epoch); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession failed) {failed.close();surface.release();cameraFailure(device,epoch);}
                @Override public void onClosed(CameraCaptureSession closed) {surface.release();}
            },worker);
            pending=null;
        } catch(Exception failure) { if(pending!=null)pending.release();cameraFailure(device,epoch); }
    }
    private void cameraFailure(CameraDevice device,int epoch) {
        if(device!=null)device.close();
        boolean current;
        synchronized(cameraLock) {current=epoch==generation;}
        if(current) {closeCamera();showStatus(text("Câmera indisponível. Volte e cole o convite manualmente.","Camera unavailable. Go back and paste the invitation manually."));}
    }
    private void closeCamera() {
        CameraCaptureSession oldSession;CameraDevice oldCamera;ImageReader oldImages;
        synchronized(cameraLock) {
            generation++;opening=false;oldSession=session;session=null;oldCamera=camera;camera=null;oldImages=images;images=null;imageSize=null;previewSize=null;
            // A YUV plane belongs to ImageReader; do not invalidate it during a copy.
            if(oldImages!=null)oldImages.close();
        }
        if(oldSession!=null)oldSession.close();
        if(oldCamera!=null)oldCamera.close();
    }
    private void readImage(ImageReader reader,int epoch) {
        byte[] luminance=null;
        try {
            int width,height;
            synchronized(cameraLock) {
                if(!active || epoch!=generation || reader!=images || completed.get())return;
                Image image=reader.acquireLatestImage();
                if(image==null)return;
                try {
                    long now=SystemClock.elapsedRealtime();
                    if(now-lastDecode<250)return;
                    lastDecode=now;
                    Image.Plane[] planes=image.getPlanes();if(planes.length==0)return;
                    ByteBuffer source=planes[0].getBuffer();width=image.getWidth();height=image.getHeight();
                    luminance=InviteQrScanner.copyLuma(source,planes[0].getRowStride(),planes[0].getPixelStride(),width,height);
                } finally {image.close();}
            }
            String value=InviteQrScanner.decode(luminance,width,height);
            if(value==null)return;
            if(!InviteInput.looksComplete(value)) {
                long now=SystemClock.elapsedRealtime();
                if(active && epoch==generation && now-lastInvalidNotice>=2000) {
                    lastInvalidNotice=now;
                    showStatus(text("QR inválido. Aponte para um convite PRIVMSG.","Invalid QR. Point the camera at a PRIVMSG invitation."));
                }
                return;
            }
            if(!completed.compareAndSet(false,true))return;
            runOnUiThread(()->{
                if(!active || epoch!=generation || isFinishing()) {completed.set(false);return;}
                setResult(RESULT_OK,new Intent().putExtra(EXTRA_INVITE,value));finish();
            });
        } catch(Exception ignored) { /* Never log a frame, QR or exception content. */ }
        finally { if(luminance!=null)Arrays.fill(luminance,(byte)0); }
    }
    private void configureTransform(int width,int height) {
        Size size=previewSize;if(preview==null || size==null || width<=0 || height<=0)return;
        int rotation=getWindowManager().getDefaultDisplay().getRotation();
        RectF view=new RectF(0,0,width,height),buffer=new RectF(0,0,size.getHeight(),size.getWidth());
        float cx=view.centerX(),cy=view.centerY();Matrix matrix=new Matrix();
        if(rotation==Surface.ROTATION_90 || rotation==Surface.ROTATION_270) {
            buffer.offset(cx-buffer.centerX(),cy-buffer.centerY());
            matrix.setRectToRect(view,buffer,Matrix.ScaleToFit.FILL);
            float scale=Math.max((float)height/size.getHeight(),(float)width/size.getWidth());
            matrix.postScale(scale,scale,cx,cy);matrix.postRotate(90*(rotation-2),cx,cy);
        } else if(rotation==Surface.ROTATION_180)matrix.postRotate(180,cx,cy);
        // The standard Camera2 preview transform assumes a 90-degree rear sensor.
        // Account for devices with another mounting angle and mirror front cameras.
        int adjustment=frontFacing?(270-sensorOrientation+360)%360:(sensorOrientation-90+360)%360;
        if(adjustment!=0)matrix.postRotate(adjustment,cx,cy);
        if(frontFacing)matrix.postScale(-1,1,cx,cy);
        preview.setTransform(matrix);
    }
    private static final class Finder extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Finder(Activity activity) {super(activity);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);float side=Math.min(getWidth()*.78f,getHeight()*.56f);
            float left=(getWidth()-side)/2,top=(getHeight()-side)/2;
            paint.setColor(0xddaf83df);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(4*getResources().getDisplayMetrics().density);
            canvas.drawRoundRect(left,top,left+side,top+side,20,20,paint);
        }
    }
}

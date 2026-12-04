package one.gentoober.privmsg;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

/** Isolated result holder used only by the physical-camera instrumentation. */
public final class QrProbeHost extends Activity {
    volatile boolean done;
    volatile int result;
    volatile String invite;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView note=new TextView(this);note.setText("Teste sintético de QR");setContentView(note);
        if(state==null)startActivityForResult(new Intent(this,InviteScanActivity.class),1);
    }
    @Override protected void onActivityResult(int request,int code,Intent data) {
        super.onActivityResult(request,code,data);
        if(request==1) {result=code;invite=data==null?null:data.getStringExtra(InviteScanActivity.EXTRA_INVITE);done=true;}
    }
}

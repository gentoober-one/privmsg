package one.gentoober.privmsg;

import android.content.Context;

// Test-only: count notifications without involving Android's notification framework.
final class MessageNotifications {
    static int count;
    static void received(Context context, String relation) { count++; }
    static void received(Context context) { count++; } // frozen historical backends
    static void reset() { count = 0; }
}

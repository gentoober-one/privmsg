package one.gentoober.privmsg;

/** Pure policy for a displayed-message receipt; no message data is examined. */
final class DisplayVisibility {
    private DisplayVisibility() { }

    static boolean foreground(boolean destroyed, boolean resumed, boolean conversation,
                              boolean focused, boolean interactive, boolean locked) {
        return !destroyed && resumed && conversation && focused && interactive && !locked;
    }

    static boolean content(boolean attached, boolean shown, boolean opaque, int width,
                           int height, int totalHeight, int maxRequiredHeight) {
        if (!attached || !shown || !opaque || width <= 0 || totalHeight <= 0 || maxRequiredHeight <= 0) return false;
        int required = Math.min(maxRequiredHeight, Math.max(1, (totalHeight + 1) / 2));
        return height >= required;
    }

    static boolean committed(long generation, long drawnGeneration, long committedGeneration) {
        return generation >= 0 && drawnGeneration == generation && committedGeneration == generation;
    }
}

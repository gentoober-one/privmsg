package one.gentoober.privmsg;

/** Host checks for the same policy used by MainActivity; no Android or user data. */
public final class DisplayVisibilityTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        check(DisplayVisibility.foreground(false, true, true, true, true, false), "open focused chat rejected");
        check(!DisplayVisibility.foreground(true, true, true, true, true, false), "destroyed app accepted");
        check(!DisplayVisibility.foreground(false, false, true, true, true, false), "background accepted");
        check(!DisplayVisibility.foreground(false, true, false, true, true, false), "notification without chat accepted");
        check(!DisplayVisibility.foreground(false, true, true, false, true, false), "unfocused or obscured chat accepted");
        check(!DisplayVisibility.foreground(false, true, true, true, false, false), "screen off accepted");
        check(!DisplayVisibility.foreground(false, true, true, true, true, true), "locked device accepted");

        check(DisplayVisibility.content(true, true, true, 100, 20, 40, 64), "visible message body rejected");
        check(!DisplayVisibility.content(false, true, true, 100, 20, 40, 64), "detached view accepted");
        check(!DisplayVisibility.content(true, false, true, 100, 20, 40, 64), "hidden view accepted");
        check(!DisplayVisibility.content(true, true, false, 100, 20, 40, 64), "transparent view accepted");
        check(!DisplayVisibility.content(true, true, true, 0, 20, 40, 64), "offscreen view accepted");
        check(!DisplayVisibility.content(true, true, true, 100, 19, 40, 64), "small passing sliver accepted");
        check(DisplayVisibility.content(true, true, true, 100, 64, 500, 64), "part of long message rejected");

        check(!DisplayVisibility.committed(5, -1, -1), "undrawn message accepted");
        check(!DisplayVisibility.committed(5, 5, -1), "uncommitted frame accepted");
        check(!DisplayVisibility.committed(6, 5, 5), "old frame accepted after scrolling or focus loss");
        check(!DisplayVisibility.committed(5, 4, 5), "old draw accepted");
        check(DisplayVisibility.committed(5, 5, 5), "drawn and committed frame rejected");
        System.out.println("PASS: foreground, notification/background, lock, viewport, draw and committed frame policy");
    }
}

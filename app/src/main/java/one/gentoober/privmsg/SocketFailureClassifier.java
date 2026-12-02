package one.gentoober.privmsg;

/** Matching is only valid for IOException directly from LocalSocket.connect:
 * Android's native implementation turns errno into strerror without a typed cause. */
final class SocketFailureClassifier {
    private SocketFailureClassifier() { }
    static boolean isAbsent(String actual, String connectionRefused, String noEntry) {
        return actual != null && connectionRefused != null && noEntry != null
                && !connectionRefused.isEmpty() && !noEntry.isEmpty()
                && (actual.equals(connectionRefused) || actual.equals(noEntry));
    }
}

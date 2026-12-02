package one.gentoober.privmsg;
public final class SocketFailureClassifierTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        String refused="Connection refused", absent="No such file or directory";
        check(SocketFailureClassifier.isAbsent(refused,refused,absent));
        check(SocketFailureClassifier.isAbsent(absent,refused,absent));
        check(!SocketFailureClassifier.isAbsent("Permission denied",refused,absent));
        check(!SocketFailureClassifier.isAbsent("Operation timed out",refused,absent));
        check(!SocketFailureClassifier.isAbsent("other: Connection refused",refused,absent));
        check(!SocketFailureClassifier.isAbsent("Connection refused: path",refused,absent));
        check(!SocketFailureClassifier.isAbsent(null,refused,absent));
        check(!SocketFailureClassifier.isAbsent("", "", absent));
        System.out.println("OK: somente erros exatos de socket ausente são aceitos");
    }
}

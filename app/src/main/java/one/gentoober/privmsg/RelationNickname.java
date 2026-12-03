package one.gentoober.privmsg;

final class RelationNickname {
    private static final int MAX_CODE_POINTS = 32;

    private RelationNickname() { }

    static String validate(String value) {
        if (value == null) throw new IllegalArgumentException("apelido inválido");
        int start = -1, end = 0;
        for (int i = 0; i < value.length();) {
            int codePoint = value.codePointAt(i);
            int next = i + Character.charCount(codePoint);
            int category = Character.getType(codePoint);
            // Check all characters, including those at either end.
            if (category == Character.CONTROL || category == Character.FORMAT || category == Character.SURROGATE
                    || category == Character.LINE_SEPARATOR || category == Character.PARAGRAPH_SEPARATOR)
                throw new IllegalArgumentException("apelido inválido");
            if (!Character.isSpaceChar(codePoint)) {
                if (start < 0) start = i;
                end = next;
            }
            i = next;
        }
        if (start < 0 || value.codePointCount(start, end) > MAX_CODE_POINTS) throw new IllegalArgumentException("apelido inválido");
        return value.substring(start, end);
    }
}

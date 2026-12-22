package com.yggdrasil.document.model.presence;

/**
 * Shared printable-character and length rules for human and MCP display aliases
 * (SPEC-UI-VIS-001 D7, EC-VIS-17).
 */
public final class AliasTextRules {
    public static final int MAX_ALIAS_LENGTH = 24;

    private AliasTextRules() {}

    /**
     * Returns {@code true} for ISO control, Unicode format/control/surrogate/private-use/unassigned
     * code points ({@code \p{C}}).
     */
    public static boolean isDisallowedCodePoint(int codePoint) {
        if (Character.isISOControl(codePoint)) {
            return true;
        }
        int type = Character.getType(codePoint);
        return type == Character.CONTROL
                || type == Character.FORMAT
                || type == Character.SURROGATE
                || type == Character.PRIVATE_USE
                || type == Character.UNASSIGNED;
    }

    public static boolean containsDisallowedCodePoint(String value) {
        return value.codePoints().anyMatch(AliasTextRules::isDisallowedCodePoint);
    }

    public static String stripDisallowedAndTruncate(String value, int maxCodePoints) {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = 0; i < value.length() && count < maxCodePoints; ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (!isDisallowedCodePoint(cp)) {
                sb.appendCodePoint(cp);
                count++;
            }
        }
        return sb.toString().trim();
    }
}

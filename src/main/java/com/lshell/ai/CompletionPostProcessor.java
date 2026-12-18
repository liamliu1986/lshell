package com.lshell.ai;

import java.util.Locale;
import java.util.Set;

/**
 * Turns a raw model completion into the exact suffix that should be appended
 * to the user's input. Pure and side-effect free so it can be unit tested.
 */
public final class CompletionPostProcessor {

    private static final int MAX_SUGGESTION_LENGTH = 240;
    private static final Set<String> EMPTY_MARKERS = Set.of(
            "无", "无补全", "没有补全", "无合适补全", "（无）", "(无)", "空", "空字符串",
            "none", "n/a", "null", "<empty>", "empty"
    );

    private CompletionPostProcessor() {
    }

    public static String process(String input, int cursor, String raw) {
        if (input == null || input.isBlank() || raw == null || raw.isBlank()) {
            return "";
        }
        int safeCursor = Math.max(0, Math.min(cursor, input.length()));
        // Only end-of-line completion is supported; inserting before existing
        // text could corrupt commands mid-token.
        if (safeCursor != input.length()) {
            return "";
        }
        String prefix = input.substring(0, safeCursor);

        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        // Drop leading blank lines without touching meaningful leading spaces.
        text = text.replaceFirst("^(?:[ \\t]*\\n)+", "");
        // Remove a surrounding markdown code fence if the model added one.
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            text = firstNewline >= 0 ? text.substring(firstNewline + 1) : text.substring(3);
            int closing = text.lastIndexOf("```");
            if (closing >= 0) {
                text = text.substring(0, closing);
            }
        }
        text = stripTrailingWhitespace(text);
        int newline = text.indexOf('\n');
        if (newline >= 0) {
            text = stripTrailingWhitespace(text.substring(0, newline));
        }
        if (text.isEmpty()) {
            return "";
        }

        // Strip one pair of wrapping backticks (a common LLM habit).
        text = stripWrappingBackticks(text);
        if (text.isEmpty()) {
            return "";
        }

        // If the model repeated the typed prefix, keep only the remainder.
        if (text.startsWith(prefix)) {
            text = text.substring(prefix.length());
        } else {
            String trimmedPrefix = stripTrailingWhitespace(prefix);
            if (!trimmedPrefix.isEmpty() && text.startsWith(trimmedPrefix)) {
                String remainder = text.substring(trimmedPrefix.length());
                if (Character.isWhitespace(prefix.charAt(prefix.length() - 1))) {
                    remainder = stripLeadingWhitespace(remainder);
                }
                text = remainder;
            }
        }

        // Never produce a doubled separator when the input already ends with whitespace.
        if (Character.isWhitespace(prefix.charAt(prefix.length() - 1))) {
            text = stripLeadingWhitespace(text);
        }
        text = stripTrailingWhitespace(text);
        if (text.isEmpty()) {
            return "";
        }
        String marker = text.strip().toLowerCase(Locale.ROOT);
        if (EMPTY_MARKERS.contains(marker)) {
            return "";
        }
        if (text.length() > MAX_SUGGESTION_LENGTH) {
            return "";
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t' || c < 0x20 || c == 0x7f) {
                return "";
            }
        }
        // A completion must add something beyond the current input.
        if (text.isEmpty() || (prefix + text).equals(prefix)) {
            return "";
        }
        return text;
    }

    private static String stripWrappingBackticks(String text) {
        if (text.length() >= 2 && text.charAt(0) == '`' && text.charAt(text.length() - 1) == '`'
                && !text.startsWith("``")) {
            return text.substring(1, text.length() - 1);
        }
        return text;
    }

    private static String stripTrailingWhitespace(String value) {
        int end = value.length();
        while (end > 0 && Character.isWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }

    private static String stripLeadingWhitespace(String value) {
        int start = 0;
        while (start < value.length() && Character.isWhitespace(value.charAt(start))) {
            start++;
        }
        return value.substring(start);
    }
}

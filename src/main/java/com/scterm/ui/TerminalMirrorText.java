package com.scterm.ui;

/**
 * Converts untrusted exec-channel output into the small set of terminal
 * operations used by the read-only Console mirror. Escape sequences are
 * stripped, so remote output cannot move the cursor or change terminal modes.
 */
final class TerminalMirrorText {

    interface Sink {
        void text(String value);

        void carriageReturn();

        void lineFeed();

        void tab();
    }

    private TerminalMirrorText() {
    }

    static void write(Sink sink, String input) {
        if (sink == null || input == null || input.isEmpty()) {
            return;
        }
        String safe = stripControlSequences(input);
        StringBuilder visible = new StringBuilder(safe.length());
        for (int i = 0; i < safe.length(); i++) {
            char c = safe.charAt(i);
            if (c == '\r') {
                flush(sink, visible);
                sink.carriageReturn();
            } else if (c == '\n') {
                flush(sink, visible);
                sink.lineFeed();
            } else if (c == '\t') {
                flush(sink, visible);
                sink.tab();
            } else if (c >= 0x20) {
                visible.append(c);
            }
        }
        flush(sink, visible);
    }

    static String stripControlSequences(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text
                .replaceAll("\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)", "")
                .replaceAll("\u001B(?:\\[[0-?]*[ -/]*[@-~]|[@-Z\\\\-_^])", "");
    }

    private static void flush(Sink sink, StringBuilder buffer) {
        if (buffer.length() > 0) {
            sink.text(buffer.toString());
            buffer.setLength(0);
        }
    }
}

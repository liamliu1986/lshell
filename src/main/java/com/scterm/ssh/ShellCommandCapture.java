package com.scterm.ssh;

import com.scterm.dto.SshDtos.ExecResult;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs one command inside an already-open interactive shell while keeping the
 * terminal display clean and capturing the command output/exit status for the
 * AI tool result.
 *
 * <p>The shell receives a single line shaped like:</p>
 * <pre>
 * echo _B_&lt;id&gt;_; &lt;command&gt;;printf '\n_E_&lt;id&gt;_:%s\n' $?
 * </pre>
 *
 * <p>The wrapper text is stripped from the character stream before it reaches
 * the terminal widget, so the user only sees their command and its live output.
 * The BEGIN/END sentinel output lines are hidden as well; the END line carries
 * the real exit status. The raw stream is parsed separately to hand clean
 * command output back to the AI, free of shell prompts, titles and escapes.</p>
 */
public final class ShellCommandCapture {

    private static final Pattern ANSI = Pattern.compile(
            "\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|[@-_])");

    private final String command;
    private final String id;
    private final String beginToken;
    private final String endToken;
    private final String hiddenPrefix;
    private final String hiddenSuffix;
    private final int maxOutputChars;
    private final int rawLimit;

    // Raw stream capture (bounded) for extracting the clean command output.
    private final StringBuilder raw = new StringBuilder();
    private boolean rawTruncated;

    // Characters ready to be handed to the terminal widget.
    private final StringBuilder display = new StringBuilder();

    // Substring suppressor state for hiddenPrefix / hiddenSuffix.
    private final StringBuilder suppressHold = new StringBuilder();

    // Display filter state for sentinel lines.
    private final StringBuilder pendingNewlines = new StringBuilder();
    private final StringBuilder candidate = new StringBuilder();
    private final StringBuilder markerPending = new StringBuilder();
    private final StringBuilder exitDigits = new StringBuilder();
    private boolean atLineStart = true;
    private boolean swallowing;
    private int swallowKind; // 0 = none, 1 = begin token, 2 = end token
    private int escState; // 0 = none, 1 = ESC, 2 = CSI, 3 = OSC, 4 = OSC+ESC, 5 = charset

    private boolean markerFound;
    private boolean completed;
    private boolean aborted;
    private int exitCode = -1;

    public ShellCommandCapture(String command, int maxOutputChars) {
        String normalized = command == null ? "" : command;
        this.command = normalized.replace("\r\n", "\n").replace('\r', '\n');
        this.id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        this.beginToken = "_B_" + id + "_";
        this.endToken = "_E_" + id + "_";
        this.hiddenPrefix = "echo " + beginToken + ";";
        this.hiddenSuffix = ";printf '\\n" + endToken + ":%s\\n' $?";
        this.maxOutputChars = Math.max(1024, maxOutputChars);
        this.rawLimit = Math.max(65_536, this.maxOutputChars * 4);
    }

    public String beginToken() {
        return beginToken;
    }

    public String endToken() {
        return endToken;
    }

    public String hiddenPrefix() {
        return hiddenPrefix;
    }

    public String hiddenSuffix() {
        return hiddenSuffix;
    }

    /** Returns the exact characters to write to the interactive shell. */
    public String wireInput() {
        String c = command;
        while (c.endsWith("\n")) {
            c = c.substring(0, c.length() - 1);
        }
        return hiddenPrefix + c.replace("\n", "\r") + hiddenSuffix + "\r";
    }

    public synchronized boolean isCompleted() {
        return completed;
    }

    public synchronized boolean isAborted() {
        return aborted;
    }

    public synchronized int exitCode() {
        return exitCode;
    }

    /** Wakes waiters on completion or abort. */
    public synchronized void abort() {
        aborted = true;
        notifyAll();
    }

    /** Blocks until the sentinel line is seen, the capture is aborted, or the timeout elapses. */
    public synchronized boolean awaitDone(long timeoutMillis) {
        long deadline = System.nanoTime() + Math.max(0, timeoutMillis) * 1_000_000L;
        while (!completed && !aborted) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                break;
            }
            long millis = remaining / 1_000_000L;
            int nanos = (int) (remaining % 1_000_000L);
            try {
                wait(millis, nanos);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return completed;
    }

    /** Feeds raw characters read from the SSH channel into the filter. */
    public synchronized void accept(char[] buf, int off, int len) {
        for (int i = 0; i < len; i++) {
            char c = buf[off + i];
            if (completed) {
                display.append(c);
                continue;
            }
            if (raw.length() < rawLimit) {
                raw.append(c);
            } else {
                rawTruncated = true;
            }
            feedSuppressor(c);
        }
        if (completed) {
            notifyAll();
        }
    }

    /** Copies up to {@code max} displayable characters into {@code buf}; returns the count. */
    public synchronized int drain(char[] buf, int off, int max) {
        int count = Math.min(max, display.length());
        if (count <= 0) {
            return 0;
        }
        display.getChars(0, count, buf, off);
        display.delete(0, count);
        return count;
    }

    /** Builds the tool result once execution has finished (or timed out). */
    public synchronized ExecResult toResult(boolean timedOut, long durationMs) {
        boolean[] truncated = {rawTruncated};
        String output = extractOutput(raw.toString(), truncated);
        return new ExecResult(timedOut ? -1 : exitCode, output, timedOut, truncated[0], durationMs);
    }

    // ---- Hidden wrapper substring suppression -----------------------------------------------

    private void feedSuppressor(char c) {
        if (suppressHold.length() == 0) {
            if (c == 'e' || c == ';') {
                suppressHold.append(c);
            } else {
                feedLineFilter(c);
            }
            return;
        }
        suppressHold.append(c);
        while (suppressHold.length() > 0) {
            if (contentEquals(suppressHold, hiddenPrefix) || contentEquals(suppressHold, hiddenSuffix)) {
                suppressHold.setLength(0);
                return;
            }
            if (startsWithBuilder(hiddenPrefix, suppressHold) || startsWithBuilder(hiddenSuffix, suppressHold)) {
                return;
            }
            char first = suppressHold.charAt(0);
            suppressHold.deleteCharAt(0);
            feedLineFilter(first);
        }
    }

    private static boolean contentEquals(StringBuilder sb, String pattern) {
        if (sb.length() != pattern.length()) {
            return false;
        }
        for (int i = 0; i < sb.length(); i++) {
            if (sb.charAt(i) != pattern.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsWithBuilder(String pattern, StringBuilder prefix) {
        if (prefix.length() > pattern.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (pattern.charAt(i) != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    // ---- Sentinel line filtering ------------------------------------------------------------

    private void feedLineFilter(char c) {
        if (swallowing) {
            if (c == '\n') {
                swallowing = false;
                atLineStart = true;
                if (swallowKind == 2) {
                    finishEndMarkerLine();
                } else if (swallowKind == 1) {
                    finishBeginMarkerLine();
                }
                swallowKind = 0;
            } else if (swallowKind == 2 && exitDigits.length() < 12
                    && (Character.isDigit(c) || (c == '-' && exitDigits.length() == 0))) {
                exitDigits.append(c);
            }
            return;
        }

        // ANSI escape sequences are zero-width or pure cursor styling for our
        // purposes: pass them straight through without disturbing line-start
        // detection (the remote shell emits OSC title sequences right before
        // command output, with no newline in between).
        if (escState != 0 || (c == '\u001b' && candidate.isEmpty())) {
            display.append(c);
            advanceEscape(c);
            return;
        }

        if (atLineStart) {
            if (candidate.isEmpty() && (c == '\r' || c == '\n')) {
                pendingNewlines.append(c);
                return;
            }
            String text = candidate.toString() + c;
            if (beginToken.startsWith(text) || endToken.startsWith(text)) {
                if (text.equals(beginToken)) {
                    candidate.setLength(0);
                    swallowing = true;
                    swallowKind = 1;
                    atLineStart = false;
                    exitDigits.setLength(0);
                    // The BEGIN echo prints "<token>\n" without a leading newline,
                    // so all pending newlines belong to the preceding output.
                    markerPending.setLength(0);
                    markerPending.append(pendingNewlines);
                    pendingNewlines.setLength(0);
                } else if (text.equals(endToken)) {
                    candidate.setLength(0);
                    swallowing = true;
                    swallowKind = 2;
                    atLineStart = false;
                    exitDigits.setLength(0);
                    markerPending.setLength(0);
                    markerPending.append(pendingNewlines);
                    pendingNewlines.setLength(0);
                    stripOneNewlineTail(markerPending);
                } else {
                    candidate.append(c);
                }
                return;
            }
            // Not a sentinel line: flush what was held back and continue normally.
            emitPendingNewlines();
            display.append(candidate);
            candidate.setLength(0);
            if (c == '\r' || c == '\n') {
                pendingNewlines.append(c);
                atLineStart = (c == '\n');
            } else {
                display.append(c);
                if (c == '\u001b') {
                    escState = 1;
                }
                atLineStart = false;
            }
            return;
        }

        if (c == '\r' || c == '\n') {
            pendingNewlines.append(c);
            if (c == '\n') {
                atLineStart = true;
            }
            return;
        }
        emitPendingNewlines();
        display.append(c);
    }

    private void advanceEscape(char c) {
        switch (escState) {
            case 0 -> {
                if (c == '\u001b') {
                    escState = 1;
                }
            }
            case 1 -> {
                if (c == '[') {
                    escState = 2;
                } else if (c == ']') {
                    escState = 3;
                } else if (c == '(' || c == ')' || c == '*' || c == '+' || c == '#') {
                    escState = 5;
                } else {
                    escState = 0;
                }
            }
            case 2 -> {
                if (c >= 0x40 && c <= 0x7E) {
                    escState = 0;
                }
            }
            case 3 -> {
                if (c == '\u0007') {
                    escState = 0;
                } else if (c == '\u001b') {
                    escState = 4;
                }
            }
            case 4 -> {
                if (c == '\\') {
                    escState = 0;
                } else if (c != '\u001b') {
                    escState = 3;
                }
            }
            case 5 -> escState = 0;
            default -> escState = 0;
        }
    }

    private void finishBeginMarkerLine() {
        // Keep every newline that belonged to the preceding output / echo; the
        // BEGIN marker line itself (including its trailing newline) is hidden.
        if (markerPending.length() > 0) {
            display.append(markerPending);
        }
        markerPending.setLength(0);
    }

    private void finishEndMarkerLine() {
        if (markerPending.length() > 0) {
            display.append(markerPending);
        } else {
            display.append("\r\n");
        }
        markerPending.setLength(0);
        int code = -1;
        if (exitDigits.length() > 0) {
            try {
                code = Integer.parseInt(exitDigits.toString());
            } catch (NumberFormatException ignored) {
                code = -1;
            }
        }
        exitCode = code;
        markerFound = true;
        completed = true;
    }

    private void emitPendingNewlines() {
        if (pendingNewlines.length() > 0) {
            display.append(pendingNewlines);
            pendingNewlines.setLength(0);
        }
    }

    private void stripOneNewlineTail(StringBuilder sb) {
        int len = sb.length();
        if (len >= 2 && sb.charAt(len - 2) == '\r' && sb.charAt(len - 1) == '\n') {
            sb.setLength(len - 2);
        } else if (len >= 1 && (sb.charAt(len - 1) == '\n' || sb.charAt(len - 1) == '\r')) {
            sb.setLength(len - 1);
        }
    }

    // ---- Clean output extraction ------------------------------------------------------------

    private String extractOutput(String rawText, boolean[] truncated) {
        // Locate the real BEGIN sentinel output line (not the echoed wrapper text,
        // whose "\n" is literal backslash-n).
        int start = 0;
        int beginIdx = indexOfSentinelLine(rawText, beginToken);
        if (beginIdx >= 0) {
            start = beginIdx + beginToken.length();
            while (start < rawText.length() && (rawText.charAt(start) == '\r' || rawText.charAt(start) == '\n')) {
                start++;
            }
        }

        int end = rawText.length();
        Pattern markerLine = Pattern.compile(Pattern.quote(endToken) + ":?(-?\\d+)");
        Matcher matcher = markerLine.matcher(rawText);
        int matchStart = -1;
        while (matcher.find()) {
            matchStart = matcher.start();
            try {
                exitCode = Integer.parseInt(matcher.group(1));
                markerFound = true;
            } catch (NumberFormatException ignored) {
                // keep previous exit code
            }
        }
        if (matchStart >= start) {
            end = matchStart;
            // Drop the newline the END printf printed before its sentinel.
            if (end - 2 >= start && rawText.charAt(end - 2) == '\r' && rawText.charAt(end - 1) == '\n') {
                end -= 2;
            } else if (end - 1 >= start && (rawText.charAt(end - 1) == '\n' || rawText.charAt(end - 1) == '\r')) {
                end -= 1;
            }
        }
        if (end < start) {
            end = start;
        }

        String text = ANSI.matcher(rawText.substring(start, end)).replaceAll("");
        text = text.replace("\r\n", "\n").replace('\r', '\n').stripTrailing();
        if (text.length() > maxOutputChars) {
            truncated[0] = true;
            text = text.substring(0, maxOutputChars) + "\n…[输出过长，已截断]";
        }
        return text;
    }

    /** Finds {@code token} when it appears as a complete output line. */
    private static int indexOfSentinelLine(String text, String token) {
        int from = 0;
        while (true) {
            int idx = text.indexOf(token, from);
            if (idx < 0) {
                return -1;
            }
            boolean atStart = idx == 0 || text.charAt(idx - 1) == '\n' || text.charAt(idx - 1) == '\r'
                    || text.charAt(idx - 1) == '\u0007' || text.charAt(idx - 1) == '\\';
            int after = idx + token.length();
            boolean atEnd = after >= text.length()
                    || text.charAt(after) == '\r' || text.charAt(after) == '\n' || text.charAt(after) == ':';
            if (atStart && atEnd) {
                return idx;
            }
            from = idx + 1;
        }
    }
}

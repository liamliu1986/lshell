package com.scterm.terminal;

import java.io.ByteArrayOutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * 流式解析终端输出中的 OSC 7 当前工作目录上报。
 *
 * <p>OSC 7 常见格式为 {@code ESC ] 7 ; file://host/path BEL}，也可用
 * {@code ESC \}（ST）结束。控制序列可能跨越多次 SSH 读取，因此解析器本身保存
 * 未结束序列，不能假设一次 {@code read} 恰好包含完整转义序列。</p>
 *
 * <p>该类只做被动解析，不会向远程 Shell 注入命令；网络设备或未配置 Shell 集成
 * 的普通服务器可能永远不会上报，此时调用方应保持“未知”，不能用 SFTP 家目录冒充。</p>
 */
public final class TerminalCwdParser {

    private static final int MAX_URI_LENGTH = 8192;

    private enum State {
        NORMAL,
        ESC,
        OSC,
        OSC_ESC
    }

    private State state = State.NORMAL;
    private final StringBuilder osc = new StringBuilder();
    private String currentDirectory;

    /** Feeds a character chunk and returns the latest valid directory, if changed. */
    public String accept(char[] buffer, int offset, int length) {
        if (buffer == null || length <= 0) {
            return null;
        }
        String before = currentDirectory;
        for (int i = 0; i < length; i++) {
            accept(buffer[offset + i]);
        }
        return currentDirectory != null && !currentDirectory.equals(before) ? currentDirectory : null;
    }

    /** Returns the latest known absolute remote directory, or {@code null} when unknown. */
    public String currentDirectory() {
        return currentDirectory;
    }

    /** Clears an incomplete sequence while retaining the last valid directory. */
    public void resetSequence() {
        state = State.NORMAL;
        osc.setLength(0);
    }

    private void accept(char c) {
        switch (state) {
            case NORMAL -> {
                if (c == '\u001B') {
                    state = State.ESC;
                    osc.setLength(0);
                }
            }
            case ESC -> {
                if (c == ']') {
                    state = State.OSC;
                } else {
                    // 不是 OSC；其他转义序列交给终端模拟器处理，这里只停止跟踪。
                    resetSequence();
                }
            }
            case OSC -> {
                if (c == '\u0007') {
                    finishOsc();
                } else if (c == '\u001B') {
                    state = State.OSC_ESC;
                } else {
                    appendOsc(c);
                }
            }
            case OSC_ESC -> {
                if (c == '\\') {
                    finishOsc();
                } else if (c == ']') {
                    // ESC 后又开始新的 OSC，按新序列处理。
                    state = State.OSC;
                    osc.setLength(0);
                } else {
                    resetSequence();
                }
            }
        }
    }

    private void appendOsc(char c) {
        if (osc.length() < MAX_URI_LENGTH) {
            osc.append(c);
        }
    }

    private void finishOsc() {
        String payload = osc.toString();
        resetSequence();
        String directory = parseOsc7(payload);
        if (directory != null) {
            currentDirectory = directory;
        }
    }

    static String parseOsc7(String payload) {
        if (payload == null || payload.length() < 2 || !payload.startsWith("7;")) {
            return null;
        }
        String uri = payload.substring(2).trim();
        if (uri.isEmpty()) {
            return null;
        }

        String path;
        if (uri.startsWith("file://")) {
            String rest = uri.substring("file://".length());
            int slash = rest.indexOf('/');
            if (slash < 0) {
                return null;
            }
            // 第一段是 host。空 host（file:///path）或 localhost 都使用其后的绝对路径。
            path = rest.substring(slash);
        } else if (uri.startsWith("file:")) {
            path = uri.substring("file:".length());
        } else if (uri.startsWith("/")) {
            path = uri;
        } else {
            return null;
        }

        path = decodePercentEncoding(path);
        if (!path.startsWith("/")) {
            return null;
        }
        path = normalizePath(path);
        return path.equals("/") ? "/" : trimTrailingSlash(path);
    }

    private static String decodePercentEncoding(String value) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%' && i + 2 < value.length()
                    && isHex(value.charAt(i + 1)) && isHex(value.charAt(i + 2))) {
                int high = Character.digit(value.charAt(i + 1), 16);
                int low = Character.digit(value.charAt(i + 2), 16);
                bytes.write((high << 4) | low);
                i += 2;
            } else {
                byte[] encoded = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
            }
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private static String normalizePath(String path) {
        String[] parts = path.split("/");
        java.util.List<String> stack = new java.util.ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (!stack.isEmpty()) {
                    stack.remove(stack.size() - 1);
                }
                continue;
            }
            stack.add(part);
        }
        return "/" + String.join("/", stack);
    }

    private static String trimTrailingSlash(String path) {
        return path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }
}

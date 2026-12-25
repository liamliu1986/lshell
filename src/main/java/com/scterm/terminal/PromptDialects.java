package com.scterm.terminal;

import java.util.Locale;

/**
 * Prompt parsing and completion hints for interactive shells and network-device CLIs.
 *
 * <p>The terminal transport is the same for Linux servers and switches; the remote
 * CLI syntax and prompt boundaries are different. This class recognizes prompt text
 * passively from the terminal buffer and never sends wrapper commands to a
 * VRP/Comware/Cisco-style interactive shell.</p>
 */
public final class PromptDialects {

    public static final String GENERIC_SHELL = "GENERIC_SHELL";
    public static final String VRP = "HUAWEI_VRP";
    public static final String COMWARE = "H3C_COMWARE";
    public static final String CISCO_LIKE = "CISCO_LIKE";

    private PromptDialects() {
    }

    /**
     * Extracts the command text following a network-device prompt. Returns {@code null}
     * when the line does not look like a supported device prompt, allowing callers to
     * continue with ordinary shell prompt parsing.
     */
    public static String extractNetworkCommand(String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.stripLeading();
        if (trimmed.isEmpty()) {
            return null;
        }

        if (trimmed.charAt(0) == '<') {
            int close = trimmed.indexOf('>');
            if (close > 1) {
                return afterPrompt(trimmed, close + 1);
            }
        }

        if (trimmed.charAt(0) == '[') {
            int close = trimmed.indexOf(']');
            if (close > 1) {
                String inside = trimmed.substring(1, close);
                String after = close + 1 < trimmed.length()
                        ? trimmed.substring(close + 1).stripLeading() : "";
                boolean ordinaryLinuxPrompt = after.startsWith("#") || after.startsWith("$");
                boolean deviceView = isDeviceViewName(inside);
                if (!ordinaryLinuxPrompt && (deviceView || !after.isEmpty())) {
                    return afterPrompt(trimmed, close + 1);
                }
            }
        }

        // Cisco-like user/privileged EXEC prompts: Switch> or Switch#.
        int hash = findHostPromptEnd(trimmed, '#');
        if (hash > 0 && looksLikeNetworkHost(trimmed.substring(0, hash))) {
            return afterPrompt(trimmed, hash + 1);
        }
        int angle = findHostPromptEnd(trimmed, '>');
        if (angle > 0 && looksLikeNetworkHost(trimmed.substring(0, angle))) {
            return afterPrompt(trimmed, angle + 1);
        }
        return null;
    }

    /** Infers the CLI dialect from the current input and optional recent terminal output. */
    public static String infer(String input, String terminalExcerpt) {
        String fromInput = inferFromText(input);
        if (!GENERIC_SHELL.equals(fromInput)) {
            return fromInput;
        }
        return inferFromText(terminalExcerpt);
    }

    public static String completionHint(String dialect) {
        String value = dialect == null ? GENERIC_SHELL : dialect.toUpperCase(Locale.ROOT);
        return switch (value) {
            case VRP -> """
                    当前终端画像：华为 VRP 网络设备 CLI。
                    - 只补全 VRP 交互式命令片段，例如 display、system-view、interface、vlan、port、ip route-static、save 等。
                    - 不要生成 Bash/PowerShell/Linux 命令或包装语法；不要建议 cat、grep、sudo、apt、export、cd、pwd、chmod。
                    - 不要向交互 Shell 注入 shell 包装、命令替换或额外换行；只输出当前光标后应追加的单行后缀。
                    - 不确定设备型号、视图或权限时给出保守候选，不要猜测危险的删除、重启或格式化操作。
                    """;
            case COMWARE -> """
                    当前终端画像：H3C Comware 网络设备 CLI。
                    - 只补全 Comware 交互式命令片段，例如 display、system-view、interface、vlan、port、ip route-static、save、quit 等。
                    - 不要生成 Bash/PowerShell/Linux 命令或包装语法；不要建议 cat、grep、sudo、apt、export、cd、pwd、chmod。
                    - 不要向交互 Shell 注入 shell 包装、命令替换或额外换行；只输出当前光标后应追加的单行后缀。
                    - 不确定设备型号、视图或权限时给出保守候选，不要猜测危险的删除、重启或格式化操作。
                    """;
            case CISCO_LIKE -> """
                    当前终端画像：Cisco 风格网络设备 CLI（可能为 Cisco IOS/NX-OS 或兼容系统）。
                    - 只补全网络设备 CLI 片段，例如 show、configure terminal、interface、vlan、switchport、no shutdown 等。
                    - 不要生成 Bash/PowerShell/Linux 命令或包装语法；不要向交互 Shell 注入 shell 包装或额外换行。
                    - 不确定设备型号、模式或权限时给出保守候选，不要猜测危险的删除、重启或擦除操作。
                    """;
            default -> """
                    当前终端画像：通用 Shell/终端。优先适用于 Bash/Zsh/PowerShell/cmd；若上下文显示为网络设备提示符或命令输出，应改用对应网络设备 CLI 语法，不要注入 Linux 包装命令。
                    """;
        };
    }

    private static String afterPrompt(String line, int endIndex) {
        if (endIndex >= line.length()) {
            return "";
        }
        return line.substring(endIndex).stripLeading();
    }

    private static int findHostPromptEnd(String line, char delimiter) {
        for (int i = 0; i < Math.min(line.length(), 121); i++) {
            char c = line.charAt(i);
            if (c == delimiter) {
                return i;
            }
            if (Character.isWhitespace(c) || "<[()>]$#%".indexOf(c) >= 0) {
                return -1;
            }
        }
        return -1;
    }

    private static boolean isDeviceViewName(String inside) {
        if (inside == null || inside.isBlank() || inside.length() > 160) {
            return false;
        }
        String lower = inside.toLowerCase(Locale.ROOT);
        return lower.contains("/")
                || lower.contains("gigabitethernet")
                || lower.contains("xgigabitethernet")
                || lower.contains("ethernet")
                || lower.contains("vlan")
                || lower.contains("ospf")
                || lower.contains("bgp")
                || lower.contains("route")
                || lower.startsWith("sw")
                || lower.startsWith("core")
                || lower.startsWith("acc")
                || lower.startsWith("agg")
                || lower.contains("-");
    }

    private static boolean looksLikeNetworkHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.startsWith("sw") || lower.startsWith("core") || lower.startsWith("acc")
                || lower.startsWith("agg") || lower.startsWith("fw") || lower.startsWith("r")
                || lower.contains("switch") || lower.contains("router");
    }

    private static String inferFromText(String text) {
        if (text == null || text.isBlank()) {
            return GENERIC_SHELL;
        }
        String[] lines = text.split("\\R", -1);
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i];
            if (line == null || line.isBlank()) {
                continue;
            }
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("<") && trimmed.indexOf('>') > 1) {
                return VRP;
            }
            if (trimmed.startsWith("[")) {
                int close = trimmed.indexOf(']');
                if (close > 1) {
                    String after = close + 1 < trimmed.length()
                            ? trimmed.substring(close + 1).stripLeading() : "";
                    if (!after.startsWith("#") && !after.startsWith("$")
                            && isDeviceViewName(trimmed.substring(1, close))) {
                        String lower = trimmed.toLowerCase(Locale.ROOT);
                        if (lower.contains("comware") || lower.contains("h3c")) {
                            return COMWARE;
                        }
                        return VRP;
                    }
                }
            }
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.startsWith("display ") || lower.startsWith("system-view")
                    || lower.contains(" gigabitethernet") || lower.contains(" xgigabitethernet")) {
                return VRP;
            }
            if (lower.startsWith("show ") || lower.startsWith("configure terminal")
                    || lower.contains("switchport") || lower.contains("cisco")) {
                return CISCO_LIKE;
            }
        }
        return GENERIC_SHELL;
    }
}

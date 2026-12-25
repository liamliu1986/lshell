package com.scterm.ui;

import com.scterm.terminal.PromptDialects;

/**
 * Extracts the command currently being typed from a terminal row that also
 * contains the shell prompt. Only used by the desktop terminal completion UI.
 */
public final class ShellInput {

    private ShellInput() {
    }

    /**
     * Returns the command text after the shell prompt, preserving trailing
     * spaces. Returns an empty string when the row is only a prompt or when no
     * recognizable prompt/command boundary is present.
     */
    public static String extractCommand(String line) {
        if (line == null || line.isEmpty()) {
            return "";
        }
        String networkCommand = PromptDialects.extractNetworkCommand(line);
        if (networkCommand != null) {
            return networkCommand;
        }
        // Two-line prompts (oh-my-posh / powerlevel10k / starship styles) often put
        // the input row behind box-drawing corners such as "╰─ " or "└── ".
        int leading = 0;
        while (leading < line.length() && isSpace(line.charAt(leading))) {
            leading++;
        }
        int boxEnd = leading;
        while (boxEnd < line.length() && isBoxDrawing(line.charAt(boxEnd))) {
            boxEnd++;
        }
        if (boxEnd > leading) {
            String rest = stripLeadingWhitespace(line.substring(boxEnd));
            if (!rest.isEmpty() && isPromptMarker(rest, 0, rest.charAt(0))) {
                return extractCommand(rest);
            }
            return rest;
        }
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (!isPromptMarker(line, i, c)) {
                continue;
            }
            String rest = line.substring(i + 1);
            if (c == '➜') {
                rest = stripOhMyZshSegments(rest);
            }
            return stripLeadingWhitespace(rest);
        }
        return "";
    }

    private static boolean isBoxDrawing(char c) {
        return (c >= '\u2500' && c <= '\u257F') || (c >= '\uE0B0' && c <= '\uE0BF');
    }

    private static String stripOhMyZshSegments(String rest) {
        String value = stripLeadingWhitespace(rest);
        int gitEnd = value.lastIndexOf(") ");
        String candidate = gitEnd >= 0 ? stripLeadingWhitespace(value.substring(gitEnd + 2)) : value;
        if (candidate.startsWith("✗ ") || candidate.startsWith("✔ ")) {
            candidate = stripLeadingWhitespace(candidate.substring(2));
        }
        return candidate;
    }

    private static boolean isPromptMarker(String line, int index, char c) {
        boolean atBoundary = index == line.length() - 1 || isSpace(line.charAt(index + 1));
        if (!atBoundary) {
            return false;
        }
        switch (c) {
            case '$', '#', '%', '❯', '➜', 'λ', '»', '›', '➤', '▸':
                return true;
            case '>':
                return isPowerShellOrCmdPrompt(line, index);
            default:
                return false;
        }
    }

    private static boolean isPowerShellOrCmdPrompt(String line, int index) {
        if (line.regionMatches(true, 0, "PS ", 0, 3)) {
            return true;
        }
        // Classic Windows cmd prompt: C:\Users\name>
        return line.length() >= 4
                && Character.isLetter(line.charAt(0))
                && line.charAt(1) == ':'
                && (line.charAt(2) == '\\' || line.charAt(2) == '/');
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t';
    }

    private static String stripLeadingWhitespace(String value) {
        int start = 0;
        while (start < value.length() && (value.charAt(start) == ' ' || value.charAt(start) == '\t')) {
            start++;
        }
        return value.substring(start);
    }
}

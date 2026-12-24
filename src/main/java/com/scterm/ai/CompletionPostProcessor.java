package com.scterm.ai;

import com.scterm.dto.AiDtos.CompletionSuggestion;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns raw model completion lines into an ordered, de-duplicated list of
 * suffixes with short explanations that can be appended to the user's input.
 * Pure and side-effect free so it can be unit tested.
 */
public final class CompletionPostProcessor {

    public static final int MAX_CANDIDATES = 10;
    private static final int MAX_SUGGESTION_LENGTH = 240;
    private static final int MAX_DESCRIPTION_LENGTH = 80;
    private static final Pattern LIST_PREFIX = Pattern.compile("^\\s*(?:\\d+\\s*[.、)）:：]|[-*•·])\\s+");
    private static final Pattern DESC_SEPARATOR = Pattern.compile(" {2,}|\\s+(?:→|=>|—|–|::|：)\\s*");
    private static final Set<String> EMPTY_MARKERS = Set.of(
            "无", "无补全", "没有补全", "无合适补全", "（无）", "(无)", "空", "空字符串",
            "none", "n/a", "null", "<empty>", "empty"
    );

    private CompletionPostProcessor() {
    }

    public static List<CompletionSuggestion> process(String input, int cursor, String raw) {
        if (input == null || input.isBlank() || raw == null || raw.isBlank()) {
            return List.of();
        }
        int safeCursor = Math.max(0, Math.min(cursor, input.length()));
        // Only end-of-line completion is supported; inserting before existing
        // text could corrupt commands mid-token.
        if (safeCursor != input.length()) {
            return List.of();
        }
        String prefix = input.substring(0, safeCursor);

        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        // Drop leading blank lines without touching meaningful leading spaces.
        text = text.replaceFirst("^(?:[ \\t]*\\n)+", "");
        // Remove a surrounding markdown code fence if the model added one.
        text = stripOuterCodeFence(text);

        LinkedHashMap<String, CompletionSuggestion> candidates = new LinkedHashMap<>();
        for (String rawLine : text.split("\n")) {
            if (candidates.size() >= MAX_CANDIDATES) {
                break;
            }
            String line = stripTrailingWhitespace(rawLine);
            if (line.isBlank()) {
                continue;
            }
            String stripped = line.stripLeading();
            if (stripped.startsWith("```")) {
                continue;
            }
            line = LIST_PREFIX.matcher(line).replaceFirst("");

            String[] parts = splitDescription(line);
            String suffixPart = stripSuffixWrappingBackticks(parts[0]);
            String description = normalizeDescription(parts[1]);
            String candidate = normalizeCandidate(prefix, suffixPart);
            if (candidate.isEmpty()) {
                continue;
            }
            CompletionSuggestion existing = candidates.get(candidate);
            if (existing == null) {
                candidates.put(candidate, new CompletionSuggestion(candidate, description));
            } else if (existing.description().isEmpty() && !description.isEmpty()) {
                // Keep the first occurrence position but fill in a missing explanation.
                candidates.put(candidate, new CompletionSuggestion(candidate, description));
            }
        }
        return List.copyOf(new ArrayList<>(candidates.values()));
    }

    private static String[] splitDescription(String line) {
        int bestStart = -1;
        int bestEnd = -1;
        int bestPriority = Integer.MAX_VALUE;
        // Real tab characters are preferred, but models frequently spell the
        // separator literally as "<TAB>", "[TAB]" or "\t" in their output.
        int[][] ranges = realTabRange(line);
        if (ranges != null) {
            return new String[]{line.substring(0, ranges[0][0]), line.substring(ranges[0][1])};
        }
        String[] literalTokens = {"<TAB>", "[TAB]", "\\t", "<tab>", "[tab]"};
        for (int priority = 0; priority < literalTokens.length; priority++) {
            String token = literalTokens[priority];
            int from = 1;
            while (true) {
                int idx = line.indexOf(token, from);
                if (idx < 0) {
                    break;
                }
                if (bestStart < 0 || idx < bestStart || (idx == bestStart && priority < bestPriority)) {
                    bestStart = idx;
                    bestEnd = idx + token.length();
                    bestPriority = priority;
                }
                from = idx + 1;
            }
        }
        if (bestStart >= 0) {
            String suffixPart = line.substring(0, bestStart);
            String description = line.substring(bestEnd);
            // Tolerate outputs such as "<TAB>说明" or "a<TAB> TAB 说明".
            description = description.replaceFirst("^\\s*(?i:tab)\\b[\\s:：-]*", "");
            return new String[]{suffixPart, description};
        }
        Matcher matcher = DESC_SEPARATOR.matcher(line);
        while (matcher.find()) {
            if (matcher.start() > 0) {
                return new String[]{line.substring(0, matcher.start()), line.substring(matcher.end())};
            }
        }
        return new String[]{line, ""};
    }

    private static int[][] realTabRange(String line) {
        int idx = line.indexOf('\t');
        // Skip tabs that only indent the line so it still has a usable suffix.
        while (idx >= 0 && line.substring(0, idx).isBlank()) {
            idx = line.indexOf('\t', idx + 1);
        }
        if (idx < 0) {
            return null;
        }
        return new int[][]{{idx, idx + 1}};
    }

    private static String stripSuffixWrappingBackticks(String suffixPart) {
        String trimmed = suffixPart.strip();
        if (trimmed.length() >= 2 && trimmed.charAt(0) == '`' && trimmed.charAt(trimmed.length() - 1) == '`'
                && !trimmed.startsWith("``")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return stripTrailingWhitespace(suffixPart);
    }

    private static String normalizeDescription(String raw) {
        if (raw == null) {
            return "";
        }
        String desc = stripWrappingBackticks(raw.strip());
        StringBuilder sb = new StringBuilder(desc.length());
        boolean pendingSpace = false;
        for (int i = 0; i < desc.length(); i++) {
            char ch = desc.charAt(i);
            if (ch < 0x20 || ch == 0x7f || Character.isWhitespace(ch)) {
                pendingSpace = sb.length() > 0;
            } else {
                if (pendingSpace) {
                    sb.append(' ');
                    pendingSpace = false;
                }
                sb.append(ch);
            }
        }
        String result = sb.toString().strip();
        String marker = result.toLowerCase(Locale.ROOT);
        if (EMPTY_MARKERS.contains(marker)) {
            return "";
        }
        if (result.length() > MAX_DESCRIPTION_LENGTH) {
            result = result.substring(0, MAX_DESCRIPTION_LENGTH - 1).strip() + "…";
        }
        return result;
    }

    private static String stripOuterCodeFence(String text) {
        String value = text.stripLeading();
        if (!value.startsWith("```")) {
            return text;
        }
        int firstNewline = value.indexOf('\n');
        value = firstNewline >= 0 ? value.substring(firstNewline + 1) : value.substring(3);
        int closing = value.lastIndexOf("```");
        if (closing >= 0) {
            value = value.substring(0, closing);
        }
        return value;
    }

    private static String normalizeCandidate(String prefix, String rawCandidate) {
        if (rawCandidate == null) {
            return "";
        }
        String text = stripTrailingWhitespace(rawCandidate);
        if (text.isEmpty()) {
            return "";
        }
        int newline = text.indexOf('\n');
        if (newline >= 0) {
            text = stripTrailingWhitespace(text.substring(0, newline));
        }
        if (text.isEmpty()) {
            return "";
        }

        // If the model repeated the typed prefix, keep only the remainder.
        String leading = stripLeadingWhitespace(text);
        String probe = text.substring(text.length() - leading.length());
        if (probe.startsWith(prefix)) {
            text = probe.substring(prefix.length());
        } else {
            String trimmedPrefix = stripTrailingWhitespace(prefix);
            if (!trimmedPrefix.isEmpty() && probe.startsWith(trimmedPrefix)) {
                String remainder = probe.substring(trimmedPrefix.length());
                if (Character.isWhitespace(prefix.charAt(prefix.length() - 1))) {
                    remainder = stripLeadingWhitespace(remainder);
                }
                text = remainder;
            }
        }

        // Never produce a doubled separator when the input already ends with whitespace.
        if (Character.isWhitespace(prefix.charAt(prefix.length() - 1))) {
            text = stripLeadingWhitespace(text);
        } else if (!text.isEmpty() && Character.isWhitespace(text.charAt(0))) {
            // Keep at most one separating space between the input and the suffix.
            text = " " + stripLeadingWhitespace(text);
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
        if ((prefix + text).equals(prefix)) {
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

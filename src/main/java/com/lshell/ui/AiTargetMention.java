package com.lshell.ui;

import com.lshell.ui.TerminalWorkspace.AiTarget;

import java.util.List;

/** Resolves explicit @连接名 mentions without guessing when a message is ambiguous. */
final class AiTargetMention {

    private AiTargetMention() {
    }

    static String format(AiTarget target, List<AiTarget> targets) {
        String base = "@" + target.name();
        boolean duplicateName = targets.stream()
                .anyMatch(t -> t != null && !t.sessionId().equals(target.sessionId())
                        && target.name().equals(t.name()));
        if (!duplicateName) {
            return base;
        }
        boolean duplicateDescription = targets.stream()
                .anyMatch(t -> t != null && !t.sessionId().equals(target.sessionId())
                        && target.name().equals(t.name())
                        && target.description().equals(t.description()));
        String suffix = target.description();
        if (duplicateDescription && target.connectionId() != null) {
            String id = target.connectionId();
            suffix += " · " + id.substring(0, Math.min(8, id.length()));
        }
        return base + "（" + suffix + "）";
    }

    static boolean containsExplicit(String text, List<AiTarget> targets) {
        if (text == null || text.isBlank()) {
            return false;
        }
        int searchFrom = 0;
        while (searchFrom < text.length()) {
            int at = text.indexOf('@', searchFrom);
            if (at < 0) {
                return false;
            }
            if ((at == 0 || isBoundary(text.charAt(at - 1)))
                    && !isEscaped(text, at)
                    && longestMatch(text, at, targets) != null) {
                return true;
            }
            searchFrom = at + 1;
        }
        return false;
    }

    /** Returns a completed mention immediately before the caret, or null while filtering. */
    static AiTarget resolveQuietly(String text, List<AiTarget> targets) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return resolve(text, targets, null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static AiTarget resolve(String text, List<AiTarget> targets, AiTarget current) {
        if (text == null || text.isBlank()) {
            return current;
        }
        List<AiTarget> available = targets == null ? List.of() : targets;
        AiTarget mentioned = null;
        int searchFrom = 0;
        while (searchFrom < text.length()) {
            int at = text.indexOf('@', searchFrom);
            if (at < 0) {
                break;
            }
            searchFrom = at + 1;
            if ((at > 0 && !isBoundary(text.charAt(at - 1))) || isEscaped(text, at)) {
                continue;
            }
            AiTarget match = longestMatch(text, at, available);
            if (match == null) {
                throw unknownMention(text, at);
            }
            if (mentioned != null && !mentioned.sessionId().equals(match.sessionId())) {
                throw new IllegalArgumentException(
                        "一条消息只能指定一个目标连接；如需操作多台服务器，请分条发送。");
            }
            mentioned = match;
        }
        return mentioned != null ? mentioned : current;
    }

    private static IllegalArgumentException unknownMention(String text, int at) {
        int end = at + 1;
        while (end < text.length() && !isBoundary(text.charAt(end))) {
            end++;
        }
        return new IllegalArgumentException("未找到已连接的目标连接 " + text.substring(at, end)
                + "。请从 @ 列表选择；未打开的连接将在后续版本支持按需连接。");
    }

    private static AiTarget longestMatch(String text, int at, List<AiTarget> targets) {
        AiTarget best = null;
        int bestLength = -1;
        boolean ambiguous = false;
        for (AiTarget target : targets) {
            if (target == null || target.name() == null || target.name().isBlank()) {
                continue;
            }
            String mention = format(target, targets);
            if (!text.startsWith(mention, at)) {
                continue;
            }
            int after = at + mention.length();
            if (after < text.length() && !isBoundary(text.charAt(after))) {
                continue;
            }
            if (mention.length() > bestLength) {
                best = target;
                bestLength = mention.length();
                ambiguous = false;
            } else if (mention.length() == bestLength && best != null
                    && !best.sessionId().equals(target.sessionId())) {
                ambiguous = true;
            }
        }
        if (ambiguous) {
            throw new IllegalArgumentException("连接名存在歧义，请从 @ 列表选择带主机信息的完整目标。");
        }
        return best;
    }

    static boolean isEscaped(String text, int at) {
        int backslashes = 0;
        for (int i = at - 1; i >= 0 && text.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return backslashes % 2 == 1;
    }

    static boolean isBoundary(char c) {
        if (Character.isWhitespace(c)) {
            return true;
        }
        return "，。、；：！？,.;:!?（）()".indexOf(c) >= 0;
    }
}

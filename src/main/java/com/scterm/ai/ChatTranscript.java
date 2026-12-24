package com.scterm.ai;

import com.scterm.dto.AiDtos.ChatTurnDto;
import com.scterm.dto.AiDtos.ToolCallDto;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/** Renders the global, multi-host chat history without inventing target metadata. */
public final class ChatTranscript {

    private ChatTranscript() {
    }

    public static String toMarkdown(List<ChatTurnDto> history) {
        return toMarkdown(history, List.of());
    }

    public static String toMarkdown(List<ChatTurnDto> history, List<String> systemNotices) {
        List<ChatTurnDto> turns = history == null ? List.of() : history;
        // IDs from third-party providers are not necessarily unique across model rounds.
        // Keep result order as a second key so repeated IDs cannot swap command outputs.
        Map<String, ArrayDeque<ChatTurnDto>> results = new HashMap<>();
        for (ChatTurnDto turn : turns) {
            if (turn != null && "tool".equals(turn.role()) && turn.toolCallId() != null) {
                results.computeIfAbsent(resultKey(turn.sessionId(), turn.toolCallId()),
                        ignored -> new ArrayDeque<>()).add(turn);
            }
        }

        StringBuilder md = new StringBuilder("# Smartchat Term AI 对话记录\n\n");
        Set<ChatTurnDto> renderedResults = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ChatTurnDto turn : turns) {
            if (turn == null || "tool".equals(turn.role())) {
                continue;
            }
            String target = targetSuffix(turn.target());
            if ("user".equals(turn.role())) {
                md.append("## 用户").append(target).append("\n\n");
                appendContent(md, turn.content());
            } else if ("assistant".equals(turn.role())) {
                md.append("## AI 助手").append(target).append("\n\n");
                appendContent(md, turn.content());
                if (turn.toolCalls() != null) {
                    for (ToolCallDto call : turn.toolCalls()) {
                        if (call == null) {
                            continue;
                        }
                        appendCommand(md, turn, call, results, renderedResults);
                    }
                }
            }
        }

        // Include legacy or orphaned tool results even if their assistant message is absent.
        for (ChatTurnDto turn : turns) {
            if (turn == null || !"tool".equals(turn.role()) || turn.toolCallId() == null) {
                continue;
            }
            if (!renderedResults.add(turn)) {
                continue;
            }
            md.append("### 命令执行结果").append(targetSuffix(turn.target())).append("\n\n");
            md.append("**执行结果：")
                    .append(Boolean.TRUE.equals(turn.error()) ? "失败或已拒绝" : "成功")
                    .append("**\n\n");
            appendResult(md, turn);
        }

        if (systemNotices != null && !systemNotices.isEmpty()) {
            md.append("## 其他系统提示\n\n");
            for (String notice : systemNotices) {
                if (notice != null && !notice.isBlank()) {
                    md.append("- ").append(notice.strip().replace("\n", "\n  ")).append('\n');
                }
            }
            md.append('\n');
        }
        return md.toString();
    }

    private static void appendCommand(StringBuilder md, ChatTurnDto assistant, ToolCallDto call,
                                      Map<String, ArrayDeque<ChatTurnDto>> results,
                                      Set<ChatTurnDto> renderedResults) {
        String target = firstNonBlank(call.connectionName(), assistant.target());
        md.append("### 命令").append(targetSuffix(target)).append("\n\n");
        if (call.explanation() != null && !call.explanation().isBlank()) {
            appendContent(md, call.explanation());
        }
        appendFenced(md, call.command(), "bash");

        String sessionId = call.sessionId() != null ? call.sessionId() : assistant.sessionId();
        String key = resultKey(sessionId, call.id());
        Queue<ChatTurnDto> queue = results.get(key);
        ChatTurnDto result = queue == null ? null : queue.poll();
        if (result == null && sessionId == null) {
            // Very old histories have no session metadata; retain their previous matching behavior.
            Queue<ChatTurnDto> legacy = results.get(resultKey(null, call.id()));
            result = legacy == null ? null : legacy.poll();
        }
        if (result != null) {
            renderedResults.add(result);
            md.append("**执行结果：")
                    .append(Boolean.TRUE.equals(result.error()) ? "失败或已拒绝" : "成功")
                    .append("**\n\n");
            appendResult(md, result);
        } else {
            md.append("**执行结果：尚未返回**\n\n");
        }
    }

    private static void appendResult(StringBuilder md, ChatTurnDto result) {
        appendFenced(md, result.content(), "text");
    }

    private static void appendContent(StringBuilder md, String content) {
        if (content != null && !content.isBlank()) {
            md.append(content.strip()).append("\n\n");
        }
    }

    private static void appendFenced(StringBuilder md, String content, String language) {
        String value = content == null ? "" : content.replace("\r\n", "\n").replace('\r', '\n');
        int longest = 0;
        int current = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == '`') {
                current++;
                longest = Math.max(longest, current);
            } else {
                current = 0;
            }
        }
        String fence = "`".repeat(Math.max(3, longest + 1));
        md.append(fence).append(language).append('\n');
        md.append(value);
        if (!value.isEmpty() && !value.endsWith("\n")) {
            md.append('\n');
        }
        md.append(fence).append("\n\n");
    }

    private static String targetSuffix(String target) {
        if (target == null || target.isBlank()) {
            return "";
        }
        return " · " + target.replace('\r', ' ').replace('\n', ' ').strip();
    }

    private static String resultKey(String sessionId, String callId) {
        return (sessionId == null ? "" : sessionId) + '\0' + (callId == null ? "" : callId);
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }
}

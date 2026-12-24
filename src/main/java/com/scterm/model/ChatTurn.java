package com.scterm.model;

import java.util.List;

/**
 * Provider-agnostic chat history entry.
 *
 * @param role      user | assistant | tool
 * @param content   text content (for tool turns this is the tool result)
 * @param toolCalls tool calls requested by an assistant turn
 * @param toolCallId id of the tool call a tool turn is answering
 * @param toolName  name of the tool (always run_command today)
 * @param error     whether a tool result represents a failure/rejection
 */
public record ChatTurn(
        String role,
        String content,
        List<ToolCall> toolCalls,
        String toolCallId,
        String toolName,
        Boolean error
) {
    public ChatTurn(String role, String content) {
        this(role, content, List.of(), null, null, null);
    }

    public static ChatTurn assistant(String content, List<ToolCall> toolCalls) {
        return new ChatTurn("assistant", content == null ? "" : content,
                toolCalls == null ? List.of() : List.copyOf(toolCalls), null, null, null);
    }

    public static ChatTurn toolResult(String toolCallId, String toolName, String content, boolean error) {
        return new ChatTurn("tool", content, List.of(), toolCallId, toolName, error);
    }
}

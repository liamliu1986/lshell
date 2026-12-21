package com.lshell.dto;

import java.util.List;

public final class AiDtos {

    private AiDtos() {
    }

    public record ChatContext(
            String terminalExcerpt,
            List<String> recentCommands
    ) {
    }

    public record ChatRequest(
            String sessionId,
            List<ChatTurnDto> messages,
            ChatContext context
    ) {
    }

    public record ChatTurnDto(
            String role,
            String content,
            List<ToolCallDto> toolCalls,
            String toolCallId,
            String toolName,
            Boolean error
    ) {
        public static ChatTurnDto user(String content) {
            return new ChatTurnDto("user", content, null, null, null, null);
        }

        public static ChatTurnDto assistant(String content, List<ToolCallDto> toolCalls) {
            return new ChatTurnDto("assistant", content, toolCalls, null, null, null);
        }

        public static ChatTurnDto tool(String toolCallId, String toolName, String content, boolean error) {
            return new ChatTurnDto("tool", content, null, toolCallId, toolName, error);
        }
    }

    public record ToolCallDto(
            String id,
            String name,
            String command,
            String explanation
    ) {
    }

    public record Usage(int inputTokens, int outputTokens) {
    }

    public record ChatResponse(
            String content,
            List<ToolCallDto> toolCalls,
            String model,
            Usage usage
    ) {
    }

    public record CompleteRequest(
            String input,
            Integer cursor,
            String sessionId,
            CompleteContext context
    ) {
    }

    public record CompleteContext(
            String terminalExcerpt,
            List<String> recentCommands
    ) {
    }

    public record CompletionSuggestion(String suffix, String description) {
        public CompletionSuggestion {
            suffix = suffix == null ? "" : suffix;
            description = description == null ? "" : description.strip();
        }
    }

    public record CompleteResponse(List<CompletionSuggestion> suggestions, String model) {
        public CompleteResponse {
            suggestions = suggestions == null ? List.of() : List.copyOf(suggestions);
        }
    }
}

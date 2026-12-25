package com.scterm.dto;

import java.util.List;

public final class AiDtos {

    private AiDtos() {
    }

    public record ChatContext(
            String terminalExcerpt,
            List<String> recentCommands,
            String currentWorkingDirectory
    ) {
        public ChatContext(String terminalExcerpt, List<String> recentCommands) {
            this(terminalExcerpt, recentCommands, null);
        }
    }

    public record ChatRequest(
            String sessionId,
            String connectionId,
            String connectionName,
            List<ChatTurnDto> messages,
            ChatContext context
    ) {
        /** Compatibility constructor for older callers and Android bridge code. */
        public ChatRequest(String sessionId, List<ChatTurnDto> messages, ChatContext context) {
            this(sessionId, null, null, messages, context);
        }
    }

    public record ChatTurnDto(
            String role,
            String content,
            List<ToolCallDto> toolCalls,
            String toolCallId,
            String toolName,
            Boolean error,
            String target,
            String sessionId,
            String connectionId
    ) {
        /** Compatibility constructor for messages produced before target metadata existed. */
        public ChatTurnDto(String role, String content, List<ToolCallDto> toolCalls,
                           String toolCallId, String toolName, Boolean error) {
            this(role, content, toolCalls, toolCallId, toolName, error, null, null, null);
        }

        public static ChatTurnDto user(String content) {
            return user(content, null, null, null);
        }

        public static ChatTurnDto user(String content, String target, String sessionId, String connectionId) {
            return new ChatTurnDto("user", content, null, null, null, null,
                    target, sessionId, connectionId);
        }

        public static ChatTurnDto assistant(String content, List<ToolCallDto> toolCalls) {
            return assistant(content, toolCalls, null, null, null);
        }

        public static ChatTurnDto assistant(String content, List<ToolCallDto> toolCalls,
                                            String target, String sessionId, String connectionId) {
            return new ChatTurnDto("assistant", content, toolCalls, null, null, null,
                    target, sessionId, connectionId);
        }

        public static ChatTurnDto tool(String toolCallId, String toolName, String content, boolean error) {
            return tool(toolCallId, toolName, content, error, null, null, null);
        }

        public static ChatTurnDto tool(String toolCallId, String toolName, String content,
                                       boolean error, String target, String sessionId, String connectionId) {
            return new ChatTurnDto("tool", content, null, toolCallId, toolName, error,
                    target, sessionId, connectionId);
        }
    }

    public record ToolCallDto(
            String id,
            String name,
            String command,
            String explanation,
            String sessionId,
            String connectionId,
            String connectionName
    ) {
        /** Compatibility constructor for model responses and older bridge payloads. */
        public ToolCallDto(String id, String name, String command, String explanation) {
            this(id, name, command, explanation, null, null, null);
        }

        public ToolCallDto withTarget(String sessionId, String connectionId, String connectionName) {
            return new ToolCallDto(id, name, command, explanation, sessionId, connectionId, connectionName);
        }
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
            List<String> recentCommands,
            String currentWorkingDirectory,
            String cliDialect
    ) {
        public CompleteContext(String terminalExcerpt, List<String> recentCommands) {
            this(terminalExcerpt, recentCommands, null, null);
        }

        public CompleteContext(String terminalExcerpt, List<String> recentCommands,
                               String currentWorkingDirectory) {
            this(terminalExcerpt, recentCommands, currentWorkingDirectory, null);
        }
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

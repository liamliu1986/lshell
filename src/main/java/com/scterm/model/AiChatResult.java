package com.scterm.model;

import java.util.List;

public record AiChatResult(
        String content,
        List<ToolCall> toolCalls,
        String model,
        int inputTokens,
        int outputTokens
) {
}

package com.scterm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scterm.common.ApiException;
import com.scterm.model.AiChatResult;
import com.scterm.model.AiProtocol;
import com.scterm.model.ChatTurn;
import com.scterm.model.ToolCall;
import com.scterm.dto.ProviderDtos.ProviderRuntime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AnthropicClient extends AiHttpSupport implements AiProviderClient {

    private static final String API_VERSION = "2023-06-01";

    public AnthropicClient(ObjectMapper mapper) {
        super(mapper);
    }

    @Override
    public AiProtocol protocol() {
        return AiProtocol.ANTHROPIC;
    }

    @Override
    public AiChatResult chat(ProviderRuntime provider, String model, String systemPrompt, List<ChatTurn> turns,
                             boolean useTools, int maxTokens, double temperature) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", maxTokens);
        body.put("temperature", temperature);
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            body.put("system", systemPrompt);
        }
        body.set("messages", buildMessages(turns));

        if (useTools) {
            ArrayNode tools = body.putArray("tools");
            ObjectNode tool = tools.addObject();
            tool.put("name", TOOL_NAME);
            tool.put("description", TOOL_DESCRIPTION);
            tool.set("input_schema", toolParameters());
        }

        JsonNode root = sendJson("POST", messagesUrl(provider.baseUrl()), headers(provider), body, 90, provider);
        JsonNode content = root.path("content");
        if (!content.isArray()) {
            throw ApiException.badGateway("AI_PROVIDER_ERROR",
                    "模型服务「" + provider.name() + "」返回了空响应（没有 content）。");
        }
        StringBuilder text = new StringBuilder();
        List<ToolCall> toolCalls = new ArrayList<>();
        for (JsonNode block : content) {
            String type = block.path("type").asText("");
            if ("text".equals(type)) {
                text.append(block.path("text").asText(""));
            } else if ("tool_use".equals(type)) {
                String id = block.path("id").asText("toolu_" + toolCalls.size());
                String name = block.path("name").asText(TOOL_NAME);
                JsonNode input = block.path("input");
                String command = input.isObject() ? textValue(input.get("command")) : "";
                String explanation = input.isObject() ? textValue(input.get("explanation")) : "";
                toolCalls.add(new ToolCall(id, name, command, explanation));
            }
        }
        String responseModel = root.path("model").asText(model);
        JsonNode usage = root.path("usage");
        int inputTokens = usage.path("input_tokens").asInt(0);
        int outputTokens = usage.path("output_tokens").asInt(0);
        return new AiChatResult(text.toString(), toolCalls, responseModel, inputTokens, outputTokens);
    }

    @Override
    public List<String> listModels(ProviderRuntime provider) {
        JsonNode root = sendJson("GET", modelsUrl(provider.baseUrl()), headers(provider), null, 30, provider);
        JsonNode data = root.isArray() ? root : root.path("data");
        Set<String> ids = new LinkedHashSet<>();
        if (data.isArray()) {
            for (JsonNode item : data) {
                String id = item.isTextual() ? item.asText() : item.path("id").asText("");
                if (!id.isBlank()) {
                    ids.add(id.trim());
                }
            }
        }
        return ids.stream().limit(400).toList();
    }

    /**
     * Converts normalized turns into Anthropic message blocks. Consecutive
     * same-role turns (notably multiple tool results) are merged into one
     * message, as required by the Messages API.
     */
    private ArrayNode buildMessages(List<ChatTurn> turns) {
        ArrayNode messages = mapper.createArrayNode();
        String lastRole = null;
        ArrayNode lastBlocks = null;
        for (ChatTurn turn : turns) {
            String role;
            ArrayNode blocks = mapper.createArrayNode();
            switch (blankToEmpty(turn.role())) {
                case "assistant" -> {
                    role = "assistant";
                    if (turn.content() != null && !turn.content().isEmpty()) {
                        ObjectNode text = blocks.addObject();
                        text.put("type", "text");
                        text.put("text", turn.content());
                    }
                    if (turn.toolCalls() != null) {
                        for (ToolCall call : turn.toolCalls()) {
                            ObjectNode toolUse = blocks.addObject();
                            toolUse.put("type", "tool_use");
                            toolUse.put("id", call.id());
                            toolUse.put("name", call.name());
                            ObjectNode input = toolUse.putObject("input");
                            input.put("command", call.command() == null ? "" : call.command());
                            input.put("explanation", call.explanation() == null ? "" : call.explanation());
                        }
                    }
                }
                case "tool" -> {
                    role = "user";
                    ObjectNode result = blocks.addObject();
                    result.put("type", "tool_result");
                    result.put("tool_use_id", blankToEmpty(turn.toolCallId()));
                    String content = turn.content();
                    result.put("content", content == null || content.isEmpty() ? "(no output)" : content);
                    if (Boolean.TRUE.equals(turn.error())) {
                        result.put("is_error", true);
                    }
                }
                default -> {
                    role = "user";
                    ObjectNode text = blocks.addObject();
                    text.put("type", "text");
                    text.put("text", turn.content() == null ? "" : turn.content());
                }
            }
            if (blocks.isEmpty()) {
                continue;
            }
            // The Messages API requires the first message to come from the user.
            if (messages.isEmpty() && "assistant".equals(role)) {
                continue;
            }
            if (role.equals(lastRole) && lastBlocks != null) {
                lastBlocks.addAll(blocks);
            } else {
                ObjectNode message = messages.addObject();
                message.put("role", role);
                ArrayNode content = message.putArray("content");
                content.addAll(blocks);
                lastRole = role;
                lastBlocks = content;
            }
        }
        return messages;
    }

    private String textValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        return node.isTextual() ? node.asText() : node.toString();
    }

    private Map<String, String> headers(ProviderRuntime provider) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (provider.apiKey() != null && !provider.apiKey().isBlank()) {
            headers.put("x-api-key", provider.apiKey().trim());
        }
        headers.put("anthropic-version", API_VERSION);
        return headers;
    }

    static String messagesUrl(String baseUrl) {
        String base = stripTrailingSlashes(baseUrl);
        return base.endsWith("/messages") ? base : base + "/messages";
    }

    static String modelsUrl(String baseUrl) {
        String base = stripTrailingSlashes(baseUrl);
        if (base.endsWith("/messages")) {
            base = base.substring(0, base.length() - "/messages".length());
        }
        return base.endsWith("/models") ? base : base + "/models?limit=1000";
    }

    private static String stripTrailingSlashes(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}

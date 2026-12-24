package com.scterm.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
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
import java.util.UUID;

public class OpenAiCompatibleClient extends AiHttpSupport implements AiProviderClient {

    public OpenAiCompatibleClient(ObjectMapper mapper) {
        super(mapper);
    }

    @Override
    public AiProtocol protocol() {
        return AiProtocol.OPENAI;
    }

    @Override
    public AiChatResult chat(ProviderRuntime provider, String model, String systemPrompt, List<ChatTurn> turns,
                             boolean useTools, int maxTokens, double temperature) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        body.put("stream", false);

        ArrayNode messages = body.putArray("messages");
        ObjectNode system = messages.addObject();
        system.put("role", "system");
        system.put("content", systemPrompt);

        for (ChatTurn turn : turns) {
            ObjectNode message = messages.addObject();
            switch (blankToEmpty(turn.role())) {
                case "assistant" -> {
                    message.put("role", "assistant");
                    message.put("content", turn.content() == null ? "" : turn.content());
                    if (turn.toolCalls() != null && !turn.toolCalls().isEmpty()) {
                        ArrayNode toolCalls = message.putArray("tool_calls");
                        for (ToolCall call : turn.toolCalls()) {
                            ObjectNode tc = toolCalls.addObject();
                            tc.put("id", call.id());
                            tc.put("type", "function");
                            ObjectNode fn = tc.putObject("function");
                            fn.put("name", call.name());
                            Map<String, Object> args = new LinkedHashMap<>();
                            args.put("command", call.command() == null ? "" : call.command());
                            args.put("explanation", call.explanation() == null ? "" : call.explanation());
                            try {
                                fn.put("arguments", mapper.writeValueAsString(args));
                            } catch (JsonProcessingException ex) {
                                fn.put("arguments", "{}");
                            }
                        }
                    }
                }
                case "tool" -> {
                    message.put("role", "tool");
                    message.put("tool_call_id", blankToEmpty(turn.toolCallId()));
                    message.put("content", turn.content() == null ? "" : turn.content());
                }
                default -> {
                    message.put("role", "user");
                    message.put("content", turn.content() == null ? "" : turn.content());
                }
            }
        }

        if (useTools) {
            ArrayNode tools = body.putArray("tools");
            ObjectNode tool = tools.addObject();
            tool.put("type", "function");
            ObjectNode fn = tool.putObject("function");
            fn.put("name", TOOL_NAME);
            fn.put("description", TOOL_DESCRIPTION);
            fn.set("parameters", toolParameters());
            body.put("tool_choice", "auto");
        }

        JsonNode root = sendJson("POST", chatUrl(provider.baseUrl()), authHeaders(provider), body, 90, provider);
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw ApiException.badGateway("AI_PROVIDER_ERROR",
                    "模型服务「" + provider.name() + "」返回了空响应（没有 choices）。");
        }
        JsonNode message = choices.get(0).path("message");
        String content = extractContent(message.get("content"));
        List<ToolCall> toolCalls = new ArrayList<>();
        if (message.has("tool_calls") && message.get("tool_calls").isArray()) {
            for (JsonNode tc : message.get("tool_calls")) {
                JsonNode fn = tc.path("function");
                String id = tc.path("id").asText("");
                if (id.isBlank()) {
                    id = "call_" + UUID.randomUUID();
                }
                String name = fn.path("name").asText(TOOL_NAME);
                JsonNode args = fn.get("arguments");
                toolCalls.add(toToolCall(id, name, args));
            }
        }
        String responseModel = root.path("model").asText(model);
        JsonNode usage = root.path("usage");
        int inputTokens = usage.path("prompt_tokens").asInt(0);
        int outputTokens = usage.path("completion_tokens").asInt(0);
        return new AiChatResult(content, toolCalls, responseModel, inputTokens, outputTokens);
    }

    @Override
    public List<String> listModels(ProviderRuntime provider) {
        JsonNode root = sendJson("GET", modelsUrl(provider.baseUrl()), authHeaders(provider), null, 30, provider);
        Set<String> ids = new LinkedHashSet<>();
        collectModelIds(root.path("data"), ids);
        collectModelIds(root.path("models"), ids);
        return ids.stream().limit(400).toList();
    }

    private void collectModelIds(JsonNode node, Set<String> ids) {
        if (node == null || !node.isArray()) {
            return;
        }
        for (JsonNode item : node) {
            String id;
            if (item.isTextual()) {
                id = item.asText();
            } else {
                id = item.path("id").asText("");
                if (id.isBlank()) {
                    id = item.path("name").asText("");
                }
                if (id.isBlank()) {
                    id = item.path("model").asText("");
                }
            }
            if (!id.isBlank()) {
                ids.add(id.trim());
            }
        }
    }

    private ToolCall toToolCall(String id, String name, JsonNode argsNode) {
        JsonNode args = argsNode;
        if (argsNode != null && argsNode.isTextual()) {
            try {
                args = mapper.readTree(argsNode.asText());
            } catch (Exception ex) {
                return new ToolCall(id, name, "", "模型返回了无法解析的命令参数：" + truncate(argsNode.asText(), 300));
            }
        }
        if (args == null || !args.isObject()) {
            return new ToolCall(id, name, "", "模型返回了空的命令参数。");
        }
        return new ToolCall(id, name, textValue(args.get("command")), textValue(args.get("explanation")));
    }

    private String extractContent(JsonNode content) {
        if (content == null || content.isNull()) {
            return "";
        }
        if (content.isTextual()) {
            return content.asText();
        }
        if (content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : content) {
                if (part.isTextual()) {
                    sb.append(part.asText());
                } else if (part.has("text")) {
                    sb.append(part.get("text").asText());
                }
            }
            return sb.toString();
        }
        return content.asText("");
    }

    private String textValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        return node.isTextual() ? node.asText() : node.toString();
    }

    private Map<String, String> authHeaders(ProviderRuntime provider) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (provider.apiKey() != null && !provider.apiKey().isBlank()) {
            headers.put("Authorization", "Bearer " + provider.apiKey().trim());
        }
        return headers;
    }

    static String chatUrl(String baseUrl) {
        String base = stripTrailingSlashes(baseUrl);
        return base.endsWith("/chat/completions") ? base : base + "/chat/completions";
    }

    static String modelsUrl(String baseUrl) {
        String base = stripTrailingSlashes(baseUrl);
        if (base.endsWith("/chat/completions")) {
            base = base.substring(0, base.length() - "/chat/completions".length());
        }
        return base.endsWith("/models") ? base : base + "/models";
    }

    private static String stripTrailingSlashes(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}

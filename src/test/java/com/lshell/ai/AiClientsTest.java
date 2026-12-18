package com.lshell.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.common.ApiException;
import com.lshell.dto.ProviderDtos.ProviderRuntime;
import com.lshell.model.AiChatResult;
import com.lshell.model.AiProtocol;
import com.lshell.model.ChatTurn;
import com.lshell.model.ToolCall;
import com.lshell.store.AppStore;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiClientsTest {

    private final ObjectMapper mapper = AppStore.createMapper();

    private record Reply(int status, String body, Map<String, String> headers) {
    }

    private interface Handler {
        Reply handle(String method, String uri, String body, HttpExchange exchange) throws Exception;
    }

    private static HttpServer start(Handler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                Reply reply = handler.handle(exchange.getRequestMethod(), exchange.getRequestURI().toString(), body, exchange);
                byte[] bytes = reply.body() == null ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
                if (reply.status() >= 200 && reply.headers() != null) {
                    reply.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
                } else {
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                }
                exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
                if (bytes.length > 0) {
                    exchange.getResponseBody().write(bytes);
                }
            } catch (Exception ex) {
                exchange.sendResponseHeaders(500, -1);
            } finally {
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private static String baseUrl(HttpServer server, String prefix) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + prefix;
    }

    private static ProviderRuntime runtime(String baseUrl, AiProtocol protocol, String apiKey, String name) {
        return new ProviderRuntime("p1", name, protocol, baseUrl, apiKey, List.of("m"), "m");
    }

    private static void assertApiError(Runnable action, String expectedFragment) {
        ApiException ex = assertThrows(ApiException.class, action::run);
        assertEquals("AI_PROVIDER_ERROR", ex.getCode());
        assertTrue(ex.getMessage().contains(expectedFragment), "message was: " + ex.getMessage());
    }

    @Test
    void openAiChatParsesContentAndToolCallsAndSendsHistoryAndAuth() throws Exception {
        AtomicReference<String> seenAuth = new AtomicReference<>();
        AtomicReference<String> seenPath = new AtomicReference<>();
        AtomicReference<JsonNode> seenBody = new AtomicReference<>();
        HttpServer server = start((method, uri, body, exchange) -> {
            seenAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            seenPath.set(uri);
            seenBody.set(mapper.readTree(body));
            return new Reply(200, """
                    {"model":"m-returned","choices":[{"message":{"role":"assistant","content":null,
                    "tool_calls":[{"id":"call_1","type":"function","function":{"name":"run_command",
                    "arguments":"{\\"command\\":\\"uname -a\\",\\"explanation\\":\\"查看内核\\"}"}}]}}],
                    "usage":{"prompt_tokens":12,"completion_tokens":5}}
                    """, null);
        });
        try {
            ObjectMapper localMapper = mapper;
            OpenAiCompatibleClient client = new OpenAiCompatibleClient(localMapper);
            ProviderRuntime runtime = runtime(baseUrl(server, "/v1"), AiProtocol.OPENAI, "sk-key", "MockAI");
            List<ToolCall> calls = List.of(new ToolCall("call_0", "run_command", "pwd", "查看目录"));
            List<ChatTurn> turns = List.of(
                    new ChatTurn("user", "看看系统"),
                    ChatTurn.assistant("先看看目录", calls),
                    ChatTurn.toolResult("call_0", "run_command", "exit code: 0\n/home/user", false),
                    new ChatTurn("user", "再详细一点")
            );
            AiChatResult result = client.chat(runtime, "m", "system prompt", turns, true, 512, 0.2);

            assertEquals("m-returned", result.model());
            assertEquals("", result.content());
            assertEquals(1, result.toolCalls().size());
            ToolCall call = result.toolCalls().get(0);
            assertEquals("call_1", call.id());
            assertEquals("run_command", call.name());
            assertEquals("uname -a", call.command());
            assertEquals("查看内核", call.explanation());
            assertEquals(12, result.inputTokens());
            assertEquals(5, result.outputTokens());

            assertEquals("/v1/chat/completions", seenPath.get());
            assertEquals("Bearer sk-key", seenAuth.get());
            JsonNode request = seenBody.get();
            assertEquals("m", request.path("model").asText());
            assertEquals(512, request.path("max_tokens").asInt());
            assertEquals(false, request.path("stream").asBoolean());
            assertEquals("system prompt", request.path("messages").get(0).path("content").asText());
            assertEquals("assistant", request.path("messages").get(2).path("role").asText());
            assertEquals("call_0", request.path("messages").get(2).path("tool_calls").get(0).path("id").asText());
            assertEquals("tool", request.path("messages").get(3).path("role").asText());
            assertEquals("call_0", request.path("messages").get(3).path("tool_call_id").asText());
            assertEquals("run_command", request.path("tools").get(0).path("function").path("name").asText());
            assertEquals("object", request.path("tools").get(0).path("function").path("parameters").path("type").asText());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void openAiSupportsTextContentArrayAndPlainTextReply() throws Exception {
        HttpServer server = start((method, uri, body, exchange) -> new Reply(200, """
                {"choices":[{"message":{"content":[{"type":"text","text":"hello "},{"type":"text","text":"world"}]}}]}
                """, null));
        try {
            OpenAiCompatibleClient client = new OpenAiCompatibleClient(mapper);
            AiChatResult result = client.chat(runtime(baseUrl(server, "/v1"), AiProtocol.OPENAI, null, "Mock"),
                    "m", "sys", List.of(new ChatTurn("user", "hi")), false, 64, 0.1);
            assertEquals("hello world", result.content());
            assertTrue(result.toolCalls().isEmpty());
            assertEquals("m", result.model());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void openAiListModelsCollectsDataAndModelsArraysAndDeduplicates() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        HttpServer server = start((method, uri, body, exchange) -> {
            path.set(uri);
            return new Reply(200, """
                    {"data":[{"id":"a"},{"name":"b"},"c",{"model":"d"},{"id":"a"}],"models":[{"id":"e"},"b"]}
                    """, null);
        });
        try {
            OpenAiCompatibleClient client = new OpenAiCompatibleClient(mapper);
            List<String> models = client.listModels(runtime(baseUrl(server, "/v1"), AiProtocol.OPENAI, null, "Mock"));
            assertEquals(List.of("a", "b", "c", "d", "e"), models);
            assertEquals("/v1/models", path.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void openAiErrorResponsesAreTranslated() throws Exception {
        OpenAiCompatibleClient client = new OpenAiCompatibleClient(mapper);
        AtomicReference<Reply> reply = new AtomicReference<>();
        HttpServer server = start((method, uri, body, exchange) -> reply.get());
        try {
            ProviderRuntime rt = runtime(baseUrl(server, "/v1"), AiProtocol.OPENAI, "k", "MockAI");

            reply.set(new Reply(401, "{\"error\":{\"message\":\"bad key\"}}", null));
            assertApiError(() -> client.listModels(rt), "HTTP 401");
            assertApiError(() -> client.listModels(rt), "bad key");
            assertApiError(() -> client.listModels(rt), "API Key");

            reply.set(new Reply(429, "{\"error\":{\"message\":\"rate limited\"}}", null));
            assertApiError(() -> client.listModels(rt), "HTTP 429");
            assertApiError(() -> client.listModels(rt), "请求过于频繁");

            reply.set(new Reply(404, "{\"error\":{\"message\":\"no such model\"}}", null));
            assertApiError(() -> client.listModels(rt), "HTTP 404");
            assertApiError(() -> client.listModels(rt), "Base URL");

            reply.set(new Reply(200, "{\"error\":{\"message\":\"upstream exploded\"}}", null));
            assertApiError(() -> client.listModels(rt), "upstream exploded");

            reply.set(new Reply(200, "<html>not json</html>", null));
            assertApiError(() -> client.listModels(rt), "无法解析");

            reply.set(new Reply(200, "   ", null));
            assertApiError(() -> client.listModels(rt), "空响应");

            reply.set(new Reply(200, "{\"choices\":[]}", null));
            assertApiError(() -> client.chat(rt, "m", "s", List.of(new ChatTurn("user", "hi")), false, 10, 0.1),
                    "没有 choices");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void anthropicChatSendsHeadersMergesToolResultsAndParsesToolUse() throws Exception {
        AtomicReference<String> apiKey = new AtomicReference<>();
        AtomicReference<String> version = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<JsonNode> seenBody = new AtomicReference<>();
        HttpServer server = start((method, uri, body, exchange) -> {
            apiKey.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            version.set(exchange.getRequestHeaders().getFirst("anthropic-version"));
            path.set(uri);
            seenBody.set(mapper.readTree(body));
            return new Reply(200, """
                    {"model":"claude-x","content":[
                      {"type":"text","text":"需要执行命令"},
                      {"type":"tool_use","id":"toolu_1","name":"run_command","input":{"command":"df -h","explanation":"查看磁盘"}}
                    ],"usage":{"input_tokens":7,"output_tokens":3}}
                    """, null);
        });
        try {
            AnthropicClient client = new AnthropicClient(mapper);
            ProviderRuntime rt = runtime(baseUrl(server, "/v1"), AiProtocol.ANTHROPIC, "ak-key", "ClaudeMock");
            List<ChatTurn> turns = List.of(
                    new ChatTurn("user", "检查磁盘"),
                    ChatTurn.assistant("执行两个命令", List.of(
                            new ToolCall("toolu_a", "run_command", "pwd", "目录"),
                            new ToolCall("toolu_b", "run_command", "df -h", "磁盘"))),
                    ChatTurn.toolResult("toolu_a", "run_command", "/home/user", false),
                    ChatTurn.toolResult("toolu_b", "run_command", "failed", true),
                    new ChatTurn("user", "继续")
            );
            AiChatResult result = client.chat(rt, "claude-x", "system", turns, true, 256, 0.3);
            assertEquals("需要执行命令", result.content());
            assertEquals(1, result.toolCalls().size());
            assertEquals("toolu_1", result.toolCalls().get(0).id());
            assertEquals("df -h", result.toolCalls().get(0).command());
            assertEquals("查看磁盘", result.toolCalls().get(0).explanation());
            assertEquals("claude-x", result.model());
            assertEquals(7, result.inputTokens());
            assertEquals(3, result.outputTokens());

            assertEquals("/v1/messages", path.get());
            assertEquals("ak-key", apiKey.get());
            assertEquals("2023-06-01", version.get());
            JsonNode request = seenBody.get();
            assertEquals("system", request.path("system").asText());
            assertEquals("run_command", request.path("tools").get(0).path("name").asText());
            JsonNode messages = request.path("messages");
            // user, assistant, then consecutive user-role turns (two tool results + user text) merged -> 3 messages
            assertEquals(3, messages.size());
            assertEquals("user", messages.get(0).path("role").asText());
            assertEquals("assistant", messages.get(1).path("role").asText());
            assertEquals(3, messages.get(1).path("content").size());
            assertEquals("text", messages.get(1).path("content").get(0).path("type").asText());
            assertEquals("tool_use", messages.get(1).path("content").get(1).path("type").asText());
            assertEquals("tool_use", messages.get(1).path("content").get(2).path("type").asText());
            assertEquals("user", messages.get(2).path("role").asText());
            // The two tool results and the following user text share one user message.
            assertEquals(3, messages.get(2).path("content").size());
            JsonNode firstResult = messages.get(2).path("content").get(0);
            JsonNode secondResult = messages.get(2).path("content").get(1);
            assertEquals("tool_result", firstResult.path("type").asText());
            assertEquals("toolu_a", firstResult.path("tool_use_id").asText());
            assertEquals("/home/user", firstResult.path("content").asText());
            assertEquals(true, secondResult.path("is_error").asBoolean());
            assertEquals("继续", messages.get(2).path("content").get(2).path("text").asText());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void anthropicListModelsAndErrorHandling() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Reply> reply = new AtomicReference<>();
        HttpServer server = start((method, uri, body, exchange) -> {
            path.set(uri);
            return reply.get();
        });
        try {
            AnthropicClient client = new AnthropicClient(mapper);
            ProviderRuntime rt = runtime(baseUrl(server, "/v1"), AiProtocol.ANTHROPIC, "ak", "ClaudeMock");

            reply.set(new Reply(200, "{\"data\":[{\"id\":\"claude-a\"},\"claude-b\",{\"id\":\"claude-a\"}]}", null));
            assertEquals(List.of("claude-a", "claude-b"), client.listModels(rt));
            assertEquals("/v1/models?limit=1000", path.get());

            reply.set(new Reply(200, "[{\"id\":\"x\"}]", null));
            assertEquals(List.of("x"), client.listModels(rt));

            reply.set(new Reply(200, "{\"content\":\"not-an-array\"}", null));
            assertApiError(() -> client.chat(rt, "m", "s", List.of(new ChatTurn("user", "hi")), false, 10, 0.1),
                    "没有 content");

            reply.set(new Reply(500, "{\"error\":{\"message\":\"boom\"}}", null));
            assertApiError(() -> client.listModels(rt), "HTTP 500");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void urlHelpersNormalizeBaseUrls() {
        assertEquals("https://api.example.com/v1/chat/completions",
                OpenAiCompatibleClient.chatUrl("https://api.example.com/v1/"));
        assertEquals("https://api.example.com/v1/chat/completions",
                OpenAiCompatibleClient.chatUrl("https://api.example.com/v1/chat/completions"));
        assertEquals("https://api.example.com/v1/models",
                OpenAiCompatibleClient.modelsUrl("https://api.example.com/v1/chat/completions/"));
        assertEquals("https://api.anthropic.com/v1/messages",
                AnthropicClient.messagesUrl("https://api.anthropic.com/v1///"));
        assertEquals("https://api.anthropic.com/v1/models?limit=1000",
                AnthropicClient.modelsUrl("https://api.anthropic.com/v1/messages"));
        assertEquals("https://api.anthropic.com/v1/models?limit=1000",
                AnthropicClient.modelsUrl("https://api.anthropic.com/v1"));
    }

    @Test
    void registryResolvesClientsByProtocol() {
        AiClientRegistry registry = new AiClientRegistry(List.of(
                new OpenAiCompatibleClient(mapper), new AnthropicClient(mapper)));
        assertNotNull(registry.forProtocol(AiProtocol.OPENAI));
        assertNotNull(registry.forProtocol(AiProtocol.ANTHROPIC));
    }
}

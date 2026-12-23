package com.lshell.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.common.ApiException;
import com.lshell.config.AppProperties;
import com.lshell.dto.AiDtos.CompleteContext;
import com.lshell.dto.AiDtos.CompleteRequest;
import com.lshell.dto.AiDtos.CompleteResponse;
import com.lshell.dto.AiDtos.CompletionSuggestion;
import com.lshell.dto.ProviderDtos.ProviderRequest;
import com.lshell.dto.ProviderDtos.RouteDto;
import com.lshell.dto.ProviderDtos.RoutingRequest;
import com.lshell.dto.ProviderDtos.ProviderDto;
import com.lshell.model.AiProtocol;
import com.lshell.model.AuthType;
import com.lshell.security.SecretCipher;
import com.lshell.service.ConnectionService;
import com.lshell.service.ProviderService;
import com.lshell.ssh.SshClientService;
import com.lshell.ssh.TerminalSessionManager;
import com.lshell.store.AppStore;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiServiceTest {

    private record Wiring(AiService ai, ProviderService providers, ConnectionService connections) {
    }

    private static Wiring wiring(Path dir) {
        AppProperties props = new AppProperties();
        props.setDataDir(dir);
        ObjectMapper mapper = AppStore.createMapper();
        AppStore store = new AppStore(props, mapper);
        SecretCipher cipher = new SecretCipher(props);
        AiClientRegistry clients = new AiClientRegistry(List.of(
                new OpenAiCompatibleClient(mapper), new AnthropicClient(mapper)));
        ProviderService providers = new ProviderService(store, cipher, clients);
        ConnectionService connections = new ConnectionService(store, cipher);
        TerminalSessionManager sessions = new TerminalSessionManager(connections,
                new SshClientService(props), props);
        AiService ai = new AiService(store, providers, clients, sessions);
        return new Wiring(ai, providers, connections);
    }

    private static CompleteRequest completion(String input) {
        return new CompleteRequest(input, input.length(), null, new CompleteContext("", List.of()));
    }

    @Test
    void completionReturnsEmptyWhenUnconfiguredOrInputInvalid(@TempDir Path dir) {
        Wiring w = wiring(dir);
        CompleteResponse blank = w.ai().complete(completion("   "));
        assertEquals(List.of(), blank.suggestions());
        assertNull(blank.model());

        CompleteResponse unconfigured = w.ai().complete(completion("uname -"));
        assertEquals(List.of(), unconfigured.suggestions());
        assertNull(unconfigured.model());

        assertEquals(List.of(), w.ai().complete(null).suggestions());
        assertEquals(List.of(), w.ai().complete(new CompleteRequest("uname -", 2, null, null)).suggestions());
        assertEquals(List.of(), w.ai().complete(new CompleteRequest("echo a\necho b", 13, null, null)).suggestions());
    }

    @Test
    void completionUsesChatRouteFallbackAndPostProcessesReply(@TempDir Path dir) throws Exception {
        ObjectMapper serverMapper = AppStore.createMapper();
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> seenPath = new AtomicReference<>();
        AtomicReference<JsonNode> seenBody = new AtomicReference<>();
        AtomicReference<String> nextContent = new AtomicReference<>("a\t显示内核名、版本及硬件信息");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            seenPath.set(exchange.getRequestURI().toString());
            seenBody.set(serverMapper.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            String escaped = serverMapper.writeValueAsString(nextContent.get());
            String json = "{\"model\":\"m1\",\"choices\":[{\"message\":{\"content\":" + escaped + "}}]}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            Wiring w = wiring(dir);
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            ProviderDto provider = w.providers().create(new ProviderRequest(
                    "mock", AiProtocol.OPENAI, base, null, List.of("m1"), "m1"));
            // Only the chat route is set; completion must fall back to it.
            w.providers().updateRouting(new RoutingRequest(new RouteDto(provider.id(), "m1"), new RouteDto("", "")));

            CompleteResponse first = w.ai().complete(completion("uname -"));
            assertEquals(List.of(new CompletionSuggestion("a", "显示内核名、版本及硬件信息")), first.suggestions());
            assertEquals("m1", first.model());
            assertEquals(1, calls.get());
            assertEquals("/v1/chat/completions", seenPath.get());
            JsonNode request = seenBody.get();
            assertEquals("m1", request.path("model").asText());
            assertEquals(800, request.path("max_tokens").asInt());
            assertTrue(request.path("tools").isMissingNode(), "completion must not send tool definitions");
            assertEquals("user", request.path("messages").get(1).path("role").asText());

            nextContent.set("```bash\nuname -a\t显示内核名、版本及硬件信息\nuname --all\t显示全部信息\n```");
            CompleteResponse fenced = w.ai().complete(completion("uname -"));
            assertEquals(List.of(
                    new CompletionSuggestion("a", "显示内核名、版本及硬件信息"),
                    new CompletionSuggestion("-all", "显示全部信息")), fenced.suggestions());
            assertEquals(2, calls.get());

            nextContent.set("无");
            assertEquals(List.of(), w.ai().complete(completion("uname -")).suggestions());

            // Mid-line cursor / multi-line input short-circuits without any HTTP call.
            int before = calls.get();
            assertEquals(List.of(), w.ai().complete(new CompleteRequest("uname -", 3, null, null)).suggestions());
            assertEquals(List.of(), w.ai().complete(new CompleteRequest("a\nb", 3, null, null)).suggestions());
            assertEquals(before, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void historyIsScopedToTheRequestedSessionButLegacyMessagesRemainVisible() {
        var a = com.lshell.dto.AiDtos.ChatTurnDto.user("A 的问题", "A", "s-a", "c-a");
        var b = com.lshell.dto.AiDtos.ChatTurnDto.user("B 的问题", "B", "s-b", "c-b");
        assertEquals(List.of(a), AiService.historyForSession(List.of(a, b), "s-a"));
        assertEquals(List.of(b), AiService.historyForSession(List.of(a, b), "s-b"));

        var legacy = new com.lshell.dto.AiDtos.ChatTurnDto(
                "user", "旧消息", null, null, null, null);
        assertEquals(List.of(legacy), AiService.historyForSession(List.of(legacy), "s-a"));
        assertEquals(List.of(a), AiService.historyForSession(List.of(a, legacy), "s-a"));
    }

    @Test
    void missingOrBlankConnectionRulesDoNotBreakChat(@TempDir Path dir) {
        Wiring w = wiring(dir);
        assertNull(w.ai().connectionRules("missing-connection"));

        var created = w.connections().create(new com.lshell.dto.ConnectionDtos.ConnectionRequest(
                "B", "127.0.0.1", 22, "root", AuthType.PASSWORD, "pw", null, null,
                com.lshell.model.HostKeyPolicy.ACCEPT_NEW, null, null, "   "));
        assertNull(w.ai().connectionRules(created.id()));
    }

    @Test
    void chatRequestsAreValidatedBeforeCallingTheModel(@TempDir Path dir) {
        Wiring w = wiring(dir);
        assertEquals("AI_CHAT_INVALID", assertThrows(ApiException.class, () -> w.ai().chat(null)).getCode());
        assertEquals("AI_CHAT_INVALID", assertThrows(ApiException.class,
                () -> w.ai().chat(new com.lshell.dto.AiDtos.ChatRequest("  ", List.of(new com.lshell.dto.AiDtos.ChatTurnDto(
                        "user", "hi", null, null, null, null)), null))).getCode());
        assertEquals("AI_CHAT_INVALID", assertThrows(ApiException.class,
                () -> w.ai().chat(new com.lshell.dto.AiDtos.ChatRequest("s1", List.of(), null))).getCode());
        assertEquals("SSH_SESSION_NOT_FOUND", assertThrows(ApiException.class,
                () -> w.ai().chat(new com.lshell.dto.AiDtos.ChatRequest("missing-session", List.of(
                        new com.lshell.dto.AiDtos.ChatTurnDto("user", "hi", null, null, null, null)), null))).getCode());
    }

}

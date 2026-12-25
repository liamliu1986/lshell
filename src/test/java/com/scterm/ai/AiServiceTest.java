package com.scterm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;
import com.scterm.dto.AiDtos.CompleteContext;
import com.scterm.dto.AiDtos.CompleteRequest;
import com.scterm.dto.AiDtos.CompleteResponse;
import com.scterm.dto.AiDtos.CompletionSuggestion;
import com.scterm.dto.ProviderDtos.ProviderRequest;
import com.scterm.dto.ProviderDtos.RouteDto;
import com.scterm.dto.ProviderDtos.RoutingRequest;
import com.scterm.dto.ProviderDtos.ProviderDto;
import com.scterm.dto.ProviderDtos.ProviderRuntime;
import com.scterm.model.AiProtocol;
import com.scterm.model.AuthType;
import com.scterm.model.AiChatResult;
import com.scterm.model.ChatTurn;
import com.scterm.security.SecretCipher;
import com.scterm.service.ConnectionService;
import com.scterm.service.ProviderService;
import com.scterm.ssh.SshClientService;
import com.scterm.dto.SshDtos.SessionInfo;
import com.scterm.ssh.TerminalSessionManager;
import com.scterm.store.AppStore;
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
        var a = com.scterm.dto.AiDtos.ChatTurnDto.user("A 的问题", "A", "s-a", "c-a");
        var b = com.scterm.dto.AiDtos.ChatTurnDto.user("B 的问题", "B", "s-b", "c-b");
        assertEquals(List.of(a), AiService.historyForSession(List.of(a, b), "s-a"));
        assertEquals(List.of(b), AiService.historyForSession(List.of(a, b), "s-b"));

        var legacy = new com.scterm.dto.AiDtos.ChatTurnDto(
                "user", "旧消息", null, null, null, null);
        assertEquals(List.of(legacy), AiService.historyForSession(List.of(legacy), "s-a"));
        assertEquals(List.of(a), AiService.historyForSession(List.of(a, legacy), "s-a"));
    }

    @Test
    void targetMetadataIsNotPrefixedToEveryTurnSentToTheModel() {
        String target = "ceph-01 · root@172.17.173.51:22";
        var user = com.scterm.dto.AiDtos.ChatTurnDto.user(
                "帮我排查集群问题", target, "s-a", "c-a");
        var assistant = com.scterm.dto.AiDtos.ChatTurnDto.assistant(
                "我先检查集群状态", null, target, "s-a", "c-a");
        var tool = com.scterm.dto.AiDtos.ChatTurnDto.tool(
                "call-1", "run_command", "exit code: 0\nHEALTH_WARN", false,
                target, "s-a", "c-a");

        List<ChatTurn> turns = AiService.convertTurns(List.of(user, assistant, tool));

        assertEquals(List.of("帮我排查集群问题", "我先检查集群状态",
                "exit code: 0\nHEALTH_WARN"), turns.stream().map(ChatTurn::content).toList());
        assertEquals("call-1", turns.get(2).toolCallId());
    }

    @Test
    void leadingTargetMarkersAreRemovedOnlyFromAssistantEchoes() {
        String marker = "[目标连接：ceph-01 · root@172.17.173.51:22]";
        assertEquals("集群当前为 HEALTH_WARN", AiService.removeLeadingTargetMarkers(
                marker + "\n" + marker + "\r\n \n\t" + "集群当前为 HEALTH_WARN"));
        assertEquals("", AiService.removeLeadingTargetMarkers(marker + "\n" + marker + "\n"));

        assertEquals("只出现一次的正文", AiService.removeLeadingTargetMarkers(
                marker + "\n只出现一次的正文"));
        String inAnswer = "排查结论\n" + marker + "\n这是正文中的文本";
        assertEquals(inAnswer, AiService.removeLeadingTargetMarkers(inAnswer));
        assertNull(AiService.removeLeadingTargetMarkers(null));
    }

    @Test
    void chatSanitizesProviderEchoesAndRejectsAResponseContainingOnlyMarkers(@TempDir Path dir) {
        AppProperties props = new AppProperties();
        props.setDataDir(dir);
        ObjectMapper mapper = AppStore.createMapper();
        AppStore store = new AppStore(props, mapper);
        SecretCipher cipher = new SecretCipher(props);
        AtomicReference<List<ChatTurn>> sentTurns = new AtomicReference<>();
        AtomicReference<String> reply = new AtomicReference<>();
        AiProviderClient client = new AiProviderClient() {
            @Override
            public AiProtocol protocol() {
                return AiProtocol.OPENAI;
            }

            @Override
            public AiChatResult chat(ProviderRuntime provider, String model, String systemPrompt,
                                     List<ChatTurn> turns, boolean useTools, int maxTokens, double temperature) {
                sentTurns.set(List.copyOf(turns));
                return new AiChatResult(reply.get(), List.of(), "mock", 0, 0);
            }

            @Override
            public List<String> listModels(ProviderRuntime provider) {
                return List.of("m1");
            }
        };
        AiClientRegistry clients = new AiClientRegistry(List.of(client));
        ProviderService providers = new ProviderService(store, cipher, clients);
        TerminalSessionManager sessions = new TerminalSessionManager(null, null, props) {
            @Override
            public SessionInfo sessionInfo(String sessionId) {
                return new SessionInfo(sessionId, "c-a", "ceph-01", "172.17.173.51", 22, "root", "connected");
            }
        };
        AiService ai = new AiService(store, providers, clients, sessions);
        ProviderDto provider = providers.create(new ProviderRequest(
                "mock", AiProtocol.OPENAI, "http://127.0.0.1:1/v1", null, List.of("m1"), "m1"));
        providers.updateRouting(new RoutingRequest(
                new RouteDto(provider.id(), "m1"), new RouteDto("", "")));

        String target = "ceph-01 · root@172.17.173.51:22";
        var request = new com.scterm.dto.AiDtos.ChatRequest("s-a", "c-a", "ceph-01", List.of(
                com.scterm.dto.AiDtos.ChatTurnDto.user("排查 Ceph", target, "s-a", "c-a"),
                com.scterm.dto.AiDtos.ChatTurnDto.assistant("[目标连接：" + target + "]\n我先检查状态",
                        null, target, "s-a", "c-a"),
                com.scterm.dto.AiDtos.ChatTurnDto.tool("call-1", "run_command", "HEALTH_WARN",
                        false, target, "s-a", "c-a")), null);

        reply.set("[目标连接：" + target + "]\n[目标连接：" + target + "]\n集群为 HEALTH_WARN");
        assertEquals("集群为 HEALTH_WARN", ai.chat(request).content());
        assertEquals(List.of("排查 Ceph", "我先检查状态", "HEALTH_WARN"),
                sentTurns.get().stream().map(ChatTurn::content).toList());

        reply.set("[目标连接：" + target + "]\n[目标连接：" + target + "]\n");
        ApiException error = assertThrows(ApiException.class, () -> ai.chat(request));
        assertEquals("AI_EMPTY_RESPONSE", error.getCode());
        assertTrue(error.getMessage().contains("请重试"));
    }

    @Test
    void missingOrBlankConnectionRulesDoNotBreakChat(@TempDir Path dir) {
        Wiring w = wiring(dir);
        assertNull(w.ai().connectionRules("missing-connection"));

        var created = w.connections().create(new com.scterm.dto.ConnectionDtos.ConnectionRequest(
                "B", "127.0.0.1", 22, "root", AuthType.PASSWORD, "pw", null, null,
                com.scterm.model.HostKeyPolicy.ACCEPT_NEW, null, null, "   "));
        assertNull(w.ai().connectionRules(created.id()));
    }

    @Test
    void countsOnlyAssistantTurnsWithExecutableCommandsForTheSession() {
        var user = com.scterm.dto.AiDtos.ChatTurnDto.user(
                "检查磁盘", "target", "s-a", "c-a");
        var commandCall = new com.scterm.dto.AiDtos.ToolCallDto(
                "call-1", "run_command", "df -h", "查看磁盘", "s-a", "c-a", "target");
        var assistantWithCommand = com.scterm.dto.AiDtos.ChatTurnDto.assistant(
                "", List.of(commandCall), "target", "s-a", "c-a");
        var assistantWithoutCommand = com.scterm.dto.AiDtos.ChatTurnDto.assistant(
                "请稍候", List.of(), "target", "s-a", "c-a");
        var otherSession = com.scterm.dto.AiDtos.ChatTurnDto.assistant(
                "", List.of(commandCall), "target-b", "s-b", "c-b");

        assertEquals(0, AiService.countToolRounds(null));
        assertEquals(0, AiService.countToolRounds(List.of(user, assistantWithoutCommand)));
        assertEquals(1, AiService.countToolRounds(List.of(user, assistantWithCommand)));
        assertEquals(1, AiService.countToolRounds(
                List.of(assistantWithCommand, otherSession), "s-a"));
        assertEquals(2, AiService.countToolRounds(
                List.of(assistantWithCommand, otherSession, assistantWithCommand), "s-a"));
        assertEquals(1, AiService.countToolRounds(
                List.of(assistantWithCommand, otherSession), "s-b"));
    }

    @Test
    void chatStopsBeforeModelCallWhenToolRoundLimitReached(@TempDir Path dir) {
        AppProperties props = new AppProperties();
        props.setDataDir(dir);
        ObjectMapper mapper = AppStore.createMapper();
        AppStore store = new AppStore(props, mapper);
        SecretCipher cipher = new SecretCipher(props);
        AiClientRegistry clients = new AiClientRegistry(List.of(
                new OpenAiCompatibleClient(mapper), new AnthropicClient(mapper)));
        ProviderService providers = new ProviderService(store, cipher, clients);
        TerminalSessionManager sessions = new TerminalSessionManager(null, null, props) {
            @Override
            public SessionInfo sessionInfo(String sessionId) {
                return new SessionInfo(sessionId, "c-a", "ceph-01", "127.0.0.1", 22, "root", "connected");
            }
        };
        AiService ai = new AiService(store, providers, clients, sessions, 10);
        ProviderDto provider = providers.create(new ProviderRequest(
                "mock", AiProtocol.OPENAI, "http://127.0.0.1:1/v1", null, List.of("m1"), "m1"));
        providers.updateRouting(new RoutingRequest(
                new RouteDto(provider.id(), "m1"), new RouteDto("", "")));

        var messages = new java.util.ArrayList<com.scterm.dto.AiDtos.ChatTurnDto>();
        messages.add(com.scterm.dto.AiDtos.ChatTurnDto.user("开始检查", "target", "s-a", "c-a"));
        for (int i = 0; i < 10; i++) {
            var call = new com.scterm.dto.AiDtos.ToolCallDto(
                    "call-" + i, "run_command", "df -h", "", "s-a", "c-a", "target");
            messages.add(com.scterm.dto.AiDtos.ChatTurnDto.assistant("", List.of(call),
                    "target", "s-a", "c-a"));
            messages.add(com.scterm.dto.AiDtos.ChatTurnDto.tool("call-" + i, "run_command",
                    "exit code: 0\n/", false, "target", "s-a", "c-a"));
        }
        var request = new com.scterm.dto.AiDtos.ChatRequest(
                "s-a", "c-a", "ceph-01", messages, null);

        ApiException error = assertThrows(ApiException.class, () -> ai.chat(request));
        assertEquals("AI_TOOL_ROUND_LIMIT", error.getCode());
        assertTrue(error.getMessage().contains("10 轮"));
    }

    @Test
    void chatRequestsAreValidatedBeforeCallingTheModel(@TempDir Path dir) {
        Wiring w = wiring(dir);
        assertEquals("AI_CHAT_INVALID", assertThrows(ApiException.class, () -> w.ai().chat(null)).getCode());
        assertEquals("AI_CHAT_INVALID", assertThrows(ApiException.class,
                () -> w.ai().chat(new com.scterm.dto.AiDtos.ChatRequest("  ", List.of(new com.scterm.dto.AiDtos.ChatTurnDto(
                        "user", "hi", null, null, null, null)), null))).getCode());
        assertEquals("AI_CHAT_INVALID", assertThrows(ApiException.class,
                () -> w.ai().chat(new com.scterm.dto.AiDtos.ChatRequest("s1", List.of(), null))).getCode());
        assertEquals("SSH_SESSION_NOT_FOUND", assertThrows(ApiException.class,
                () -> w.ai().chat(new com.scterm.dto.AiDtos.ChatRequest("missing-session", List.of(
                        new com.scterm.dto.AiDtos.ChatTurnDto("user", "hi", null, null, null, null)), null))).getCode());
    }

}

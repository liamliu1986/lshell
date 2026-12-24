package com.scterm.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scterm.ai.AiClientRegistry;
import com.scterm.ai.AnthropicClient;
import com.scterm.ai.OpenAiCompatibleClient;
import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;
import com.scterm.dto.ProviderDtos.DiscoverResult;
import com.scterm.dto.ProviderDtos.ProviderDto;
import com.scterm.dto.ProviderDtos.ProviderRequest;
import com.scterm.dto.ProviderDtos.ProviderRuntime;
import com.scterm.dto.ProviderDtos.RouteDto;
import com.scterm.dto.ProviderDtos.RoutingDto;
import com.scterm.dto.ProviderDtos.RoutingRequest;
import com.scterm.dto.ProviderDtos.TestResult;
import com.scterm.model.AiProtocol;
import com.scterm.security.SecretCipher;
import com.scterm.store.AppStore;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProviderServiceTest {

    private static AppProperties props(Path dir) {
        AppProperties p = new AppProperties();
        p.setDataDir(dir);
        return p;
    }

    private static ProviderService service(Path dir) {
        AppProperties p = props(dir);
        ObjectMapper mapper = AppStore.createMapper();
        AiClientRegistry clients = new AiClientRegistry(List.of(
                new OpenAiCompatibleClient(mapper), new AnthropicClient(mapper)));
        return new ProviderService(new AppStore(p, mapper), new SecretCipher(p), clients);
    }

    private static ProviderRequest openAi(String name, String url, String key, List<String> models, String defaultModel) {
        return new ProviderRequest(name, AiProtocol.OPENAI, url, key, models, defaultModel);
    }

    @Test
    void normalizesInputEncryptsKeyAndAutoRoutesFirstProvider(@TempDir Path dir) throws Exception {
        ProviderService service = service(dir);
        ProviderDto dto = service.create(openAi("  My AI  ", "https://api.example.com/v1///", "sk-secret",
                List.of(" m1 ", "m2", "m1", "  "), null));
        assertEquals("My AI", dto.name());
        assertEquals("https://api.example.com/v1", dto.baseUrl());
        assertTrue(dto.hasApiKey());
        assertEquals(List.of("m1", "m2"), dto.models());
        assertEquals("m1", dto.defaultModel());

        String json = Files.readString(dir.resolve("scterm.json"));
        assertFalse(json.contains("sk-secret"));
        assertTrue(json.contains("enc:v1:"));

        ProviderRuntime runtime = service.runtimeFor(dto.id());
        assertEquals("sk-secret", runtime.apiKey());
        assertEquals(AiProtocol.OPENAI, runtime.protocol());

        RoutingDto routing = service.getRouting();
        assertEquals(dto.id(), routing.chat().providerId());
        assertEquals("m1", routing.chat().model());
        assertEquals(dto.id(), routing.completion().providerId());
        assertEquals("m1", routing.completion().model());
    }

    @Test
    void secondProviderDoesNotOverrideRoutingAndUpdateKeepsSecretSemantics(@TempDir Path dir) {
        ProviderService service = service(dir);
        ProviderDto first = service.create(openAi("first", "http://localhost:11434/v1", "key-1",
                List.of("a"), "a"));
        ProviderDto second = service.create(openAi("second", "http://localhost:11435/v1", "key-2",
                List.of("b"), "b"));
        RoutingDto routing = service.getRouting();
        assertEquals(first.id(), routing.chat().providerId());
        assertEquals("a", routing.chat().model());

        // null preserves the key
        service.update(first.id(), openAi("first", "http://localhost:11434/v1", null, List.of("a", "a2"), "a2"));
        assertEquals("key-1", service.runtimeFor(first.id()).apiKey());
        assertEquals("a2", service.list().stream().filter(p -> p.id().equals(first.id())).findFirst().orElseThrow().defaultModel());

        // non-empty replaces
        service.update(first.id(), openAi("first", "http://localhost:11434/v1", "key-new", List.of("a2"), "a2"));
        assertEquals("key-new", service.runtimeFor(first.id()).apiKey());

        // empty clears
        ProviderDto cleared = service.update(first.id(), openAi("first", "http://localhost:11434/v1", "", List.of("a2"), "a2"));
        assertFalse(cleared.hasApiKey());
        assertNull(service.runtimeFor(first.id()).apiKey());
    }

    @Test
    void validatesProviderFields(@TempDir Path dir) {
        ProviderService service = service(dir);
        assertEquals("PROVIDER_INVALID", assertThrows(ApiException.class, () -> service.create(null)).getCode());
        assertEquals("PROVIDER_NAME_REQUIRED", assertThrows(ApiException.class,
                () -> service.create(openAi(" ", "https://x.test/v1", null, List.of(), null))).getCode());
        assertEquals("PROVIDER_PROTOCOL_REQUIRED", assertThrows(ApiException.class,
                () -> service.create(new ProviderRequest("n", null, "https://x.test/v1", null, List.of(), null))).getCode());
        assertEquals("PROVIDER_URL_INVALID", assertThrows(ApiException.class,
                () -> service.create(openAi("n", "ftp://x.test", null, List.of(), null))).getCode());
        assertEquals("PROVIDER_URL_INVALID", assertThrows(ApiException.class,
                () -> service.create(openAi("n", "not a url", null, List.of(), null))).getCode());
        assertEquals("PROVIDER_NOT_FOUND", assertThrows(ApiException.class, () -> service.runtimeFor("missing")).getCode());
    }

    @Test
    void routingRequiresChatAndRemembersCustomModels(@TempDir Path dir) {
        ProviderService service = service(dir);
        ProviderDto provider = service.create(openAi("p", "https://x.test/v1", null, List.of("m1"), "m1"));
        assertEquals("AI_ROUTE_INVALID", assertThrows(ApiException.class, () -> service.updateRouting(null)).getCode());
        assertEquals("AI_ROUTE_INVALID", assertThrows(ApiException.class,
                () -> service.updateRouting(new RoutingRequest(new RouteDto("", ""), null))).getCode());

        RoutingDto updated = service.updateRouting(new RoutingRequest(
                new RouteDto(provider.id(), "custom-model"), new RouteDto("", "")));
        assertEquals("custom-model", updated.chat().model());
        assertEquals("", updated.completion().providerId());
        assertTrue(service.list().get(0).models().contains("custom-model"));

        // Completion route configured explicitly.
        RoutingDto explicit = service.updateRouting(new RoutingRequest(
                new RouteDto(provider.id(), "m1"), new RouteDto(provider.id(), "custom-model")));
        assertEquals("m1", explicit.chat().model());
        assertEquals("custom-model", explicit.completion().model());

        service.delete(provider.id());
        RoutingDto afterDelete = service.getRouting();
        assertEquals("", afterDelete.chat().providerId());
        assertEquals("", afterDelete.completion().providerId());
        assertTrue(service.list().isEmpty());
    }

    @Test
    void persistsGlobalPromptAndKeepsItForLegacyRoutingRequests(@TempDir Path dir) {
        ProviderService service = service(dir);
        ProviderDto provider = service.create(openAi("p", "https://x.test/v1", null, List.of("m1"), "m1"));
        RouteDto chat = new RouteDto(provider.id(), "m1");

        RoutingDto saved = service.updateRouting(new RoutingRequest(chat, null, "  始终先备份。  "));
        assertEquals("始终先备份。", saved.globalPrompt());
        assertEquals("始终先备份。", service.globalPrompt());

        RoutingDto legacy = service.updateRouting(new RoutingRequest(chat, null));
        assertEquals("始终先备份。", legacy.globalPrompt());

        RoutingDto cleared = service.updateRouting(new RoutingRequest(chat, null, "  "));
        assertEquals("", cleared.globalPrompt());
        assertEquals("", service.globalPrompt());

        ApiException tooLong = assertThrows(ApiException.class,
                () -> service.updateRouting(new RoutingRequest(chat, null, "规".repeat(8001))));
        assertEquals("AI_PROMPT_TOO_LONG", tooLong.getCode());
    }

    @Test
    void testAndDiscoverModelsUseProviderHttpEndpoint(@TempDir Path dir) throws Exception {
        AtomicReference<String> authHeader = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            path.set(exchange.getRequestURI().toString());
            if ("/v1/models".equals(exchange.getRequestURI().getPath())) {
                respond(exchange, 200, "{\"data\":[{\"id\":\"m1\"},{\"id\":\"m2\"},\"m1\"]}");
            } else {
                respond(exchange, 401, "{\"error\":{\"message\":\"bad key\"}}");
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            ProviderService service = service(dir);
            ProviderDto provider = service.create(openAi("local", base, "sk-test", List.of("m0"), "m0"));

            DiscoverResult discovered = service.discoverModels(provider.id());
            assertEquals(List.of("m0", "m1", "m2"), discovered.models());
            assertEquals("/v1/models", path.get());
            assertEquals("Bearer sk-test", authHeader.get());
            ProviderDto refreshed = service.list().get(0);
            assertEquals("m0", refreshed.defaultModel());
            assertEquals(List.of("m0", "m1", "m2"), refreshed.models());

            TestResult result = service.test(provider.id());
            assertTrue(result.ok());
            assertEquals(2, result.modelCount());
            assertTrue(result.latencyMs() >= 0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void providerHttpErrorsAreTranslatedToApiException(@TempDir Path dir) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> respond(exchange, 401, "{\"error\":{\"message\":\"invalid key\"}}"));
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            ProviderService service = service(dir);
            ProviderDto provider = service.create(openAi("bad", base, "wrong", List.of("m"), "m"));
            ApiException ex = assertThrows(ApiException.class, () -> service.test(provider.id()));
            assertEquals("AI_PROVIDER_ERROR", ex.getCode());
            assertTrue(ex.getMessage().contains("HTTP 401"));
            assertTrue(ex.getMessage().contains("invalid key"));
            assertTrue(ex.getMessage().contains("API Key"));
        } finally {
            server.stop(0);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}

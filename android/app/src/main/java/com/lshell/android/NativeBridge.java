package com.lshell.android;

import android.app.Activity;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lshell.ai.AiClientRegistry;
import com.lshell.ai.AiService;
import com.lshell.ai.AnthropicClient;
import com.lshell.ai.OpenAiCompatibleClient;
import com.lshell.common.ApiException;
import com.lshell.config.AppProperties;
import com.lshell.dto.AiDtos.ChatContext;
import com.lshell.dto.AiDtos.ChatRequest;
import com.lshell.dto.AiDtos.ChatTurnDto;
import com.lshell.dto.AiDtos.CompleteContext;
import com.lshell.dto.AiDtos.CompleteRequest;
import com.lshell.dto.AiDtos.ToolCallDto;
import com.lshell.dto.ConnectionDtos.ConnectionRequest;
import com.lshell.dto.ProviderDtos.ProviderRequest;
import com.lshell.dto.ProviderDtos.RouteDto;
import com.lshell.dto.ProviderDtos.RoutingRequest;
import com.lshell.model.AiProtocol;
import com.lshell.model.AuthType;
import com.lshell.model.HostKeyPolicy;
import com.lshell.security.SecretCipher;
import com.lshell.service.ConnectionService;
import com.lshell.service.ProviderService;
import com.lshell.ssh.SshClientService;
import com.lshell.ssh.SshTerminalSession;
import com.lshell.ssh.TerminalSessionManager;
import com.lshell.store.AppStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JavaScript bridge exposed to the WebView UI. Every operation reuses the same
 * core services as the desktop client (connections, encrypted secrets, provider
 * routing, AI chat/completion, interactive SSH shell with visible execution).
 */
public class NativeBridge {

    private final Activity activity;
    private final WebView webView;
    private final ObjectMapper mapper;
    private final ObjectMapper wireMapper;
    private final AppProperties properties;
    private final AppStore store;
    private final SecretCipher cipher;
    private final ConnectionService connections;
    private final ProviderService providers;
    private final AiService ai;
    private final TerminalSessionManager sessions;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private final TerminalSessionManager.SessionListener sessionListener = new TerminalSessionManager.SessionListener() {
        @Override
        public void onOutput(String sessionId, String text) {
            emitTermEvent("data", sessionId, text);
        }

        @Override
        public void onClosed(String sessionId) {
            emitTermEvent("closed", sessionId, "");
        }
    };

    public NativeBridge(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        this.properties = new AppProperties();
        File dataDir = new File(activity.getFilesDir(), "lshell-data");
        this.properties.setDataDir(dataDir.toPath());
        this.properties.setConnectTimeoutMs(12_000);
        this.properties.setExecDefaultTimeoutSeconds(60);
        this.mapper = AppStore.createMapper();
        // On Android, D8 desugars Java records so Jackson cannot discover their
        // record components / accessor naming. Serialize bridge responses via
        // fields instead, which matches the DTO JSON contract exactly.
        this.wireMapper = AppStore.createMapper();
        this.wireMapper.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE);
        this.wireMapper.setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY);
        this.store = new AppStore(properties, mapper);
        this.cipher = new SecretCipher(properties);
        AiClientRegistry clients = new AiClientRegistry(List.of(
                new OpenAiCompatibleClient(mapper), new AnthropicClient(mapper)));
        this.providers = new ProviderService(store, cipher, clients);
        this.connections = new ConnectionService(store, cipher);
        this.sessions = new TerminalSessionManager(connections, new SshClientService(properties), properties);
        this.ai = new AiService(store, providers, clients, sessions);
    }

    @JavascriptInterface
    public void invoke(String requestId, String method, String payloadJson) {
        executor.execute(() -> {
            try {
                JsonNode payload = payloadJson == null || payloadJson.isBlank()
                        ? mapper.createObjectNode() : mapper.readTree(payloadJson);
                Object data = dispatch(method, payload == null ? mapper.createObjectNode() : payload);
                String dataJson = wireMapper.writeValueAsString(data);
                sendResult(requestId, true, dataJson, null);
            } catch (ApiException ex) {
                sendResult(requestId, false, null, errorNode(ex.getCode(), ex.getMessage()));
            } catch (Throwable ex) {
                String msg = ex.getMessage();
                if (msg == null || msg.isBlank()) {
                    msg = ex.getClass().getSimpleName();
                }
                sendResult(requestId, false, null, errorNode("INTERNAL", "操作失败：" + msg));
            }
        });
    }

    @JavascriptInterface
    public void termInput(String sessionId, String data) {
        try {
            sessions.require(sessionId).writeRaw(data);
        } catch (Exception ignored) {
            // session closed / invalid
        }
    }

    @JavascriptInterface
    public void termResize(String sessionId, int cols, int rows) {
        try {
            sessions.require(sessionId).resize(cols, rows);
        } catch (Exception ignored) {
            // session closed / invalid
        }
    }

    private Object dispatch(String method, JsonNode payload) throws Exception {
        switch (method) {
            case "connections.list":
                return connections.list();
            case "connections.get":
                return connections.get(text(payload, "id"));
            case "connections.create":
                return connections.create(connectionRequest(payload));
            case "connections.update":
                return connections.update(text(payload, "id"), connectionRequest(payload));
            case "connections.delete":
                connections.delete(text(payload, "id"));
                return null;
            case "connections.importSshConfig":
                return connections.importSshConfig();
            case "sessions.open": {
                String connectionId = text(payload, "connectionId");
                int cols = payload.path("cols").asInt(100);
                int rows = payload.path("rows").asInt(32);
                SshTerminalSession session = sessions.openSession(connectionId, cols, rows, sessionListener);
                return session.info();
            }
            case "sessions.close":
                sessions.closeSession(text(payload, "sessionId"));
                return null;
            case "sessions.exec": {
                Integer timeout = payload.hasNonNull("timeoutSeconds") ? payload.get("timeoutSeconds").asInt() : null;
                return sessions.exec(text(payload, "sessionId"), text(payload, "command"), timeout);
            }
            case "sessions.list":
                return sessions.listSessions();
            case "providers.list":
                return providers.list();
            case "providers.create":
                return providers.create(providerRequest(payload));
            case "providers.update":
                return providers.update(text(payload, "id"), providerRequest(payload));
            case "providers.delete":
                providers.delete(text(payload, "id"));
                return null;
            case "providers.test":
                return providers.test(text(payload, "providerId"));
            case "providers.discoverModels":
                return providers.discoverModels(text(payload, "providerId"));
            case "providers.routing":
                return providers.getRouting();
            case "providers.updateRouting":
                return providers.updateRouting(routingRequest(payload));
            case "ai.chat":
                return ai.chat(chatRequest(payload));
            case "ai.complete":
                return ai.complete(completeRequest(payload));
            case "system.version": {
                try {
                    return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
                } catch (Exception ex) {
                    return "0.1.0";
                }
            }
            default:
                throw ApiException.badRequest("UNKNOWN_METHOD", "未知操作：" + method);
        }
    }

    // Manual parsing is used instead of Jackson record deserialization: it is
    // independent of Android record reflection quirks and keeps request DTOs
    // strictly aligned with the desktop contract.
    private ConnectionRequest connectionRequest(JsonNode p) {
        try {
            AuthType authType = enumValue(AuthType.class, text(p, "authType"));
            HostKeyPolicy policy = enumValue(HostKeyPolicy.class, text(p, "hostKeyPolicy"));
            Integer port = p.hasNonNull("port") ? Integer.valueOf(p.get("port").asInt()) : null;
            return new ConnectionRequest(text(p, "name"), text(p, "host"), port, text(p, "username"),
                    authType, text(p, "password"), text(p, "privateKeyPath"), text(p, "passphrase"),
                    policy, text(p, "group"), text(p, "description"));
        } catch (Exception ex) {
            throw ApiException.badRequest("CONNECTION_INVALID", "连接参数格式不正确。");
        }
    }

    private ProviderRequest providerRequest(JsonNode p) {
        try {
            AiProtocol protocol = enumValue(AiProtocol.class, text(p, "protocol"));
            List<String> models = new ArrayList<>();
            JsonNode modelsNode = p.get("models");
            if (modelsNode != null && modelsNode.isArray()) {
                for (JsonNode n : modelsNode) {
                    if (n != null && !n.isNull()) {
                        models.add(n.asText());
                    }
                }
            }
            return new ProviderRequest(text(p, "name"), protocol, text(p, "baseUrl"), text(p, "apiKey"),
                    models, text(p, "defaultModel"));
        } catch (Exception ex) {
            throw ApiException.badRequest("PROVIDER_INVALID", "供应商参数格式不正确。");
        }
    }

    private RoutingRequest routingRequest(JsonNode p) {
        return new RoutingRequest(routeDto(p.get("chat")), routeDto(p.get("completion")));
    }

    private RouteDto routeDto(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return new RouteDto(text(node, "providerId"), text(node, "model"));
    }

    private ChatRequest chatRequest(JsonNode p) {
        List<ChatTurnDto> messages = new ArrayList<>();
        JsonNode messagesNode = p.get("messages");
        if (messagesNode != null && messagesNode.isArray()) {
            for (JsonNode m : messagesNode) {
                List<ToolCallDto> calls = null;
                JsonNode callsNode = m.get("toolCalls");
                if (callsNode != null && callsNode.isArray()) {
                    calls = new ArrayList<>();
                    for (JsonNode c : callsNode) {
                        calls.add(new ToolCallDto(text(c, "id"), text(c, "name"), text(c, "command"), text(c, "explanation")));
                    }
                }
                Boolean error = m.hasNonNull("error") ? Boolean.valueOf(m.get("error").asBoolean()) : null;
                messages.add(new ChatTurnDto(text(m, "role"), text(m, "content"), calls,
                        text(m, "toolCallId"), text(m, "toolName"), error));
            }
        }
        ChatContext context = null;
        JsonNode ctx = p.get("context");
        if (ctx != null && !ctx.isNull()) {
            context = new ChatContext(text(ctx, "terminalExcerpt"), stringList(ctx.get("recentCommands")));
        }
        return new ChatRequest(text(p, "sessionId"), messages, context);
    }

    private CompleteRequest completeRequest(JsonNode p) {
        Integer cursor = p.hasNonNull("cursor") ? Integer.valueOf(p.get("cursor").asInt()) : null;
        CompleteContext context = null;
        JsonNode ctx = p.get("context");
        if (ctx != null && !ctx.isNull()) {
            context = new CompleteContext(text(ctx, "terminalExcerpt"), stringList(ctx.get("recentCommands")));
        }
        return new CompleteRequest(text(p, "input"), cursor, text(p, "sessionId"), context);
    }

    private static List<String> stringList(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                if (n != null && !n.isNull()) {
                    out.add(n.asText());
                }
            }
        }
        return out;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        return value == null || value.isBlank() ? null : Enum.valueOf(type, value);
    }

    private static String text(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    private ObjectNode errorNode(String code, String message) {
        ObjectNode node = mapper.createObjectNode();
        node.put("code", code == null ? "ERROR" : code);
        node.put("message", message == null ? "操作失败" : message);
        return node;
    }

    private void sendResult(String requestId, boolean ok, String dataJson, ObjectNode error) {
        try {
            ObjectNode env = mapper.createObjectNode();
            env.put("requestId", requestId);
            env.put("ok", ok);
            if (ok) {
                env.set("data", dataJson == null ? wireMapper.nullNode() : wireMapper.readTree(dataJson));
            } else {
                env.set("error", error == null ? errorNode("ERROR", "操作失败") : error);
            }
            String result = wireMapper.writeValueAsString(env);
            runJs("window.__nativeResult && window.__nativeResult(" + mapper.writeValueAsString(requestId)
                    + "," + mapper.writeValueAsString(result) + ")");
        } catch (Exception ignored) {
            // best effort
        }
    }

    private void emitTermEvent(String type, String sessionId, String text) {
        try {
            String js = "window.__termEvent && window.__termEvent(" + mapper.writeValueAsString(type)
                    + "," + mapper.writeValueAsString(sessionId)
                    + "," + mapper.writeValueAsString(text == null ? "" : text) + ")";
            runJs(js);
        } catch (Exception ignored) {
            // best effort
        }
    }

    private void runJs(String js) {
        activity.runOnUiThread(() -> {
            try {
                webView.evaluateJavascript(js, null);
            } catch (Exception ignored) {
                // WebView may be destroyed
            }
        });
    }

    public void shutdown() {
        executor.shutdownNow();
        try {
            sessions.shutdownAll();
        } catch (Exception ignored) {
            // best effort
        }
    }
}

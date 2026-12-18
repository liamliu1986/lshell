package com.lshell.android;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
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
import com.lshell.update.UpdateSupport;
import com.lshell.update.UpdateSupport.UpdateInfo;

import java.io.File;
import java.io.IOException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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
    private volatile String pendingInstallPath;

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
            case "connections.listFolders":
                return connections.listFolders();
            case "connections.createFolder":
                connections.createFolder(text(payload, "path"));
                return null;
            case "connections.renameFolder":
                connections.renameFolder(text(payload, "path"), text(payload, "newName"));
                return null;
            case "connections.deleteFolder":
                connections.deleteFolder(text(payload, "path"));
                return null;
            case "connections.move":
                return connections.moveConnection(text(payload, "id"), text(payload, "targetFolder"));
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
                return currentVersion();
            }
            case "update.check":
                return checkUpdateInfo();
            case "update.download":
                return downloadUpdate(payload);
            case "update.install": {
                final String apkPath = text(payload, "path");
                if (apkPath != null && !apkPath.isBlank()) {
                    activity.runOnUiThread(() -> installApk(apkPath));
                }
                return null;
            }
            default:
                throw ApiException.badRequest("UNKNOWN_METHOD", "未知操作：" + method);
        }
    }

    // Manual parsing is used instead of Jackson record deserialization: it is
    // independent of Android record reflection quirks and keeps request DTOs
    // strictly aligned with the desktop contract.
    private String currentVersion() {
        try {
            String v = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            return v == null ? UpdateSupport.CURRENT_VERSION : v;
        } catch (Exception ex) {
            return UpdateSupport.CURRENT_VERSION;
        }
    }

    // ---- Auto update -----------------------------------------------------------------------

    private ObjectNode checkUpdateInfo() {
        String current = currentVersion();
        ObjectNode out = mapper.createObjectNode();
        out.put("currentVersion", current);
        String apiUrl = System.getProperty("lshell.updateApiUrl", UpdateSupport.LATEST_RELEASE_API);
        JsonNode root = fetchJson(apiUrl, "Lshell-Android/" + current);
        if (root == null) {
            out.put("available", false);
            return out;
        }
        UpdateInfo info = UpdateSupport.parseRelease(root, UpdateSupport.ANDROID_ASSET_REGEX);
        boolean available = info != null && !info.version().isBlank()
                && UpdateSupport.isNewer(info.version(), current);
        out.put("available", available);
        if (info != null) {
            out.put("version", info.version());
            out.put("notes", info.notes() == null ? "" : info.notes());
            out.put("releaseUrl", info.releaseUrl() == null ? "" : info.releaseUrl());
            out.put("assetName", info.assetName() == null ? "" : info.assetName());
            out.put("assetUrl", info.assetUrl() == null ? "" : info.assetUrl());
            out.put("assetSize", info.assetSize());
            out.put("assetDigest", info.assetDigest() == null ? "" : info.assetDigest());
        }
        return out;
    }

    private JsonNode fetchJson(String url, String userAgent) {
        HttpURLConnection connection = null;
        try {
            URL target = URI.create(url).toURL();
            connection = (HttpURLConnection) target.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(20_000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", userAgent);
            int status = connection.getResponseCode();
            if (status == 403 || status == 429) {
                throw ApiException.badGateway("UPDATE_CHECK_FAILED", "GitHub 接口请求过于频繁，请稍后再试。");
            }
            if (status == 404) {
                return null;
            }
            if (status < 200 || status >= 300) {
                throw ApiException.badGateway("UPDATE_CHECK_FAILED", "检查更新失败（HTTP " + status + "）。");
            }
            String body = readStream(connection.getInputStream());
            if (body.isBlank()) {
                throw ApiException.badGateway("UPDATE_CHECK_FAILED", "更新服务返回了空响应。");
            }
            return mapper.readTree(body);
        } catch (ApiException ex) {
            throw ex;
        } catch (SocketTimeoutException ex) {
            throw ApiException.badGateway("UPDATE_CHECK_FAILED", "检查更新超时，请检查网络后重试。");
        } catch (Exception ex) {
            String detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            throw ApiException.badGateway("UPDATE_CHECK_FAILED", "无法连接更新服务：" + detail);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String readStream(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in) {
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = stream.read(chunk)) >= 0) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toString(StandardCharsets.UTF_8.name());
        }
    }

    private String downloadUpdate(JsonNode payload) {
        String url = text(payload, "assetUrl");
        if (url == null || url.isBlank()) {
            url = text(payload, "url");
        }
        String assetName = text(payload, "assetName");
        String digest = text(payload, "assetDigest");
        String version = text(payload, "version");
        if (url == null || url.isBlank()) {
            throw ApiException.badGateway("UPDATE_DOWNLOAD_FAILED", "该版本没有提供 Android 安装包。");
        }
        String safeName = (assetName == null || assetName.isBlank()
                ? "Lshell-Android-" + (version == null ? "latest" : version) + ".apk" : assetName)
                .replaceAll("[^A-Za-z0-9._-]", "_");
        File dir = new File(activity.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) {
            throw ApiException.badGateway("UPDATE_DOWNLOAD_FAILED", "无法创建更新缓存目录。");
        }
        File target = new File(dir, safeName);
        File part = new File(dir, safeName + ".part");
        if (target.isFile() && digest != null && !digest.isBlank() && digestMatchesFile(target, digest)) {
            emitUpdateProgress(100);
            return target.getAbsolutePath();
        }
        long declaredSize = payload.hasNonNull("assetSize") ? payload.get("assetSize").asLong(0) : 0;
        Exception lastError = null;
        boolean downloaded = false;
        for (String candidate : UpdateSupport.downloadUrls(url)) {
            try {
                Log.i("LshellUpdate", "downloading from " + candidate);
                downloadUpdateFrom(candidate, part, declaredSize);
                Log.i("LshellUpdate", "downloaded " + part.length() + " bytes from " + candidate);
                downloaded = true;
                break;
            } catch (Exception ex) {
                Log.w("LshellUpdate", "attempt failed: " + candidate + " -> " + ex);
                lastError = ex;
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
        if (!downloaded) {
            if (lastError instanceof ApiException api) {
                throw api;
            }
            String detail = lastError == null ? "未知错误"
                    : (lastError.getMessage() == null ? lastError.getClass().getSimpleName() : lastError.getMessage());
            throw ApiException.badGateway("UPDATE_DOWNLOAD_FAILED", "下载更新包失败：" + detail);
        }
        String actualHex;
        try (InputStream in = new java.io.FileInputStream(part)) {
            actualHex = UpdateSupport.sha256Hex(in);
        } catch (Exception ex) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw ApiException.badGateway("UPDATE_DOWNLOAD_FAILED", "无法校验更新包：" + ex.getMessage());
        }
        if (!UpdateSupport.digestMatches(digest, actualHex)) {
            Log.w("LshellUpdate", "digest mismatch expected=" + digest + " actual=" + actualHex + " size=" + part.length());
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw ApiException.badGateway("UPDATE_DOWNLOAD_FAILED", "更新包校验失败（SHA-256 不匹配），已取消安装。");
        }
        if (target.exists() && !target.delete()) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw ApiException.badGateway("UPDATE_DOWNLOAD_FAILED", "无法替换旧的更新包。");
        }
        if (!part.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw ApiException.badGateway("UPDATE_DOWNLOAD_FAILED", "无法保存更新包。");
        }
        return target.getAbsolutePath();
    }

    private void downloadUpdateFrom(String url, File part, long declaredSize) throws Exception {
        HttpURLConnection connection = null;
        boolean success = false;
        try {
            URL targetUrl = URI.create(url).toURL();
            connection = (HttpURLConnection) targetUrl.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(15_000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Lshell-Android/" + currentVersion());
            connection.setRequestProperty("Accept", "application/octet-stream");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("下载更新包失败（HTTP " + status + "）。");
            }
            long total = connection.getContentLengthLong();
            if (total <= 0) {
                total = declaredSize;
            }
            long start = System.currentTimeMillis();
            try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[16 * 1024];
                long downloaded = 0;
                int lastPercent = -1;
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                    downloaded += read;
                    long elapsed = System.currentTimeMillis() - start;
                    if (elapsed > 10 * 60 * 1000L) {
                        throw new IOException("下载超时，请检查网络后重试。");
                    }
                    if (elapsed > 12_000 && downloaded < 512 * 1024) {
                        throw new IOException("下载速度过慢，正在尝试备用下载线路…");
                    }
                    if (total > 0) {
                        int percent = (int) Math.min(100, downloaded * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            emitUpdateProgress(percent);
                        }
                    }
                }
            }
            success = true;
        } catch (SocketTimeoutException ex) {
            throw new IOException("下载连接超时，请检查网络后重试。");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            if (!success) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    private static boolean digestMatchesFile(File file, String expectedDigest) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            return UpdateSupport.digestMatches(expectedDigest, UpdateSupport.sha256Hex(in));
        } catch (Exception ex) {
            return false;
        }
    }

    private void emitUpdateProgress(int percent) {
        runJs("window.__updateProgress && window.__updateProgress(" + percent + ")");
    }

    private void emitUpdateNotice(String message) {
        try {
            runJs("window.__updateNotice && window.__updateNotice(" + mapper.writeValueAsString(message) + ")");
        } catch (Exception ignored) {
            // ignore
        }
    }

    private void emitUpdateError(String message) {
        try {
            runJs("window.__updateError && window.__updateError(" + mapper.writeValueAsString(message) + ")");
        } catch (Exception ignored) {
            // ignore
        }
    }

    private void installApk(String path) {
        File file = new File(path);
        if (!file.isFile()) {
            emitUpdateError("安装包不存在，请重新下载。");
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            pendingInstallPath = path;
            try {
                Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(settings);
                emitUpdateNotice("请在系统设置中允许 Lshell 安装未知应用，返回后将自动继续安装");
            } catch (Exception ex) {
                emitUpdateError("无法打开“安装未知应用”设置：" + ex.getMessage());
            }
            return;
        }
        pendingInstallPath = null;
        Uri uri = new Uri.Builder()
                .scheme("content")
                .authority(activity.getPackageName() + ".updates")
                .appendPath(file.getName())
                .build();
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, UpdateFileProvider.MIME_APK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(intent);
            emitUpdateNotice("已打开系统安装程序，请按提示完成安装");
        } catch (Exception ex) {
            emitUpdateError("无法启动系统安装程序：" + ex.getMessage());
        }
    }

    /** Called from MainActivity.onResume: resumes a pending install after the user grants permission. */
    public void onResume() {
        String pending = pendingInstallPath;
        if (pending != null && !pending.isBlank() && Build.VERSION.SDK_INT >= 26
                && activity.getPackageManager().canRequestPackageInstalls()) {
            installApk(pending);
        }
    }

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

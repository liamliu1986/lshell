package com.scterm.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpProgressMonitor;
import com.scterm.ai.AiClientRegistry;
import com.scterm.ai.AiService;
import com.scterm.ai.AnthropicClient;
import com.scterm.ai.OpenAiCompatibleClient;
import com.scterm.audit.AuditRecord;
import com.scterm.audit.AuditService;
import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;
import com.scterm.dto.AiDtos.ChatContext;
import com.scterm.dto.AiDtos.ChatRequest;
import com.scterm.dto.AiDtos.ChatTurnDto;
import com.scterm.dto.AiDtos.CompleteContext;
import com.scterm.dto.AiDtos.CompleteRequest;
import com.scterm.dto.AiDtos.ToolCallDto;
import com.scterm.dto.ConnectionDtos.ConnectionRequest;
import com.scterm.dto.ProviderDtos.ProviderRequest;
import com.scterm.dto.ProviderDtos.RouteDto;
import com.scterm.dto.ProviderDtos.RoutingRequest;
import com.scterm.dto.SshDtos.ExecResult;
import com.scterm.model.AiProtocol;
import com.scterm.model.AuthType;
import com.scterm.model.HostKeyPolicy;
import com.scterm.security.CommandRiskAnalyzer;
import com.scterm.security.CommandRiskAnalyzer.Assessment;
import com.scterm.security.SecretCipher;
import com.scterm.service.ConnectionService;
import com.scterm.service.ConnectionTransferService;
import com.scterm.service.ProviderService;
import com.scterm.ssh.SshClientService;
import com.scterm.monitor.SystemMetricsCollector;
import com.scterm.ssh.SshTerminalSession;
import com.scterm.ssh.TerminalSessionManager;
import com.scterm.store.AppStore;
import com.scterm.transfer.RemoteScriptUploadPlan;
import com.scterm.transfer.RemoteScriptUploadResult;
import com.scterm.transfer.RemoteScriptUploadService;
import com.scterm.transfer.RemoteScriptUploads;
import com.scterm.update.UpdateSupport;
import com.scterm.update.UpdateSupport.UpdateInfo;

import java.io.ByteArrayOutputStream;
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
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Vector;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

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
    private final AuditService audit;
    private final SshClientService sshClient;
    private final SystemMetricsCollector metricsCollector = new SystemMetricsCollector();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private volatile String pendingInstallPath;
    private volatile String pendingUploadSessionId;
    private volatile String pendingUploadRemoteDir;
    private volatile String pendingDownloadSessionId;
    private volatile String pendingDownloadRemotePath;
    private volatile String pendingDownloadName;
    private volatile String pendingExportJson;
    private volatile String pendingChatMarkdown;

    public static final int REQUEST_PICK_UPLOAD = 1001;
    public static final int REQUEST_CREATE_DOWNLOAD = 1002;
    public static final int REQUEST_CREATE_EXPORT = 1003;
    public static final int REQUEST_OPEN_IMPORT = 1004;
    public static final int REQUEST_CREATE_CHAT_EXPORT = 1005;
    public static final int REQUEST_PICK_SCRIPT = 1006;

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
        File dataDir = new File(activity.getFilesDir(), "scterm-data");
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
        this.sshClient = new SshClientService(properties);
        this.sessions = new TerminalSessionManager(connections, sshClient, properties);
        this.ai = new AiService(store, providers, clients, sessions);
        this.audit = new AuditService(properties.getDataDir(), mapper);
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

    /** Pure local analysis; deliberately synchronous so card rendering cannot race AI responses. */
    @JavascriptInterface
    public String assessCommandRisk(String command) {
        try {
            Assessment assessment = CommandRiskAnalyzer.assess(command);
            ObjectNode node = mapper.createObjectNode();
            node.put("level", assessment.level().name());
            node.put("label", assessment.level().label());
            node.put("requiresExtraConfirmation", assessment.requiresExtraConfirmation());
            node.put("compound", assessment.compound());
            ArrayNode reasons = node.putArray("reasons");
            assessment.reasons().forEach(reasons::add);
            ArrayNode rules = node.putArray("matchedRules");
            assessment.matchedRules().forEach(rules::add);
            return wireMapper.writeValueAsString(node);
        } catch (Exception ex) {
            return "{\"level\":\"L2\",\"label\":\"未知操作\","
                    + "\"reasons\":[\"本地风险分析不可用，按未知操作处理\"],"
                    + "\"matchedRules\":[\"ANALYZER_ERROR\"],\"requiresExtraConfirmation\":false,"
                    + "\"compound\":false}";
        }
    }

    /** Synchronous SHA-256 for the upload preview; content never leaves the device. */
    @JavascriptInterface
    public String hashScriptText(String content) {
        return RemoteScriptUploads.sha256Text(content == null ? "" : content);
    }

    /** Opens SAF for one UTF-8 script and returns its text to the upload preview, not SFTP yet. */
    @JavascriptInterface
    public void pickScript() {
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivityForResult(intent, REQUEST_PICK_SCRIPT);
            } catch (Exception ex) {
                emitScriptPickEvent(scriptPickEvent("error", "message", "无法打开系统文件选择器：" + safeMessage(ex)));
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
            case "connections.exportFile":
                startConnectionExport(payload);
                return null;
            case "connections.importFile":
                startConnectionImport();
                return null;
            case "connections.importJson":
                return importConnectionsFromJson(payload);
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
            case "audit.record":
                return audit.record(auditRecord(payload));
            case "audit.list":
                return audit.query(text(payload, "connectionId"), text(payload, "riskLevel"),
                        text(payload, "status"), text(payload, "keyword"),
                        longOrNull(payload, "since"), longOrNull(payload, "until"),
                        payload.path("limit").asInt(500));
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
            case "monitor.snapshot": {
                String sessionId = text(payload, "sessionId");
                SshTerminalSession session = sessions.require(sessionId);
                ExecResult result = sshClient.exec(session.sshSession(), SystemMetricsCollector.COMMAND, 8);
                return metricsCollector.snapshot(sessionId, result.output());
            }
            case "sftp.list":
                return sftpList(payload);
            case "sftp.preview":
                return sftpPreview(payload);
            case "sftp.uploadText":
                return sftpUploadText(payload);
            case "sftp.pickUpload":
                sftpPickUpload(payload);
                return null;
            case "sftp.pickDownload":
                sftpPickDownload(payload);
                return null;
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
        String apiUrl = System.getProperty("scterm.updateApiUrl", UpdateSupport.LATEST_RELEASE_API);
        JsonNode root = fetchJson(apiUrl, "Scterm-Android/" + current);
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
                ? "Scterm-Android-" + (version == null ? "latest" : version) + ".apk" : assetName)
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
                Log.i("SctermUpdate", "downloading from " + candidate);
                downloadUpdateFrom(candidate, part, declaredSize);
                Log.i("SctermUpdate", "downloaded " + part.length() + " bytes from " + candidate);
                downloaded = true;
                break;
            } catch (Exception ex) {
                Log.w("SctermUpdate", "attempt failed: " + candidate + " -> " + ex);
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
            Log.w("SctermUpdate", "digest mismatch expected=" + digest + " actual=" + actualHex + " size=" + part.length());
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
            connection.setRequestProperty("User-Agent", "Scterm-Android/" + currentVersion());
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
                emitUpdateNotice("请在系统设置中允许 Smartchat Term 安装未知应用，返回后将自动继续安装");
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
                    policy, text(p, "group"), text(p, "description"), text(p, "aiRules"));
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
        return new RoutingRequest(routeDto(p.get("chat")), routeDto(p.get("completion")),
                p.has("globalPrompt") ? text(p, "globalPrompt") : null);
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
                        calls.add(new ToolCallDto(text(c, "id"), text(c, "name"), text(c, "command"),
                                text(c, "explanation"), text(c, "sessionId"), text(c, "connectionId"),
                                text(c, "connectionName")));
                    }
                }
                Boolean error = m.hasNonNull("error") ? Boolean.valueOf(m.get("error").asBoolean()) : null;
                messages.add(new ChatTurnDto(text(m, "role"), text(m, "content"), calls,
                        text(m, "toolCallId"), text(m, "toolName"), error, text(m, "target"),
                        text(m, "sessionId"), text(m, "connectionId")));
            }
        }
        ChatContext context = null;
        JsonNode ctx = p.get("context");
        if (ctx != null && !ctx.isNull()) {
            context = new ChatContext(text(ctx, "terminalExcerpt"), stringList(ctx.get("recentCommands")),
                    text(ctx, "currentWorkingDirectory"));
        }
        return new ChatRequest(text(p, "sessionId"), text(p, "connectionId"),
                text(p, "connectionName"), messages, context);
    }

    private CompleteRequest completeRequest(JsonNode p) {
        Integer cursor = p.hasNonNull("cursor") ? Integer.valueOf(p.get("cursor").asInt()) : null;
        CompleteContext context = null;
        JsonNode ctx = p.get("context");
        if (ctx != null && !ctx.isNull()) {
            context = new CompleteContext(text(ctx, "terminalExcerpt"), stringList(ctx.get("recentCommands")),
                    text(ctx, "currentWorkingDirectory"), text(ctx, "cliDialect"));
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

    private static AuditRecord auditRecord(JsonNode payload) {
        return new AuditRecord(
                text(payload, "id"),
                payload.path("timestamp").asLong(0),
                text(payload, "connectionId"),
                text(payload, "connectionName"),
                text(payload, "sessionId"),
                text(payload, "toolCallId"),
                text(payload, "command"),
                text(payload, "riskLevel"),
                text(payload, "riskLabel"),
                stringList(payload.get("riskReasons")),
                payload.path("compound").asBoolean(false),
                text(payload, "approval"),
                text(payload, "status"),
                integerOrNull(payload, "exitCode"),
                booleanOrNull(payload, "exitCodeKnown"),
                booleanOrNull(payload, "timedOut"),
                longOrNull(payload, "durationMs"),
                integerOrNull(payload, "outputLength"),
                booleanOrNull(payload, "outputTruncated"),
                text(payload, "errorMessage"),
                text(payload, "eventType"),
                text(payload, "detail"));
    }

    private static Integer integerOrNull(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        return node == null || node.isNull() || !node.canConvertToInt() ? null : node.asInt();
    }

    private static Long longOrNull(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        return node == null || node.isNull() || !node.canConvertToLong() ? null : node.asLong();
    }

    private static Boolean booleanOrNull(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        return node == null || node.isNull() || !node.isBoolean() ? null : node.asBoolean();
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

    // ---- SFTP file manager -----------------------------------------------------------------

    private static final int PREVIEW_TEXT_LIMIT = 256 * 1024;
    private static final long PREVIEW_IMAGE_LIMIT = 5L * 1024 * 1024;

    private static final class RemoteFile {
        String name;
        boolean dir;
        long size;
        long mtimeMs;
        String permissions;
        boolean link;
    }

    private ChannelSftp openSftp(String sessionId) {
        SshTerminalSession session = sessions.require(sessionId);
        if (session.isTerminated() || !session.sshSession().isConnected()) {
            throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，无法访问远程文件。");
        }
        ChannelSftp channel = null;
        try {
            channel = (ChannelSftp) session.sshSession().openChannel("sftp");
            channel.connect(10_000);
            return channel;
        } catch (Exception ex) {
            if (channel != null) {
                try {
                    channel.disconnect();
                } catch (Exception ignored) {
                    // ignore
                }
            }
            throw ApiException.badGateway("SFTP_CONNECT_FAILED", "无法连接 SFTP 服务：" + safeMessage(ex));
        }
    }

    private static void closeSftp(ChannelSftp channel) {
        if (channel != null) {
            try {
                channel.disconnect();
            } catch (Exception ignored) {
                // ignore
            }
        }
    }

    private static String normalizeRemote(String path) {
        if (path == null || path.isBlank()) {
            return "/";
        }
        String p = path.replace('\\', '/');
        boolean absolute = p.startsWith("/");
        java.util.ArrayDeque<String> stack = new java.util.ArrayDeque<>();
        for (String part : p.split("/")) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (!stack.isEmpty()) {
                    stack.removeLast();
                }
                continue;
            }
            stack.addLast(part);
        }
        String joined = String.join("/", stack);
        return absolute ? "/" + joined : (joined.isEmpty() ? "." : joined);
    }

    private static String resolveRemote(ChannelSftp channel, String requested, String home) throws Exception {
        if (requested == null || requested.isBlank() || "~".equals(requested)) {
            return normalizeRemote(channel.pwd());
        }
        if (requested.startsWith("~/")) {
            return normalizeRemote(channel.pwd() + "/" + requested.substring(2));
        }
        if (requested.startsWith("/")) {
            return normalizeRemote(requested);
        }
        return normalizeRemote(channel.pwd() + "/" + requested);
    }

    private ObjectNode sftpList(JsonNode payload) {
        String sessionId = text(payload, "sessionId");
        String requested = text(payload, "path");
        ChannelSftp channel = openSftp(sessionId);
        try {
            String home = channel.pwd();
            String resolved = resolveRemote(channel, requested, home);
            SftpATTRS attrs = channel.stat(resolved);
            if (!attrs.isDir()) {
                throw ApiException.badRequest("SFTP_NOT_DIRECTORY", "不是目录：" + resolved);
            }
            Vector<ChannelSftp.LsEntry> raw = channel.ls(resolved);
            List<RemoteFile> files = new ArrayList<>();
            for (ChannelSftp.LsEntry item : raw) {
                String name = item.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                SftpATTRS a = item.getAttrs();
                RemoteFile f = new RemoteFile();
                f.name = name;
                f.link = a.isLink();
                f.dir = a.isDir();
                f.size = a.getSize();
                f.mtimeMs = a.getMTime() * 1000L;
                f.permissions = a.getPermissionsString();
                if (f.link) {
                    try {
                        f.dir = channel.stat(resolved.equals("/") ? "/" + name : resolved + "/" + name).isDir();
                    } catch (Exception ignored) {
                        f.dir = false;
                    }
                }
                files.add(f);
            }
            files.sort((a, b) -> {
                if (a.dir != b.dir) {
                    return a.dir ? -1 : 1;
                }
                return a.name.toLowerCase(java.util.Locale.ROOT).compareTo(b.name.toLowerCase(java.util.Locale.ROOT));
            });
            ObjectNode out = mapper.createObjectNode();
            out.put("path", resolved);
            out.put("home", normalizeRemote(home));
            ArrayNode arr = out.putArray("entries");
            for (RemoteFile f : files) {
                ObjectNode n = arr.addObject();
                n.put("name", f.name);
                n.put("dir", f.dir);
                n.put("size", f.size);
                n.put("mtimeMs", f.mtimeMs);
                n.put("permissions", f.permissions == null ? "" : f.permissions);
                n.put("link", f.link);
            }
            return out;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badGateway("SFTP_LIST_FAILED", "读取远程目录失败：" + safeMessage(ex));
        } finally {
            closeSftp(channel);
        }
    }

    private ObjectNode sftpPreview(JsonNode payload) {
        String sessionId = text(payload, "sessionId");
        String requested = text(payload, "path");
        String name = text(payload, "name");
        long declaredSize = payload.hasNonNull("size") ? payload.get("size").asLong(0) : 0;
        String lower = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        boolean maybeImage = lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".bmp") || lower.endsWith(".webp");
        ChannelSftp channel = openSftp(sessionId);
        try {
            String resolved = resolveRemote(channel, requested, channel.pwd());
            SftpATTRS attrs = channel.stat(resolved);
            long size = attrs.getSize();
            ObjectNode out = mapper.createObjectNode();
            if (maybeImage && size > 0 && size <= PREVIEW_IMAGE_LIMIT) {
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                try (InputStream in = channel.get(resolved)) {
                    byte[] chunk = new byte[16 * 1024];
                    long total = 0;
                    int read;
                    while ((read = in.read(chunk)) >= 0) {
                        total += read;
                        if (total > PREVIEW_IMAGE_LIMIT) {
                            break;
                        }
                        buffer.write(chunk, 0, read);
                    }
                }
                byte[] bytes = buffer.toByteArray();
                out.put("kind", "image");
                out.put("imageBase64", Base64.getEncoder().encodeToString(bytes));
                out.put("size", bytes.length);
                out.put("truncated", bytes.length < size);
                return out;
            }
            byte[] buffer = new byte[PREVIEW_TEXT_LIMIT + 1];
            int total = 0;
            try (InputStream in = channel.get(resolved)) {
                while (total < buffer.length) {
                    int read = in.read(buffer, total, buffer.length - total);
                    if (read < 0) {
                        break;
                    }
                    total += read;
                }
            }
            boolean truncated = total > PREVIEW_TEXT_LIMIT || size > PREVIEW_TEXT_LIMIT;
            byte[] data = Arrays.copyOf(buffer, Math.min(total, PREVIEW_TEXT_LIMIT));
            boolean binary = false;
            for (byte b : data) {
                if (b == 0) {
                    binary = true;
                    break;
                }
            }
            String text = null;
            if (!binary) {
                text = new String(data, StandardCharsets.UTF_8);
                int bad = 0;
                int check = Math.min(text.length(), 4000);
                for (int i = 0; i < check; i++) {
                    if (text.charAt(i) == '\uFFFD') {
                        bad++;
                    }
                }
                if (bad > Math.max(3, check / 20)) {
                    text = null;
                }
            }
            if (text == null) {
                out.put("kind", "binary");
                out.put("size", size);
                out.put("truncated", false);
            } else {
                out.put("kind", "text");
                out.put("text", text);
                out.put("size", size);
                out.put("truncated", truncated);
            }
            return out;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badGateway("SFTP_PREVIEW_FAILED", "读取远程文件失败：" + safeMessage(ex));
        } finally {
            closeSftp(channel);
        }
    }

    private void sftpPickUpload(JsonNode payload) {
        final String sessionId = text(payload, "sessionId");
        final String remoteDir = text(payload, "remoteDir");
        pendingUploadSessionId = sessionId;
        pendingUploadRemoteDir = remoteDir;
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startSessionKeepAlive();
                activity.startActivityForResult(intent, REQUEST_PICK_UPLOAD);
            } catch (Exception ex) {
                pendingUploadSessionId = null;
                pendingUploadRemoteDir = null;
                emitSftpEvent("upload", sftpEvent("upload", "error", "message", "无法打开文件选择器：" + safeMessage(ex)));
            }
        });
    }

    private void sftpPickDownload(JsonNode payload) {
        final String sessionId = text(payload, "sessionId");
        final String remotePath = text(payload, "remotePath");
        final String rawName = text(payload, "name");
        final String name = sanitizeFileName(rawName == null || rawName.isBlank() ? "download.bin" : rawName);
        executor.execute(() -> downloadToDownloads(sessionId, remotePath, name));
    }

    private void startSessionKeepAlive() {
        try {
            Intent intent = new Intent(activity, SessionKeepAliveService.class);
            activity.startForegroundService(intent);
        } catch (Exception ex) {
            Log.w("Scterm", "Unable to start session keep-alive service: " + ex);
        }
    }

    private void stopSessionKeepAlive() {
        try {
            activity.stopService(new Intent(activity, SessionKeepAliveService.class));
        } catch (Exception ignored) {
            // best effort
        }
    }

    // ---- AI chat copy / Markdown export ------------------------------------------------------

    @JavascriptInterface
    public void copyChatText(final String text) {
        if (text == null || text.isEmpty()) {
            showChatToast("暂无可复制的内容");
            return;
        }
        executor.execute(() -> {
            try {
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager) activity.getSystemService(Activity.CLIPBOARD_SERVICE);
                if (clipboard == null) {
                    showChatToast("复制失败：系统剪贴板不可用");
                    return;
                }
                clipboard.setPrimaryClip(ClipData.newPlainText("AI 聊天内容", text));
                showChatToast("已复制");
            } catch (Exception ex) {
                showChatToast("复制失败：" + safeMessage(ex));
            }
        });
    }

    @JavascriptInterface
    public void exportChatMarkdown(final String markdown) {
        if (markdown == null || markdown.trim().isEmpty()) {
            showChatToast("当前对话还没有内容");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            final byte[] bytes = markdown.getBytes(StandardCharsets.UTF_8);
            final String displayName = "scterm-ai-chat-" + System.currentTimeMillis() + ".md";
            executor.execute(() -> {
                try {
                    String savedName = exportToDownloadsFolder(bytes, displayName, "text/markdown");
                    showChatToast("AI 对话已保存到 下载/Scterm/" + savedName);
                } catch (Exception ex) {
                    Log.w("SctermChat", "MediaStore markdown export failed: " + ex);
                    showChatToast("AI 对话导出失败：无法写入下载目录，请重试。");
                }
            });
            return;
        }
        pendingChatMarkdown = markdown;
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/markdown");
                intent.putExtra(Intent.EXTRA_TITLE, "scterm-ai-chat-" + System.currentTimeMillis() + ".md");
                intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                activity.startActivityForResult(intent, REQUEST_CREATE_CHAT_EXPORT);
            } catch (Exception ex) {
                pendingChatMarkdown = null;
                showChatToast("无法打开保存对话框：" + safeMessage(ex));
            }
        });
    }

    private void showChatToast(String message) {
        activity.runOnUiThread(() -> Toast.makeText(activity, message, Toast.LENGTH_SHORT).show());
    }

    private void writeChatMarkdown(Uri uri, String markdown, String displayName) {
        final byte[] bytes = markdown.getBytes(StandardCharsets.UTF_8);
        executor.execute(() -> {
            try {
                writeVerifiedDocument(uri, bytes);
                showChatToast("AI 对话已导出");
            } catch (Exception ex) {
                Log.w("SctermChat", "Markdown export failed, trying fallbacks: " + ex);
                if (writeDocumentByPath(uri, bytes)) {
                    showChatToast("AI 对话已导出");
                    return;
                }
                try {
                    String savedName = exportToDownloadsFolder(bytes, displayName, "text/markdown");
                    cleanupEmptyPickedDocument(uri);
                    showChatToast("AI 对话已保存到 下载/Scterm/" + savedName);
                } catch (Exception fallbackEx) {
                    Log.w("SctermChat", "Markdown fallback export failed: " + fallbackEx);
                    showChatToast("AI 对话导出失败：无法写入或校验所选文件，请更换保存位置后重试。");
                }
            }
        });
    }

    /** Writes a picked document and reads it back to reject silent truncation or empty files. */
    private void writeVerifiedDocument(Uri uri, byte[] expected) throws IOException {
        try (OutputStream out = activity.getContentResolver().openOutputStream(uri, "rwt")) {
            if (out == null) {
                throw new IOException("无法写入所选保存位置");
            }
            out.write(expected);
            out.flush();
        }
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("无法读取已导出的文件");
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.max(32, expected.length));
            byte[] chunk = new byte[8192];
            int count;
            while ((count = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, count);
                if (buffer.size() > expected.length) {
                    throw new IOException("导出的文件长度异常");
                }
            }
            if (!Arrays.equals(expected, buffer.toByteArray())) {
                throw new IOException("导出的文件内容不完整或与原文不一致");
            }
        }
    }

    // ---- Connection export / import (fixed scterm-connections format) ----------------------

    private void startConnectionExport(JsonNode payload) {
        boolean includeSecrets = payload.path("includeSecrets").asBoolean(false);
        String passphrase = text(payload, "passphrase");
        final String json;
        try {
            json = new ConnectionTransferService().exportToJson(connections,
                    new ConnectionTransferService.ExportOptions(includeSecrets,
                            includeSecrets ? passphrase : null));
        } catch (Exception ex) {
            emitTransferEvent("export", "error", "message", safeMessage(ex));
            return;
        }
        final byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        final String suggestedName = ConnectionTransferService.suggestedFileName();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            executor.execute(() -> {
                try {
                    String savedName = exportToDownloadsFolder(bytes, suggestedName, "application/json");
                    emitTransferEvent("export", "done", "message", "已保存到 下载/Scterm/" + savedName);
                } catch (Exception ex) {
                    Log.w("SctermSftp", "MediaStore export failed: " + ex);
                    emitTransferEvent("export", "error", "message", "导出失败：无法写入下载目录，请重试。");
                }
            });
            return;
        }
        pendingExportJson = json;
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_TITLE, suggestedName);
                intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                activity.startActivityForResult(intent, REQUEST_CREATE_EXPORT);
            } catch (Exception ex) {
                pendingExportJson = null;
                emitTransferEvent("export", "error", "message", "无法打开保存对话框：" + safeMessage(ex));
            }
        });
    }

    private void startConnectionImport() {
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivityForResult(intent, REQUEST_OPEN_IMPORT);
            } catch (Exception ex) {
                emitTransferEvent("import", "error", "message", "无法打开文件选择器：" + safeMessage(ex));
            }
        });
    }

    private Object importConnectionsFromJson(JsonNode payload) {
        String json = text(payload, "json");
        String passphrase = text(payload, "passphrase");
        ConnectionTransferService.ImportSummary summary =
                new ConnectionTransferService().importFromJson(connections, json, passphrase);
        ObjectNode node = mapper.createObjectNode();
        node.put("imported", summary.importedConnections());
        node.put("folders", summary.importedFolders());
        node.put("skipped", summary.skipped());
        ArrayNode warnings = node.putArray("warnings");
        for (String warning : summary.warnings()) {
            warnings.add(warning);
        }
        return node;
    }

    private String displayNameOf(Uri uri, String fallback) {
        try (Cursor cursor = activity.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isBlank()) {
                    return name;
                }
            }
        } catch (Exception ignored) {
            // fall back
        }
        String last = uri.getLastPathSegment();
        return last == null || last.isBlank() ? fallback : last;
    }

    /** Writes the payload directly to the resolved file path of a picked document. */
    private boolean writeDocumentByPath(Uri uri, byte[] bytes) {
        String path = resolveFilePath(uri);
        if (path == null) {
            return false;
        }
        try {
            try (OutputStream out = new FileOutputStream(path)) {
                out.write(bytes);
                out.flush();
            }
            if (!Arrays.equals(bytes, java.nio.file.Files.readAllBytes(new File(path).toPath()))) {
                throw new IOException("直接写入后校验失败");
            }
            return true;
        } catch (Exception ex) {
            Log.w("SctermSftp", "direct path write failed: " + ex);
            return false;
        }
    }

    /**
     * Removes a zero-byte SAF target left behind when writing/verifying that target fails
     * and the export has already succeeded through a fallback location.
     */
    private void cleanupEmptyPickedDocument(Uri uri) {
        if (uri == null || !isEmptyPickedDocument(uri)) {
            return;
        }
        try {
            int deleted = activity.getContentResolver().delete(uri, null, null);
            if (deleted > 0) {
                return;
            }
        } catch (Exception ex) {
            Log.w("SctermSftp", "SAF empty document delete failed, trying DocumentsContract: " + ex);
        }
        try {
            DocumentsContract.deleteDocument(activity.getContentResolver(), uri);
        } catch (Exception ex) {
            Log.w("SctermSftp", "Unable to remove empty SAF placeholder: " + ex);
        }
    }

    private boolean isEmptyPickedDocument(Uri uri) {
        try (Cursor cursor = activity.getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getLong(0) == 0L;
            }
        } catch (Exception ex) {
            Log.w("SctermSftp", "Unable to inspect SAF placeholder size: " + ex);
        }
        return false;
    }

    /** Fallback export target: the public Downloads/Scterm folder via MediaStore. */
    private String exportToDownloadsFolder(byte[] bytes, String displayName, String mimeType) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Scterm");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri target = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (target == null) {
            throw new IOException("无法在“下载”目录创建文件");
        }
        boolean published = false;
        try {
            writeVerifiedDocument(target, bytes);
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            activity.getContentResolver().update(target, done, null, null);
            published = true;
            return displayNameOf(target, displayName);
        } finally {
            if (!published) {
                try {
                    activity.getContentResolver().delete(target, null, null);
                } catch (Exception ignored) {
                    // Best-effort cleanup of an incomplete pending download.
                }
            }
        }
    }

    private void emitTransferEvent(String action, String status, String key, String value) {
        ObjectNode node = mapper.createObjectNode();
        node.put("action", action);
        node.put("status", status);
        if (key != null) {
            node.put(key, value == null ? "" : value);
        }
        emitTransferNode(node);
    }

    private void emitTransferNode(ObjectNode node) {
        try {
            runJs("window.__transferEvent && window.__transferEvent("
                    + mapper.writeValueAsString(node.toString()) + ")");
        } catch (Exception ignored) {
            // best effort
        }
    }

    /** Called from MainActivity.onActivityResult to finish SAF upload / download flows. */
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_CREATE_CHAT_EXPORT) {
            stopSessionKeepAlive();
        }
        Log.i("SctermSftp", "onActivityResult req=" + requestCode + " result=" + resultCode
                + " flags=" + (data == null ? "null" : Integer.toHexString(data.getFlags()))
                + " data=" + (data == null ? "null" : data.getData()));
        if (requestCode == REQUEST_PICK_SCRIPT) {
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                emitScriptPickEvent(scriptPickEvent("cancel", "message", ""));
                return;
            }
            final Uri uri = data.getData();
            executor.execute(() -> readPickedScript(uri));
        } else if (requestCode == REQUEST_PICK_UPLOAD) {
            final String sessionId = pendingUploadSessionId;
            final String remoteDir = pendingUploadRemoteDir;
            pendingUploadSessionId = null;
            pendingUploadRemoteDir = null;
            if (resultCode != Activity.RESULT_OK || data == null || sessionId == null || remoteDir == null) {
                emitSftpEvent("upload", sftpEvent("upload", "cancel", "message", ""));
                return;
            }
            final List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    if (uri != null) {
                        uris.add(uri);
                    }
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) {
                emitSftpEvent("upload", sftpEvent("upload", "cancel", "message", ""));
                return;
            }
            executor.execute(() -> uploadFromUris(sessionId, remoteDir, uris));
        } else if (requestCode == REQUEST_CREATE_EXPORT) {
            final String json = pendingExportJson;
            pendingExportJson = null;
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null || json == null) {
                emitTransferEvent("export", "cancel", "message", "");
                return;
            }
            final Uri uri = data.getData();
            final String displayName = displayNameOf(uri, "scterm-connections.json");
            executor.execute(() -> {
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                try {
                    writeVerifiedDocument(uri, bytes);
                    emitTransferEvent("export", "done", "message", "导出完成");
                    return;
                } catch (Exception ex) {
                    Log.w("SctermSftp", "SAF export failed, trying direct path: " + ex);
                }
                if (writeDocumentByPath(uri, bytes)) {
                    emitTransferEvent("export", "done", "message", "导出完成");
                    return;
                }
                try {
                    String savedName = exportToDownloadsFolder(bytes, displayName, "application/json");
                    cleanupEmptyPickedDocument(uri);
                    emitTransferEvent("export", "done", "message", "已保存到 下载/Scterm/" + savedName);
                } catch (Exception ex) {
                    emitTransferEvent("export", "error", "message", "导出失败：" + safeMessage(ex));
                }
            });
        } else if (requestCode == REQUEST_CREATE_CHAT_EXPORT) {
            final String markdown = pendingChatMarkdown;
            pendingChatMarkdown = null;
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null || markdown == null) {
                return;
            }
            Uri uri = data.getData();
            writeChatMarkdown(uri, markdown, displayNameOf(uri, "scterm-ai-chat.md"));
        } else if (requestCode == REQUEST_OPEN_IMPORT) {
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                emitTransferEvent("import", "cancel", "message", "");
                return;
            }
            final Uri uri = data.getData();
            executor.execute(() -> {
                try {
                    String content = readDocumentText(uri);
                    ObjectNode node = mapper.createObjectNode();
                    node.put("action", "import");
                    node.put("status", "picked");
                    node.put("needsPassphrase", ConnectionTransferService.requiresPassphrase(content));
                    node.put("json", content);
                    emitTransferNode(node);
                } catch (Exception ex) {
                    emitTransferEvent("import", "error", "message", "读取导入文件失败：" + safeMessage(ex));
                }
            });
        }
    }

    /**
     * Reads a picked document. Some document providers refuse {@code openInputStream}
     * for their pseudo document ids, so the real file path is resolved through the
     * {@code _data} column and read directly as a fallback.
     */
    private String readDocumentText(Uri uri) throws Exception {
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            if (in != null) {
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = in.read(chunk)) >= 0) {
                    buffer.write(chunk, 0, read);
                }
                return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (Exception ex) {
            Log.w("SctermSftp", "openInputStream failed, trying direct path: " + ex);
        }
        String path = resolveFilePath(uri);
        if (path == null) {
            throw new IOException("无法读取所选文件");
        }
        File file = new File(path);
        if (!file.isFile()) {
            throw new IOException("无法读取所选文件：" + path);
        }
        byte[] bytes = new byte[(int) file.length()];
        try (InputStream in = new java.io.FileInputStream(file)) {
            int offset = 0;
            while (offset < bytes.length) {
                int read = in.read(bytes, offset, bytes.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** Resolves the real filesystem path of a document uri via the {@code _data} column. */
    private String resolveFilePath(Uri uri) {
        // Some Downloads providers encode the absolute path directly in the document id,
        // but do not expose _data or issue a writable URI grant (notably MuMu's image).
        String documentId = null;
        try {
            documentId = android.provider.DocumentsContract.getDocumentId(uri);
        } catch (Exception ignored) {
            // Not a DocumentsContract URI.
        }
        if (documentId != null && documentId.startsWith("raw:")) {
            String rawPath = documentId.substring("raw:".length());
            if (!rawPath.isBlank()) {
                return rawPath;
            }
        }
        String encodedPath = uri.getLastPathSegment();
        if (encodedPath != null) {
            String decoded = Uri.decode(encodedPath);
            if (decoded.startsWith("raw:")) {
                String rawPath = decoded.substring("raw:".length());
                if (!rawPath.isBlank()) {
                    return rawPath;
                }
            }
        }
        try (Cursor cursor = activity.getContentResolver().query(uri,
                new String[]{"_data"}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String path = cursor.getString(0);
                if (path != null && !path.isBlank()) {
                    return path;
                }
            }
        } catch (Exception ignored) {
            // provider does not expose _data
        }
        try (Cursor cursor = activity.getContentResolver().query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                new String[]{MediaStore.MediaColumns.DATA},
                MediaStore.MediaColumns.DISPLAY_NAME + " = ?",
                new String[]{displayNameOf(uri, "")}, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String path = cursor.getString(0);
                if (path != null && !path.isBlank()) {
                    return path;
                }
            }
        } catch (Exception ignored) {
            // provider does not expose DATA
        }
        return null;
    }

    private String uploadDisplayName(Uri uri) {
        try (Cursor cursor = activity.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isBlank()) {
                    return sanitizeFileName(name);
                }
            }
        } catch (Exception ignored) {
            // fall back to path segment
        }
        String last = uri.getLastPathSegment();
        return sanitizeFileName(last == null ? "upload.bin" : last);
    }

    private static String sanitizeFileName(String name) {
        String cleaned = name.replace('\\', '_').replace('/', '_').replace("\u0000", "").trim();
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "upload.bin";
        }
        return cleaned;
    }

    private ObjectNode sftpUploadText(JsonNode payload) {
        String sessionId = text(payload, "sessionId");
        String connectionId = text(payload, "connectionId");
        String connectionName = text(payload, "connectionName");
        String directory = text(payload, "directory");
        String fileName = text(payload, "fileName");
        String content = text(payload, "content");
        String policy = text(payload, "conflictPolicy");
        boolean addExecutePermission = payload.path("addExecutePermission").asBoolean(false);
        if (sessionId == null || sessionId.isBlank()) {
            throw ApiException.badRequest("SESSION_REQUIRED", "缺少目标 SSH 会话。");
        }
        RemoteScriptUploadPlan plan = RemoteScriptUploads.plan(connectionId, connectionName, sessionId,
                directory, fileName, content == null ? "" : content, policy, addExecutePermission);
        String correlationId = "upload_" + java.util.UUID.randomUUID().toString().replace("-", "");
        ChannelSftp channel = null;
        try {
            channel = openSftp(sessionId);
            RemoteScriptUploadResult result = RemoteScriptUploadService.uploadText(channel, plan, content);
            recordScriptUploadAudit(correlationId, plan, result, "SUCCESS", null);
            ObjectNode node = mapper.createObjectNode();
            node.put("remotePath", result.remotePath());
            node.put("sizeBytes", result.sizeBytes());
            node.put("sha256", result.sha256());
            node.put("conflictPolicy", result.conflictPolicy());
            if (result.backupPath() != null) {
                node.put("backupPath", result.backupPath());
            }
            node.put("executePermissionAdded", result.executePermissionAdded());
            node.put("correlationId", correlationId);
            return node;
        } catch (Exception ex) {
            recordScriptUploadAudit(correlationId, plan, null, "FAILED", safeMessage(ex));
            throw ApiException.internal("SFTP_UPLOAD_FAILED", "脚本上传失败：" + safeMessage(ex), ex);
        } finally {
            closeSftp(channel);
        }
    }

    private void recordScriptUploadAudit(String correlationId, RemoteScriptUploadPlan plan,
                                         RemoteScriptUploadResult result, String status, String error) {
        try {
            String detail = "correlation=" + correlationId
                    + (result == null ? "" : "; path=" + result.remotePath()
                    + "; sha256=" + result.sha256()
                    + "; bytes=" + result.sizeBytes()
                    + "; policy=" + result.conflictPolicy()
                    + (result.backupPath() == null ? "" : "; backup=" + result.backupPath())
                    + "; chmod=" + result.executePermissionAdded());
            AuditRecord record = new AuditRecord(
                    "audit_" + java.util.UUID.randomUUID().toString().replace("-", ""),
                    System.currentTimeMillis(), plan.connectionId(), plan.connectionName(),
                    plan.sessionId(), correlationId, "上传脚本：" + plan.remotePath(),
                    "FILE_TRANSFER", "脚本上传", List.of(), false, "UPLOAD_CONFIRMED", status,
                    null, null, false, null,
                    (int) Math.min(Integer.MAX_VALUE, plan.sizeBytes()), false, error,
                    "FILE_UPLOAD", detail);
            audit.record(record);
        } catch (RuntimeException ignored) {
            // 审计失败不改变上传结果。
        }
    }

    private void readPickedScript(Uri uri) {
        try {
            String name = sanitizeFileName(displayNameOf(uri, "script.sh"));
            long size = -1L;
            try (Cursor cursor = activity.getContentResolver().query(uri,
                    new String[]{OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                    size = cursor.getLong(0);
                }
            } catch (Exception ignored) {
                // Some SAF providers omit size; the streamed byte count remains authoritative.
            }
            byte[] bytes;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IOException("无法读取所选文件");
                }
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                long total = 0;
                boolean truncated = false;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > 2L * 1024 * 1024) {
                        truncated = true;
                        break;
                    }
                    out.write(buffer, 0, read);
                }
                if (truncated) {
                    emitScriptPickEvent(scriptPickEvent("error", "message",
                            "脚本文件超过 2 MB；为避免读入预览，本次未上传。请使用文件面板上传二进制文件。"));
                    return;
                }
                bytes = out.toByteArray();
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            ObjectNode node = scriptPickEvent("picked", "name", name);
            node.put("sizeBytes", bytes.length);
            node.put("declaredSizeBytes", size);
            node.put("sha256", RemoteScriptUploads.sha256Text(text));
            node.put("text", text);
            node.put("truncated", false);
            emitScriptPickEvent(node);
        } catch (Exception ex) {
            emitScriptPickEvent(scriptPickEvent("error", "message", "读取本地脚本失败：" + safeMessage(ex)));
        }
    }

    private ObjectNode scriptPickEvent(String status, String key, String value) {
        ObjectNode node = mapper.createObjectNode();
        node.put("status", status);
        if (key != null) {
            node.put(key, value == null ? "" : value);
        }
        return node;
    }

    private void emitScriptPickEvent(ObjectNode node) {
        try {
            runJs("window.__scriptPickEvent && window.__scriptPickEvent("
                    + mapper.writeValueAsString(node) + ")");
        } catch (Exception ignored) {
            // WebView may be closing; picker result is best-effort.
        }
    }

    private void uploadFromUris(String sessionId, String remoteDir, List<Uri> uris) {
        ChannelSftp channel = null;
        String currentName = "";
        try {
            channel = openSftp(sessionId);
            for (Uri uri : uris) {
                currentName = uploadDisplayName(uri);
                final String label = currentName;
                String remotePath = "/".equals(remoteDir) ? "/" + label : remoteDir + "/" + label;
                SftpProgressMonitor monitor = new SftpProgressMonitor() {
                    private long total = 1;
                    private long sent;
                    private int lastPercent = -1;

                    @Override
                    public void init(int op, String src, String dest, long max) {
                        total = Math.max(1, max);
                    }

                    @Override
                    public boolean count(long count) {
                        sent += count;
                        int percent = (int) Math.min(100, sent * 100 / total);
                        if (percent != lastPercent && (percent == 100 || percent - lastPercent >= 5)) {
                            lastPercent = percent;
                            ObjectNode n = sftpEvent("upload", "progress", "name", label);
                            n.put("percent", percent);
                            emitSftpEvent("upload", n);
                        }
                        return true;
                    }

                    @Override
                    public void end() {
                    }
                };
                try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("无法读取所选文件");
                    }
                    channel.put(in, remotePath, monitor, ChannelSftp.OVERWRITE);
                }
            }
            ObjectNode done = sftpEvent("upload", "done", "remoteDir", remoteDir);
            done.put("count", uris.size());
            emitSftpEvent("upload", done);
        } catch (Throwable ex) {
            ObjectNode err = sftpEvent("upload", "error", "message",
                    (currentName.isEmpty() ? "" : currentName + "：") + safeMessage(ex));
            err.put("remoteDir", remoteDir);
            emitSftpEvent("upload", err);
        } finally {
            closeSftp(channel);
        }
    }

    private static String mimeTypeForName(String name) {
        String lower = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".log") || lower.endsWith(".md") || lower.endsWith(".json")
                || lower.endsWith(".yaml") || lower.endsWith(".yml") || lower.endsWith(".sh") || lower.endsWith(".conf")) {
            return "text/plain";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (lower.endsWith(".zip")) {
            return "application/zip";
        }
        return "application/octet-stream";
    }

    private static File uniqueLegacyFile(File dir, String name) {
        File candidate = new File(dir, name);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists()) {
                return candidate;
            }
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }

    /** Downloads a remote file straight into the public Downloads/Scterm folder and reports progress via events. */
    private void downloadToDownloads(String sessionId, String remotePath, String name) {
        ChannelSftp channel = null;
        Uri mediaUri = null;
        boolean success = false;
        try {
            channel = openSftp(sessionId);
            String resolved = resolveRemote(channel, remotePath, channel.pwd());
            long size = 0;
            try {
                size = channel.stat(resolved).getSize();
            } catch (Exception ignored) {
                // unknown size
            }
            long total = Math.max(1, size);
            long transferred = 0;
            int lastPercent = -1;
            String location;
            try (InputStream in = channel.get(resolved)) {
                OutputStream out;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, mimeTypeForName(name));
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Scterm");
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    mediaUri = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (mediaUri == null) {
                        throw new IOException("无法在“下载”目录创建文件");
                    }
                    out = activity.getContentResolver().openOutputStream(mediaUri, "w");
                    if (out == null) {
                        throw new IOException("无法写入“下载”目录");
                    }
                    location = "下载/Scterm/" + name;
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Scterm");
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IOException("无法创建“下载/Scterm”目录");
                    }
                    File target = uniqueLegacyFile(dir, name);
                    out = new FileOutputStream(target);
                    location = "下载/Scterm/" + target.getName();
                }
                try (OutputStream stream = out) {
                    byte[] buffer = new byte[32 * 1024];
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        stream.write(buffer, 0, read);
                        transferred += read;
                        int percent = (int) Math.min(100, transferred * 100 / total);
                        if (percent != lastPercent && (percent == 100 || percent - lastPercent >= 5)) {
                            lastPercent = percent;
                            ObjectNode n = sftpEvent("download", "progress", "name", name);
                            n.put("percent", percent);
                            emitSftpEvent("download", n);
                        }
                    }
                }
            }
            if (mediaUri != null) {
                ContentValues doneValues = new ContentValues();
                doneValues.put(MediaStore.MediaColumns.IS_PENDING, 0);
                activity.getContentResolver().update(mediaUri, doneValues, null, null);
            }
            success = true;
            ObjectNode done = sftpEvent("download", "done", "name", name);
            done.put("bytes", transferred);
            done.put("location", location);
            emitSftpEvent("download", done);
        } catch (Throwable ex) {
            Log.w("SctermSftp", "download failed: " + ex, ex);
            emitSftpEvent("download", sftpEvent("download", "error", "message", safeMessage(ex)));
        } finally {
            closeSftp(channel);
            if (!success && mediaUri != null) {
                try {
                    activity.getContentResolver().delete(mediaUri, null, null);
                } catch (Exception ignored) {
                    // ignore cleanup failure
                }
            }
        }
    }

    private ObjectNode sftpEvent(String action, String status, String key, String value) {
        ObjectNode node = sftpEvent(action, status, key, value, null);
        return node;
    }

    private ObjectNode sftpEvent(String action, String status, String key, String value, String extraKey) {
        ObjectNode node = mapper.createObjectNode();
        node.put("action", action);
        node.put("status", status);
        if (key != null) {
            if ("percent".equals(key)) {
                node.put(key, 0);
            } else {
                node.put(key, value == null ? "" : value);
            }
        }
        if (extraKey != null) {
            node.put(extraKey, value == null ? "" : value);
        }
        return node;
    }

    private void emitSftpEvent(String action, ObjectNode node) {
        try {
            String actionJson = mapper.writeValueAsString(action);
            String nodeJson = mapper.writeValueAsString(node.toString());
            runJs("window.__sftpEvent && window.__sftpEvent(" + actionJson + "," + nodeJson + ")");
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static String safeMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    public void shutdown() {
        stopSessionKeepAlive();
        executor.shutdownNow();
        try {
            sessions.shutdownAll();
        } catch (Exception ignored) {
            // best effort
        }
    }
}

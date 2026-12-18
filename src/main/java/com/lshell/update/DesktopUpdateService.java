package com.lshell.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.common.ApiException;
import com.lshell.store.AppStore;
import com.lshell.update.UpdateSupport.UpdateInfo;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * Checks GitHub Releases for a newer Windows installer and downloads it.
 * All methods block and are meant to be called from a background thread.
 */
public class DesktopUpdateService {

    private final ObjectMapper mapper = AppStore.createMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(12))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * Returns the newer release info, or {@code null} when already up to date.
     *
     * @throws ApiException when the update server cannot be reached or answers unexpectedly
     */
    public UpdateInfo checkForUpdate() {
        String apiUrl = System.getProperty("lshell.updateApiUrl", UpdateSupport.LATEST_RELEASE_API);
        JsonNode root;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl))
                    .timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "Lshell-Desktop/" + UpdateSupport.CURRENT_VERSION)
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 403 || status == 429) {
                throw ApiException.badGateway("UPDATE_CHECK_FAILED", "GitHub 接口请求过于频繁，请稍后再试。");
            }
            if (status == 404) {
                return null;
            }
            if (status < 200 || status >= 300) {
                throw ApiException.badGateway("UPDATE_CHECK_FAILED", "检查更新失败（HTTP " + status + "）。");
            }
            String body = response.body();
            if (body == null || body.isBlank()) {
                throw ApiException.badGateway("UPDATE_CHECK_FAILED", "更新服务返回了空响应。");
            }
            root = mapper.readTree(body);
        } catch (HttpTimeoutException ex) {
            throw ApiException.badGateway("UPDATE_CHECK_FAILED", "检查更新超时，请检查网络后重试。");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw ApiException.badGateway("UPDATE_CHECK_FAILED", "检查更新已取消。");
        } catch (IOException | IllegalArgumentException ex) {
            String detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            throw ApiException.badGateway("UPDATE_CHECK_FAILED", "无法连接更新服务：" + detail);
        }
        UpdateInfo info = UpdateSupport.parseRelease(root, UpdateSupport.WINDOWS_ASSET_REGEX);
        if (info == null || info.version().isBlank()) {
            return null;
        }
        if (!UpdateSupport.isNewer(info.version(), UpdateSupport.CURRENT_VERSION)) {
            return null;
        }
        return info;
    }

    /** Downloads the installer asset, verifies its SHA-256 digest when provided, and returns the local file. */
    public Path downloadInstaller(UpdateInfo info, IntConsumer progressPercent) throws IOException, InterruptedException {
        if (info == null || info.assetUrl() == null || info.assetUrl().isBlank()) {
            throw new IOException("该版本没有提供 Windows 安装包。");
        }
        Path dir = Paths.get(System.getProperty("java.io.tmpdir", "."), "LshellUpdate");
        Files.createDirectories(dir);
        String safeName = info.assetName() == null || info.assetName().isBlank()
                ? "Lshell-Setup-" + info.version() + ".exe" : info.assetName();
        safeName = safeName.replaceAll("[^A-Za-z0-9._-]", "_");
        final Path target = dir.resolve(safeName);
        final Path part = dir.resolve(safeName + ".part");

        HttpRequest request = HttpRequest.newBuilder(URI.create(info.assetUrl()))
                .timeout(Duration.ofMinutes(10))
                .header("User-Agent", "Lshell-Desktop/" + UpdateSupport.CURRENT_VERSION)
                .header("Accept", "application/octet-stream")
                .GET()
                .build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            throw new IOException("下载安装包失败（HTTP " + status + "）。");
        }
        long total = response.headers().firstValueAsLong("Content-Length").orElse(info.assetSize());
        MessageDigest digest = sha256();
        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(part)) {
            byte[] buffer = new byte[16 * 1024];
            long downloaded = 0;
            int lastPercent = -1;
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
                if (digest != null) {
                    digest.update(buffer, 0, read);
                }
                downloaded += read;
                if (progressPercent != null && total > 0) {
                    int percent = (int) Math.min(100, downloaded * 100 / total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        progressPercent.accept(percent);
                    }
                }
            }
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(part);
            } catch (IOException ignored) {
                // ignore cleanup failure
            }
            throw ex;
        }
        String actualHex = digest == null ? null : UpdateSupport.toHex(digest.digest());
        if (!UpdateSupport.digestMatches(info.assetDigest(), actualHex)) {
            try {
                Files.deleteIfExists(part);
            } catch (IOException ignored) {
                // ignore cleanup failure
            }
            throw new IOException("安装包校验失败（SHA-256 不匹配），已取消安装。");
        }
        try {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(part);
            } catch (IOException ignored) {
                // ignore cleanup failure
            }
            throw ex;
        }
        return target;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception ex) {
            return null;
        }
    }

    /** Launches the downloaded Inno Setup installer so the user can walk through the upgrade wizard. */
    public void launchInstaller(Path installer) throws IOException {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("win")) {
            throw new IOException("当前系统不支持自动运行 Windows 安装包。");
        }
        ProcessBuilder builder = new ProcessBuilder(installer.toAbsolutePath().toString());
        builder.directory(installer.toAbsolutePath().getParent().toFile());
        builder.inheritIO().start();
    }
}

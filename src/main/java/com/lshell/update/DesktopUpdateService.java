package com.lshell.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.common.ApiException;
import com.lshell.store.AppStore;
import com.lshell.update.UpdateSupport.UpdateInfo;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * Checks GitHub Releases for a newer Windows installer and downloads it.
 * All methods block and are meant to be called from a background thread.
 */
public class DesktopUpdateService {

    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final long SLOW_CHECK_MILLIS = 12_000;
    private static final long SLOW_MIN_BYTES = 512 * 1024;
    private static final long MAX_DOWNLOAD_MILLIS = 10 * 60 * 1000L;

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

    /**
     * Downloads the installer asset (trying GitHub directly, then mirrors on
     * slow/failed connections), verifies its SHA-256 digest and returns the
     * local file.
     */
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

        List<String> urls = UpdateSupport.downloadUrls(info.assetUrl());
        IOException lastError = null;
        boolean downloaded = false;
        for (String url : urls) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("下载已取消");
            }
            try {
                downloadFrom(url, info, part, progressPercent);
                downloaded = true;
                break;
            } catch (IOException ex) {
                lastError = ex;
                try {
                    Files.deleteIfExists(part);
                } catch (IOException ignored) {
                    // ignore cleanup failure
                }
            }
        }
        if (!downloaded) {
            throw lastError != null ? lastError : new IOException("下载安装包失败。");
        }
        String actualHex;
        try (InputStream in = Files.newInputStream(part)) {
            actualHex = UpdateSupport.sha256Hex(in);
        }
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

    private void downloadFrom(String url, UpdateInfo info, Path part, IntConsumer progressPercent) throws IOException {
        HttpURLConnection connection = null;
        boolean success = false;
        try {
            URL target = URI.create(url).toURL();
            connection = (HttpURLConnection) target.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Lshell-Desktop/" + UpdateSupport.CURRENT_VERSION);
            connection.setRequestProperty("Accept", "application/octet-stream");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("下载安装包失败（HTTP " + status + "）。");
            }
            long total = connection.getContentLengthLong();
            if (total <= 0) {
                total = info.assetSize();
            }
            long start = System.currentTimeMillis();
            try (InputStream in = connection.getInputStream(); OutputStream out = Files.newOutputStream(part)) {
                byte[] buffer = new byte[16 * 1024];
                long downloaded = 0;
                int lastPercent = -1;
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                    downloaded += read;
                    long elapsed = System.currentTimeMillis() - start;
                    if (elapsed > MAX_DOWNLOAD_MILLIS) {
                        throw new IOException("下载超时，请检查网络后重试。");
                    }
                    if (elapsed > SLOW_CHECK_MILLIS && downloaded < SLOW_MIN_BYTES) {
                        throw new IOException("下载速度过慢，正在尝试备用下载线路…");
                    }
                    if (progressPercent != null && total > 0) {
                        int percent = (int) Math.min(100, downloaded * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            progressPercent.accept(percent);
                        }
                    }
                }
            }
            success = true;
        } catch (SocketTimeoutException ex) {
            throw new IOException("下载连接超时，请检查网络后重试。");
        } catch (IllegalArgumentException ex) {
            throw new IOException("下载地址无效：" + ex.getMessage());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            if (!success) {
                try {
                    Files.deleteIfExists(part);
                } catch (IOException ignored) {
                    // ignore cleanup failure
                }
            }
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

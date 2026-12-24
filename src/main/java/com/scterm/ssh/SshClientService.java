package com.scterm.ssh;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchChangedHostKeyException;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.JSchUnknownHostKeyException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;
import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;
import com.scterm.dto.SshDtos.ExecResult;
import com.scterm.model.AuthType;
import com.scterm.service.ConnectionService.ConnectionRuntime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class SshClientService {

    private final AppProperties properties;

    public SshClientService(AppProperties properties) {
        this.properties = properties;
    }

    public SshTerminalSession open(String sessionId, ConnectionRuntime conn, int cols, int rows,
                                   Consumer<SshTerminalSession> onTerminated) {
        Path knownHostsFile = properties.getDataDir().resolve("known_hosts");
        Session session = null;
        try {
            JSch jsch = new JSch();
            configureIdentity(jsch, conn);
            session = connectSession(jsch, conn);

            ChannelShell channel = (ChannelShell) session.openChannel("shell");
            channel.setPtyType("xterm-256color", cols, rows, cols * 9, rows * 18);
            channel.setPty(true);
            channel.connect(10_000);
            return new SshTerminalSession(sessionId, conn, jsch, session, channel, cols, rows, onTerminated);
        } catch (Exception ex) {
            if (session != null) {
                try {
                    session.disconnect();
                } catch (Exception ignored) {
                    // ignore cleanup errors
                }
            }
            if (ex instanceof ApiException api) {
                throw api;
            }
            throw mapConnectError(conn, ex, knownHostsFile);
        }
    }

    private void configureIdentity(JSch jsch, ConnectionRuntime conn) throws JSchException {
        if (conn.authType() != AuthType.PRIVATE_KEY) {
            return;
        }
        String keyPath = expandHome(conn.privateKeyPath());
        if (keyPath == null || keyPath.isBlank() || !Files.isRegularFile(Paths.get(keyPath))) {
            throw ApiException.badRequest("SSH_KEY_NOT_FOUND", "私钥文件不存在：" + keyPath);
        }
        try {
            if (conn.passphrase() != null && !conn.passphrase().isEmpty()) {
                jsch.addIdentity(keyPath, conn.passphrase());
            } else {
                jsch.addIdentity(keyPath);
            }
        } catch (JSchException ex) {
            throw ApiException.badRequest("SSH_KEY_INVALID",
                    "无法加载私钥文件：" + keyPath + "。请检查文件格式或私钥口令。");
        }
    }

    private Session connectSession(JSch jsch, ConnectionRuntime conn) throws JSchException {
        jsch.setHostKeyRepository(new KnownHostsRepository(
                properties.getDataDir().resolve("known_hosts"), conn.hostKeyPolicy()));
        Session session = createSession(jsch, conn);
        try {
            session.connect(properties.getConnectTimeoutMs());
        } catch (JSchException firstFailure) {
            if (!SshAlgorithmCompatibility.isLegacyRsaHostKeyFailure(firstFailure)) {
                throw firstFailure;
            }
            session.disconnect();
            session = createSession(jsch, conn);
            SshAlgorithmCompatibility.enableLegacyRsaHostKey(session);
            session.connect(properties.getConnectTimeoutMs());
        }
        session.setServerAliveInterval(30_000);
        session.setServerAliveCountMax(3);
        return session;
    }

    private Session createSession(JSch jsch, ConnectionRuntime conn) throws JSchException {
        Session session = jsch.getSession(conn.username(), conn.host(), conn.port());
        session.setConfig("StrictHostKeyChecking", "yes");
        session.setConfig("HashKnownHosts", "no");
        session.setConfig("PreferredAuthentications",
                conn.authType() == AuthType.PASSWORD ? "password,keyboard-interactive" : "publickey");
        if (conn.password() != null) {
            session.setPassword(conn.password());
        }
        session.setUserInfo(new SessionUserInfo(conn.password(), conn.passphrase()));
        return session;
    }

    /**
     * Opens a short-lived transport for one AI command. Some network devices
     * permit only one channel per VTY or reject an exec channel beside an active
     * shell, so reusing the terminal transport is not universally reliable.
     */
    public ExecResult exec(ConnectionRuntime conn, String command, int timeoutSeconds) {
        return exec(conn, command, timeoutSeconds, null);
    }

    public ExecResult exec(ConnectionRuntime conn, String command, int timeoutSeconds, ExecListener listener) {
        Path knownHostsFile = properties.getDataDir().resolve("known_hosts");
        Session session = null;
        try {
            JSch jsch = new JSch();
            configureIdentity(jsch, conn);
            session = connectSession(jsch, conn);
            return exec(session, command, timeoutSeconds, listener);
        } catch (Exception ex) {
            if (ex instanceof ApiException api) {
                throw api;
            }
            throw mapConnectError(conn, ex, knownHostsFile);
        } finally {
            if (session != null) {
                session.disconnect();
            }
        }
    }

    public ExecResult exec(Session session, String command, int timeoutSeconds) {
        return exec(session, command, timeoutSeconds, null);
    }

    public ExecResult exec(Session session, String command, int timeoutSeconds, ExecListener listener) {
        if (session == null || !session.isConnected()) {
            throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，无法执行命令。");
        }
        long startNanos = System.nanoTime();
        int maxBytes = properties.getExecMaxOutputBytes();
        int maxChars = properties.getExecMaxOutputChars();
        ChannelExec channel = null;
        try {
            if (listener != null) {
                listener.onStart(command);
            }
            LiveMirror mirror = listener == null ? null : new LiveMirror(listener);
            channel = (ChannelExec) session.openChannel("exec");
            BoundedOutputStream stdout = new BoundedOutputStream(maxBytes, false,
                    mirror == null ? null : mirror::chunk);
            BoundedOutputStream stderr = new BoundedOutputStream(maxBytes, true,
                    mirror == null ? null : mirror::chunk);
            channel.setCommand(command);
            channel.setInputStream(null);
            channel.setOutputStream(stdout);
            channel.setErrStream(stderr);
            channel.connect(Math.min(properties.getConnectTimeoutMs(), 15_000));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(1, timeoutSeconds));
            boolean timedOut = false;
            while (!channel.isClosed()) {
                if (System.nanoTime() >= deadline) {
                    timedOut = true;
                    channel.disconnect();
                    break;
                }
                Thread.sleep(25);
            }

            stdout.finish();
            stderr.finish();
            boolean truncated = stdout.truncated() || stderr.truncated();
            int exitCode = timedOut ? -1 : channel.getExitStatus();
            String outText = normalize(stdout.asString());
            String errText = normalize(stderr.asString());
            String combined;
            if (outText.isEmpty()) {
                combined = errText;
            } else if (errText.isEmpty()) {
                combined = outText;
            } else {
                combined = outText + (outText.endsWith("\n") ? "" : "\n") + errText;
            }
            if (combined.length() > maxChars) {
                truncated = true;
                combined = combined.substring(0, maxChars) + "\n…[输出过长，已截断]";
            }
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            ExecResult result = new ExecResult(exitCode, combined, timedOut, truncated, elapsedMs);
            if (listener != null) {
                listener.onFinish(result);
            }
            return result;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw ApiException.badGateway("SSH_EXEC_INTERRUPTED", "命令执行被中断。");
        } catch (JSchException ex) {
            if (!session.isConnected()) {
                throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，无法执行命令。", ex);
            }
            throw ApiException.badGateway("SSH_EXEC_FAILED", "无法在远程服务器上执行命令：" + safeMessage(ex));
        } finally {
            if (channel != null) {
                try {
                    channel.disconnect();
                } catch (Exception ignored) {
                    // ignore
                }
            }
        }
    }

    private ApiException mapConnectError(ConnectionRuntime conn, Exception ex, Path knownHostsFile) {
        String target = conn.host() + ":" + conn.port();
        if (ex instanceof JSchUnknownHostKeyException) {
            return ApiException.badRequest("SSH_HOST_KEY_UNKNOWN",
                    "严格校验模式下该服务器的主机密钥尚未被信任：" + safeMessage(ex)
                            + "。首次连接请将主机密钥策略设置为“首次信任”，或手动将主机密钥加入 known_hosts。");
        }
        if (ex instanceof JSchChangedHostKeyException) {
            return ApiException.badRequest("SSH_HOST_KEY_CHANGED",
                    "远程主机 " + target + " 的主机密钥与已记录的不一致，可能存在中间人攻击，已终止连接。"
                            + "请确认服务器是否重装，或在 " + knownHostsFile + " 中删除旧记录后重试。");
        }
        String message = safeMessage(ex);
        String lower = message.toLowerCase(Locale.ROOT);

        if (findCause(ex, UnknownHostException.class) != null) {
            return ApiException.badGateway("SSH_UNKNOWN_HOST", "无法解析主机名 " + conn.host() + "，请检查地址拼写。");
        }
        if (findCause(ex, SocketTimeoutException.class) != null || lower.contains("timed out") || lower.contains("timeout")) {
            return ApiException.badGateway("SSH_TIMEOUT",
                    "连接 " + target + " 超时，请检查网络、防火墙或安全组设置。");
        }
        if (findCause(ex, ConnectException.class) != null || lower.contains("connection refused")) {
            return ApiException.badGateway("SSH_CONNECTION_REFUSED",
                    "无法连接到 " + target + "：连接被拒绝。请确认 SSH 服务已启动且端口正确。");
        }
        if (findCause(ex, NoRouteToHostException.class) != null || lower.contains("no route to host")) {
            return ApiException.badGateway("SSH_NO_ROUTE", "无法路由到主机 " + conn.host() + "，请检查网络设置。");
        }
        if (lower.contains("auth fail") || lower.contains("auth cancel") || lower.contains("userauth")
                || lower.contains("authentication") || lower.contains("auth method")) {
            return ApiException.badGateway("SSH_AUTH_FAILED",
                    "SSH 认证失败（用户 " + conn.username() + "@" + conn.host() + ":" + conn.port()
                            + "），请检查用户名、密码或私钥/口令是否正确。若用户名与远程账号不一致，请编辑连接修改用户名。");
        }
        if (lower.contains("invalid privatekey") || lower.contains("privatekey") || lower.contains("passphrase")
                || lower.contains("key is encrypted")) {
            return ApiException.badGateway("SSH_KEY_INVALID",
                    "无法使用私钥认证，请检查私钥格式、文件权限以及私钥口令是否正确。");
        }
        return ApiException.badGateway("SSH_CONNECT_FAILED", "SSH 连接失败：" + target + "，" + message);
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').stripTrailing();
    }

    private static String safeMessage(Throwable ex) {
        Throwable current = ex;
        String result = null;
        while (current != null) {
            if (current.getMessage() != null && !current.getMessage().isBlank()) {
                result = current.getMessage();
                break;
            }
            current = current.getCause();
        }
        if (result == null) {
            result = ex.getClass().getSimpleName();
        }
        result = result.replaceAll("\\s+", " ").trim();
        return result.length() > 300 ? result.substring(0, 300) : result;
    }

    private static <T extends Throwable> T findCause(Throwable ex, Class<T> type) {
        Throwable current = ex;
        while (current != null) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            current = current.getCause();
        }
        return null;
    }

    static String expandHome(String raw) {
        if (raw == null) {
            return null;
        }
        String p = raw.trim();
        String home = System.getProperty("user.home");
        if (p.equals("~")) {
            return home;
        }
        if (p.startsWith("~/") || p.startsWith("~\\")) {
            return Paths.get(home, p.substring(2)).toString();
        }
        return p;
    }

    private static final class SessionUserInfo implements UserInfo, UIKeyboardInteractive {
        private final String password;
        private final String passphrase;

        private SessionUserInfo(String password, String passphrase) {
            this.password = password;
            this.passphrase = passphrase;
        }

        @Override
        public String getPassphrase() {
            return passphrase;
        }

        @Override
        public String getPassword() {
            return password;
        }

        @Override
        public boolean promptPassword(String message) {
            return password != null;
        }

        @Override
        public boolean promptPassphrase(String message) {
            return passphrase != null;
        }

        @Override
        public boolean promptYesNo(String message) {
            return false;
        }

        @Override
        public void showMessage(String message) {
            // Non-interactive host: messages are surfaced through exceptions.
        }

        @Override
        public String[] promptKeyboardInteractive(String destination, String name, String instruction,
                                                  String[] prompt, boolean[] echo) {
            String[] answers = new String[prompt.length];
            for (int i = 0; i < prompt.length; i++) {
                answers[i] = password == null ? "" : password;
            }
            return answers;
        }
    }

    private static final class LiveMirror {
        private static final int MAX_CHARS = 20_000;

        private final ExecListener listener;
        private int chars;
        private boolean truncationNotified;

        private LiveMirror(ExecListener listener) {
            this.listener = listener;
        }

        private synchronized void chunk(String text, boolean stderr) {
            if (text == null || text.isEmpty() || truncationNotified) {
                return;
            }
            int remaining = MAX_CHARS - chars;
            if (remaining <= 0) {
                notifyTruncated();
                return;
            }
            if (text.length() <= remaining) {
                chars += text.length();
                listener.onOutput(text, stderr);
            } else {
                listener.onOutput(text.substring(0, remaining), stderr);
                chars = MAX_CHARS;
                notifyTruncated();
            }
        }

        private void notifyTruncated() {
            truncationNotified = true;
            listener.onOutput("\n…[Console 镜像输出过长，后续内容仅在 AI 结果中保留]\n", true);
        }
    }

    private static final class BoundedOutputStream extends OutputStream {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final Utf8Chunks utf8 = new Utf8Chunks();
        private final int limit;
        private final BiConsumer<String, Boolean> chunkConsumer;
        private final boolean stderr;
        private boolean truncated;

        private BoundedOutputStream(int limit, boolean stderr, BiConsumer<String, Boolean> chunkConsumer) {
            this.limit = Math.max(1024, limit);
            this.stderr = stderr;
            this.chunkConsumer = chunkConsumer;
        }

        @Override
        public synchronized void write(int b) {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            if (len <= 0) {
                return;
            }
            int remaining = limit - buffer.size();
            if (remaining > 0) {
                buffer.write(b, off, Math.min(len, remaining));
            }
            if (len > remaining) {
                truncated = true;
            }
            if (chunkConsumer != null) {
                String chunk = utf8.decode(b, off, len, false);
                if (!chunk.isEmpty()) {
                    chunkConsumer.accept(chunk, stderr);
                }
            }
        }

        private synchronized void finish() {
            if (chunkConsumer != null) {
                String chunk = utf8.decode(new byte[0], 0, 0, true);
                if (!chunk.isEmpty()) {
                    chunkConsumer.accept(chunk, stderr);
                }
            }
        }

        private synchronized boolean truncated() {
            return truncated;
        }

        private synchronized String asString() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}

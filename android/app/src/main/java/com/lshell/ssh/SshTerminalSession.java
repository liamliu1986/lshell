package com.lshell.ssh;

import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.lshell.common.ApiException;
import com.lshell.dto.SshDtos.ExecResult;
import com.lshell.dto.SshDtos.SessionInfo;
import com.lshell.service.ConnectionService.ConnectionRuntime;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Android counterpart of the desktop interactive SSH shell. A dedicated reader
 * thread pumps output to a sink (forwarded to xterm.js in the WebView), while
 * approved AI commands run through {@link ShellCommandCapture} in the same
 * interactive shell so the execution is visible in the terminal.
 */
public class SshTerminalSession {

    private final String id;
    private final ConnectionRuntime connectionRuntime;
    private final String connectionId;
    private final String name;
    private final String host;
    private final int port;
    private final String username;
    private final JSch jsch;
    private final Session ssh;
    private final ChannelShell channel;
    private final InputStream rawInput;
    private final OutputStream rawOutput;
    private final InputStreamReader reader;
    private final Consumer<String> outputConsumer;
    private final Runnable closeListener;
    private final Consumer<SshTerminalSession> onTerminated;
    private final CountDownLatch closed = new CountDownLatch(1);
    private final AtomicBoolean finishStarted = new AtomicBoolean(false);
    private final Object writeLock = new Object();
    private final Object execLock = new Object();
    private volatile ShellCommandCapture activeCapture;
    private final Thread readerThread;

    private volatile boolean connected = true;
    private volatile int exitStatus = -1;
    private volatile int cols;
    private volatile int rows;

    public SshTerminalSession(String id, ConnectionRuntime conn, JSch jsch, Session ssh, ChannelShell channel,
                              int cols, int rows, Consumer<String> outputConsumer, Runnable closeListener,
                              Consumer<SshTerminalSession> onTerminated) throws IOException {
        this.id = id;
        this.connectionRuntime = conn;
        this.connectionId = conn.id();
        this.name = conn.name();
        this.host = conn.host();
        this.port = conn.port();
        this.username = conn.username();
        this.jsch = jsch;
        this.ssh = ssh;
        this.channel = channel;
        this.cols = cols;
        this.rows = rows;
        this.outputConsumer = outputConsumer;
        this.closeListener = closeListener;
        this.onTerminated = onTerminated;
        this.rawInput = channel.getInputStream();
        this.rawOutput = channel.getOutputStream();
        this.reader = new InputStreamReader(rawInput, StandardCharsets.UTF_8);
        this.readerThread = new Thread(this::readLoop, "lshell-ssh-reader-" + id.substring(0, Math.min(8, id.length())));
        this.readerThread.setDaemon(true);
        this.readerThread.start();
    }

    public String id() {
        return id;
    }

    public String connectionId() {
        return connectionId;
    }

    public ConnectionRuntime connectionRuntime() {
        return connectionRuntime;
    }

    public Session sshSession() {
        return ssh;
    }

    public boolean isTerminated() {
        return !connected;
    }

    public boolean isConnected() {
        return connected && channel.isConnected() && ssh.isConnected();
    }

    public SessionInfo info() {
        return new SessionInfo(id, connectionId, name, host, port, username, connected ? "connected" : "closed");
    }

    private void readLoop() {
        char[] buf = new char[4096];
        char[] filtered = new char[4096];
        try {
            while (connected) {
                int count = reader.read(buf, 0, buf.length);
                if (count < 0) {
                    break;
                }
                ShellCommandCapture capture = activeCapture;
                if (capture == null) {
                    emit(buf, 0, count);
                } else {
                    capture.accept(buf, 0, count);
                    int n;
                    while ((n = capture.drain(filtered, 0, filtered.length)) > 0) {
                        emit(filtered, 0, n);
                    }
                }
            }
        } catch (IOException ignored) {
            // connection closed / read interrupted
        } finally {
            finish();
        }
    }

    private void emit(char[] buf, int off, int len) {
        try {
            outputConsumer.accept(new String(buf, off, len));
        } catch (Exception ignored) {
            // listener failures must not kill the reader thread
        }
    }

    /** Writes raw terminal input (keystrokes / pasted text) to the shell. */
    public void writeRaw(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        try {
            write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，无法发送输入。", ex);
        }
    }

    /** Sends a command line to the interactive shell, as if typed at the prompt. */
    public void sendCommand(String command) {
        try {
            write((command + "\r").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，无法发送命令。", ex);
        }
    }

    public ExecResult execInShell(String command, int timeoutSeconds, int maxOutputChars) {
        if (!isConnected()) {
            throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，无法执行命令。");
        }
        ShellCommandCapture capture = new ShellCommandCapture(command, maxOutputChars);
        synchronized (execLock) {
            if (activeCapture != null) {
                throw ApiException.conflict("SSH_COMMAND_RUNNING", "当前终端有命令正在执行，请等待其完成后再试。");
            }
            activeCapture = capture;
        }
        long startNanos = System.nanoTime();
        boolean timedOut = false;
        try {
            write(capture.wireInput().getBytes(StandardCharsets.UTF_8));
            long timeoutMs = Math.max(1, timeoutSeconds) * 1000L;
            boolean finished = capture.awaitDone(timeoutMs);
            if (!finished && !capture.isAborted()) {
                timedOut = true;
                try {
                    write(new byte[]{3});
                } catch (IOException ignored) {
                    // session may have closed while timed out
                }
                capture.awaitDone(1500);
            }
            if (capture.isAborted() || !connected) {
                throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，命令未执行完成。");
            }
            synchronized (execLock) {
                if (activeCapture == capture) {
                    activeCapture = null;
                }
            }
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            return capture.toResult(timedOut, elapsedMs);
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException ex) {
            throw ApiException.conflict("SSH_SESSION_CLOSED", "SSH 会话已断开，无法执行命令。", ex);
        } finally {
            synchronized (execLock) {
                if (activeCapture == capture) {
                    activeCapture = null;
                }
            }
        }
    }

    private void write(byte[] bytes) throws IOException {
        if (!connected || bytes == null) {
            throw new IOException("SSH 会话已断开。");
        }
        synchronized (writeLock) {
            rawOutput.write(bytes);
            rawOutput.flush();
        }
    }

    public void resize(int nextCols, int nextRows) {
        int safeCols = clamp(nextCols, 20, 500);
        int safeRows = clamp(nextRows, 5, 300);
        cols = safeCols;
        rows = safeRows;
        if (!connected) {
            return;
        }
        try {
            channel.setPtySize(safeCols, safeRows, safeCols * 9, safeRows * 18);
        } catch (Exception ignored) {
            // best-effort
        }
    }

    public String getName() {
        return name + " (" + username + "@" + host + ":" + port + ")";
    }

    public void close() {
        finish();
    }

    public boolean awaitClosed(long millis) throws InterruptedException {
        return closed.await(millis, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private void finish() {
        if (!finishStarted.compareAndSet(false, true)) {
            return;
        }
        connected = false;
        ShellCommandCapture capture = activeCapture;
        if (capture != null) {
            capture.abort();
        }
        try {
            exitStatus = channel.getExitStatus();
        } catch (Exception ignored) {
            // keep -1
        }
        try {
            channel.disconnect();
        } catch (Exception ignored) {
            // ignore
        }
        try {
            ssh.disconnect();
        } catch (Exception ignored) {
            // ignore
        }
        closeQuietly(reader);
        closeQuietly(rawInput);
        closeQuietly(rawOutput);
        closed.countDown();
        if (closeListener != null) {
            try {
                closeListener.run();
            } catch (Exception ignored) {
                // ignore
            }
        }
        if (onTerminated != null) {
            try {
                onTerminated.accept(this);
            } catch (Exception ignored) {
                // ignore
            }
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // ignore
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}

package com.scterm.ssh;

import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.TtyConnector;
import com.scterm.common.ApiException;
import com.scterm.dto.SshDtos.ExecResult;
import com.scterm.dto.SshDtos.SessionInfo;
import com.scterm.service.ConnectionService.ConnectionRuntime;
import com.scterm.terminal.TerminalCwdParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * A live interactive SSH shell, exposed directly to JediTerm as a
 * {@link TtyConnector}. JediTerm's emulator thread blocks in {@link #read}, so
 * output flows straight from the SSH channel into the terminal buffer without
 * an intermediate WebSocket or server process.
 */
public class SshTerminalSession implements TtyConnector {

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
    private final Consumer<SshTerminalSession> onTerminated;
    private final List<Runnable> closeListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<String>> cwdListeners = new CopyOnWriteArrayList<>();
    private final TerminalCwdParser cwdParser = new TerminalCwdParser();
    private final CountDownLatch closed = new CountDownLatch(1);
    private final AtomicBoolean finishStarted = new AtomicBoolean(false);
    private final Object writeLock = new Object();
    private final Object execLock = new Object();
    private volatile ShellCommandCapture activeCapture;

    private volatile boolean connected = true;
    private volatile int exitStatus = -1;
    private volatile int cols;
    private volatile int rows;

    public SshTerminalSession(String id, ConnectionRuntime conn, JSch jsch, Session ssh, ChannelShell channel,
                              int cols, int rows, Consumer<SshTerminalSession> onTerminated) throws IOException {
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
        this.onTerminated = onTerminated;
        this.rawInput = channel.getInputStream();
        this.rawOutput = channel.getOutputStream();
        this.reader = new InputStreamReader(rawInput, StandardCharsets.UTF_8);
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

    public SessionInfo info() {
        return new SessionInfo(id, connectionId, name, host, port, username, connected ? "connected" : "closed");
    }

    /** Called once when the session closes, on whatever thread detected it. */
    public void addCloseListener(Runnable listener) {
        if (listener == null) {
            return;
        }
        if (!connected) {
            listener.run();
            return;
        }
        closeListeners.add(listener);
        if (!connected && closeListeners.remove(listener)) {
            // Lost a race with finish(); the listener was not invoked yet.
            listener.run();
        }
    }

    /** Returns the latest OSC 7 reported shell directory, or {@code null} when unknown. */
    public String currentWorkingDirectory() {
        return cwdParser.currentDirectory();
    }

    /** Registers a callback invoked when the remote shell reports a changed directory. */
    public void addCwdListener(Consumer<String> listener) {
        if (listener != null) {
            cwdListeners.add(listener);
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

    /**
     * Runs a command directly inside this interactive shell so the user can see
     * the command and its live output in the terminal tab, while still capturing
     * the output and exit status for the AI tool result.
     */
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
            write(capture.wireInput());
            long timeoutMs = Math.max(1, timeoutSeconds) * 1000L;
            boolean finished = capture.awaitDone(timeoutMs);
            if (!finished && !capture.isAborted()) {
                timedOut = true;
                // Interrupt the foreground command; the sentinel line buffered after
                // it will then run and let the capture finish cleanly.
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

    // ---- TtyConnector ----

    @Override
    public int read(char[] cbuf, int offset, int length) throws IOException {
        try {
            while (true) {
                int count = reader.read(cbuf, offset, length);
                if (count < 0) {
                    finish();
                    return count;
                }
                String changedCwd = cwdParser.accept(cbuf, offset, count);
                if (changedCwd != null) {
                    for (Consumer<String> listener : cwdListeners) {
                        try {
                            listener.accept(changedCwd);
                        } catch (RuntimeException ignored) {
                            // 目录监听只用于 UI 提示，不能影响终端读取线程。
                        }
                    }
                }
                ShellCommandCapture capture = activeCapture;
                if (capture == null) {
                    return count;
                }
                capture.accept(cbuf, offset, count);
                int drained = capture.drain(cbuf, offset, length);
                if (drained > 0) {
                    return drained;
                }
                // Everything read so far was a hidden sentinel / held prefix: keep reading.
            }
        } catch (IOException ex) {
            finish();
            throw ex;
        }
    }

    @Override
    public void write(byte[] bytes) throws IOException {
        if (!connected || bytes == null) {
            throw new IOException("SSH 会话已断开。");
        }
        synchronized (writeLock) {
            rawOutput.write(bytes);
            rawOutput.flush();
        }
    }

    @Override
    public void write(String string) throws IOException {
        if (string == null) {
            return;
        }
        write(string.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public boolean isConnected() {
        return connected && channel.isConnected() && ssh.isConnected();
    }

    @Override
    public void resize(TermSize termSize) {
        if (termSize == null) {
            return;
        }
        int nextCols = clamp(termSize.getColumns(), 20, 500);
        int nextRows = clamp(termSize.getRows(), 5, 300);
        cols = nextCols;
        rows = nextRows;
        if (!connected) {
            return;
        }
        try {
            channel.setPtySize(nextCols, nextRows, nextCols * 9, nextRows * 18);
        } catch (Exception ignored) {
            // Resize is best-effort; the session may have just disconnected.
        }
    }

    @Override
    public int waitFor() throws InterruptedException {
        closed.await();
        return exitStatus;
    }

    @Override
    public boolean ready() throws IOException {
        return reader.ready();
    }

    @Override
    public String getName() {
        return name + " (" + username + "@" + host + ":" + port + ")";
    }

    @Override
    public void close() {
        finish();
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
        for (Runnable listener : closeListeners) {
            try {
                listener.run();
            } catch (Exception ignored) {
                // listener failures must never break cleanup
            }
        }
        closeListeners.clear();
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

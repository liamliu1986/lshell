package com.scterm.ssh;

import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;
import com.scterm.dto.SshDtos.ExecResult;
import com.scterm.dto.SshDtos.SessionInfo;
import com.scterm.service.ConnectionService;
import com.scterm.service.ConnectionService.ConnectionRuntime;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns live interactive SSH sessions in the Android process and exposes
 * session/exec operations compatible with the shared AI service layer.
 */
public class TerminalSessionManager {

    /** Callbacks used by the WebView bridge to stream terminal output to xterm.js. */
    public interface SessionListener {
        void onOutput(String sessionId, String text);

        void onClosed(String sessionId);
    }

    private final ConnectionService connections;
    private final SshClientService sshClient;
    private final AppProperties properties;
    private final Map<String, SshTerminalSession> sessions = new ConcurrentHashMap<>();

    public TerminalSessionManager(ConnectionService connections, SshClientService sshClient, AppProperties properties) {
        this.connections = connections;
        this.sshClient = sshClient;
        this.properties = properties;
    }

    public SshTerminalSession openSession(String connectionId, int cols, int rows, SessionListener listener) {
        ConnectionRuntime connection = connections.runtime(connectionId);
        int safeCols = Math.max(20, Math.min(500, cols));
        int safeRows = Math.max(5, Math.min(300, rows));
        String id = UUID.randomUUID().toString();
        SshTerminalSession session = sshClient.open(id, connection, safeCols, safeRows,
                text -> {
                    if (listener != null) {
                        listener.onOutput(id, text);
                    }
                },
                () -> {
                    if (listener != null) {
                        listener.onClosed(id);
                    }
                },
                this::onSessionTerminated);
        sessions.put(id, session);
        try {
            connections.markConnected(connection.id());
        } catch (RuntimeException ex) {
            sessions.remove(id, session);
            session.close();
            throw ex;
        }
        return session;
    }

    public List<SessionInfo> listSessions() {
        return sessions.values().stream().map(SshTerminalSession::info).toList();
    }

    public SessionInfo sessionInfo(String sessionId) {
        return require(sessionId).info();
    }

    public boolean hasSession(String sessionId) {
        SshTerminalSession session = sessionId == null ? null : sessions.get(sessionId);
        return session != null && !session.isTerminated();
    }

    public ExecResult exec(String sessionId, String command, Integer timeoutSeconds) {
        if (command == null || command.isBlank()) {
            throw ApiException.badRequest("SSH_COMMAND_REQUIRED", "命令不能为空。");
        }
        if (command.length() > 8000) {
            throw ApiException.badRequest("SSH_COMMAND_TOO_LONG", "命令过长。");
        }
        SshTerminalSession session = require(sessionId);
        ConnectionRuntime connection = session.connectionRuntime();
        int timeout = resolveTimeoutSeconds(timeoutSeconds, properties.getExecDefaultTimeoutSeconds());
        return sshClient.exec(connection, command, timeout);
    }

    static int resolveTimeoutSeconds(Integer requestedSeconds, int defaultSeconds) {
        int base = requestedSeconds == null ? defaultSeconds : requestedSeconds;
        return Math.max(1, Math.min(300, base));
    }

    public void closeSession(String sessionId) {
        if (sessionId == null) {
            return;
        }
        SshTerminalSession session = sessions.remove(sessionId);
        if (session != null) {
            session.close();
        }
    }

    public SshTerminalSession require(String sessionId) {
        SshTerminalSession session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null || session.isTerminated()) {
            throw ApiException.notFound("SSH_SESSION_NOT_FOUND", "SSH 会话不存在或已断开，请重新连接。");
        }
        return session;
    }

    private void onSessionTerminated(SshTerminalSession session) {
        sessions.remove(session.id(), session);
    }

    public void shutdownAll() {
        for (SshTerminalSession session : List.copyOf(sessions.values())) {
            try {
                session.close();
            } catch (Exception ignored) {
                // best effort during shutdown
            }
        }
        sessions.clear();
    }
}

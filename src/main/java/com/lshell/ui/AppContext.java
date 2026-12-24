package com.lshell.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.ai.AiClientRegistry;
import com.lshell.ai.AiService;
import com.lshell.ai.AnthropicClient;
import com.lshell.ai.OpenAiCompatibleClient;
import com.lshell.audit.AuditService;
import com.lshell.config.AppProperties;
import com.lshell.security.SecretCipher;
import com.lshell.service.ConnectionService;
import com.lshell.service.ProviderService;
import com.lshell.ssh.SshClientService;
import com.lshell.ssh.TerminalSessionManager;
import com.lshell.store.AppStore;

import java.util.List;

/**
 * Manual dependency wiring for the desktop client. No container, no web
 * server: every service lives in the same JVM as the Swing UI.
 */
public final class AppContext {

    public final AppProperties properties;
    public final ObjectMapper mapper;
    public final AppStore store;
    public final SecretCipher cipher;
    public final ConnectionService connections;
    public final ProviderService providers;
    public final AiService ai;
    public final TerminalSessionManager sessions;
    public final AuditService audit;

    private AppContext(AppProperties properties, ObjectMapper mapper, AppStore store, SecretCipher cipher,
                       ConnectionService connections, ProviderService providers, AiService ai,
                       TerminalSessionManager sessions, AuditService audit) {
        this.properties = properties;
        this.mapper = mapper;
        this.store = store;
        this.cipher = cipher;
        this.connections = connections;
        this.providers = providers;
        this.ai = ai;
        this.sessions = sessions;
        this.audit = audit;
    }

    public static AppContext create() {
        AppProperties properties = AppProperties.load();
        ObjectMapper mapper = AppStore.createMapper();
        AppStore store = new AppStore(properties, mapper);
        SecretCipher cipher = new SecretCipher(properties);
        AiClientRegistry clients = new AiClientRegistry(List.of(
                new OpenAiCompatibleClient(mapper),
                new AnthropicClient(mapper)
        ));
        ProviderService providers = new ProviderService(store, cipher, clients);
        ConnectionService connections = new ConnectionService(store, cipher);
        SshClientService sshClient = new SshClientService(properties);
        TerminalSessionManager sessions = new TerminalSessionManager(connections, sshClient, properties);
        AiService ai = new AiService(store, providers, clients, sessions);
        AuditService audit = new AuditService(properties.getDataDir(), mapper);
        return new AppContext(properties, mapper, store, cipher, connections, providers, ai, sessions, audit);
    }

    public void shutdown() {
        sessions.shutdownAll();
        audit.shutdown();
    }
}

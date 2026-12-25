package com.scterm.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scterm.ai.AiClientRegistry;
import com.scterm.ai.AiService;
import com.scterm.ai.AnthropicClient;
import com.scterm.ai.OpenAiCompatibleClient;
import com.scterm.audit.AuditService;
import com.scterm.config.AppProperties;
import com.scterm.security.SecretCipher;
import com.scterm.service.ConnectionService;
import com.scterm.service.ProviderService;
import com.scterm.ssh.SshClientService;
import com.scterm.ssh.TerminalSessionManager;
import com.scterm.store.AppStore;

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
        AiService ai = new AiService(store, providers, clients, sessions,
                properties.getAiMaxToolRounds());
        AuditService audit = new AuditService(properties.getDataDir(), mapper);
        return new AppContext(properties, mapper, store, cipher, connections, providers, ai, sessions, audit);
    }

    public void shutdown() {
        sessions.shutdownAll();
        audit.shutdown();
    }
}

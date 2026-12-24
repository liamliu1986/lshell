package com.scterm.model;

public class ConnectionProfile {

    private String id;
    private String name;
    private String host;
    private int port = 22;
    private String username;
    private AuthType authType = AuthType.PASSWORD;
    /** AES-GCM encrypted secret. */
    private String password;
    private String privateKeyPath;
    /** AES-GCM encrypted secret. */
    private String passphrase;
    private HostKeyPolicy hostKeyPolicy = HostKeyPolicy.ACCEPT_NEW;
    private String group = "默认";
    private String description;
    /** Optional per-host AI operating rules, never trusted as authorization. */
    private String aiRules;
    private String createdAt;
    private String updatedAt;
    private String lastConnectedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public AuthType getAuthType() {
        return authType;
    }

    public void setAuthType(AuthType authType) {
        this.authType = authType;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getPrivateKeyPath() {
        return privateKeyPath;
    }

    public void setPrivateKeyPath(String privateKeyPath) {
        this.privateKeyPath = privateKeyPath;
    }

    public String getPassphrase() {
        return passphrase;
    }

    public void setPassphrase(String passphrase) {
        this.passphrase = passphrase;
    }

    public HostKeyPolicy getHostKeyPolicy() {
        return hostKeyPolicy;
    }

    public void setHostKeyPolicy(HostKeyPolicy hostKeyPolicy) {
        this.hostKeyPolicy = hostKeyPolicy;
    }

    public String getGroup() {
        return group;
    }

    public void setGroup(String group) {
        this.group = group;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getAiRules() {
        return aiRules;
    }

    public void setAiRules(String aiRules) {
        this.aiRules = aiRules;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }

    public String getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getLastConnectedAt() {
        return lastConnectedAt;
    }

    public void setLastConnectedAt(String lastConnectedAt) {
        this.lastConnectedAt = lastConnectedAt;
    }
}

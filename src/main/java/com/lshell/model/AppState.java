package com.lshell.model;

import java.util.ArrayList;
import java.util.List;

public class AppState {

    private int version = 1;
    private List<ConnectionProfile> connections = new ArrayList<>();
    private List<String> folders = new ArrayList<>();
    private List<ProviderConfig> providers = new ArrayList<>();
    private AiRouting routing = new AiRouting();

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public List<ConnectionProfile> getConnections() {
        return connections;
    }

    public void setConnections(List<ConnectionProfile> connections) {
        this.connections = connections == null ? new ArrayList<>() : connections;
    }

    /** Explicit connection directory paths (e.g. "生产环境/电商/Web"); root is implicit. */
    public List<String> getFolders() {
        return folders;
    }

    public void setFolders(List<String> folders) {
        this.folders = folders == null ? new ArrayList<>() : folders;
    }

    public List<ProviderConfig> getProviders() {
        return providers;
    }

    public void setProviders(List<ProviderConfig> providers) {
        this.providers = providers == null ? new ArrayList<>() : providers;
    }

    public AiRouting getRouting() {
        return routing;
    }

    public void setRouting(AiRouting routing) {
        this.routing = routing == null ? new AiRouting() : routing;
    }
}

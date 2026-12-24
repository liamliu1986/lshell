package com.scterm.model;

public enum HostKeyPolicy {
    /** Trust and persist the host key the first time this host is seen. */
    ACCEPT_NEW,
    /** Refuse hosts that are not already present in Scterm's known_hosts file. */
    STRICT
}

package com.lshell.dto;

import com.lshell.model.AuthType;
import com.lshell.model.HostKeyPolicy;

import java.util.List;

public final class ConnectionDtos {

    private ConnectionDtos() {
    }

    /**
     * Secret fields follow the update contract: {@code null} preserves the
     * stored secret, an empty string clears it, a non-empty value replaces it.
     */
    public record ConnectionRequest(
            String name,
            String host,
            Integer port,
            String username,
            AuthType authType,
            String password,
            String privateKeyPath,
            String passphrase,
            HostKeyPolicy hostKeyPolicy,
            String group,
            String description
    ) {
    }

    public record ConnectionDto(
            String id,
            String name,
            String host,
            int port,
            String username,
            AuthType authType,
            boolean hasPassword,
            String privateKeyPath,
            boolean hasPassphrase,
            HostKeyPolicy hostKeyPolicy,
            String group,
            String description,
            String createdAt,
            String updatedAt,
            String lastConnectedAt
    ) {
    }

    public record ImportResult(
            int imported,
            int skipped,
            List<String> importedNames,
            String sshConfigPath
    ) {
    }
}

package com.lshell.dto;

public final class SshDtos {

    private SshDtos() {
    }

    public record SessionInfo(
            String id,
            String connectionId,
            String name,
            String host,
            int port,
            String username,
            String status
    ) {
        public boolean connected() {
            return "connected".equals(status);
        }
    }

    public record ExecResult(
            int exitCode,
            String output,
            boolean timedOut,
            boolean truncated,
            long durationMs
    ) {
    }
}

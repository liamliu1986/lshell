package com.scterm.dto;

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
        /** Network devices and some SSH servers close exec channels without an exit status. */
        public static final int EXIT_CODE_UNKNOWN = -1;

        public boolean exitCodeKnown() {
            return exitCode != EXIT_CODE_UNKNOWN;
        }
    }
}

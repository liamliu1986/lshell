package com.lshell.ssh;

import com.jcraft.jsch.Session;

import java.util.Locale;

/** Compatibility switches for legacy embedded SSH servers. */
public final class SshAlgorithmCompatibility {

    private SshAlgorithmCompatibility() {
    }

    /**
     * H3C Comware 7 and some older devices only offer the SHA-1 RSA host-key
     * algorithm. Do not use this as a general negotiation fallback: callers must
     * first observe an exact server_host_key / ssh-rsa negotiation failure.
     */
    public static boolean isLegacyRsaHostKeyFailure(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT).replace(" ", "");
                if (lower.contains("algorithmname=\"server_host_key\"")
                        && lower.contains("serverproposal=\"ssh-rsa\"")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    public static void enableLegacyRsaHostKey(Session session) {
        String current = session.getConfig("server_host_key");
        if (current == null || current.isBlank()) {
            session.setConfig("server_host_key", "ssh-rsa");
        } else if (!current.contains("ssh-rsa")) {
            session.setConfig("server_host_key", current + ",ssh-rsa");
        }
    }
}

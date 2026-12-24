package com.scterm.ssh;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshAlgorithmCompatibilityTest {

    @Test
    void recognizesOnlyLegacyRsaHostKeyNegotiationFailure() {
        JSchException exact = new JSchException("Algorithm negotiation fail: algorithmName=\"server_host_key\" "
                + "jschProposal=\"ssh-ed25519,rsa-sha2-512\" serverProposal=\"ssh-rsa\"");
        assertTrue(SshAlgorithmCompatibility.isLegacyRsaHostKeyFailure(exact));
        assertTrue(SshAlgorithmCompatibility.isLegacyRsaHostKeyFailure(new RuntimeException(exact)));

        assertFalse(SshAlgorithmCompatibility.isLegacyRsaHostKeyFailure(
                new JSchException("Auth fail")));
        assertFalse(SshAlgorithmCompatibility.isLegacyRsaHostKeyFailure(
                new JSchException("algorithmName=\"kex\" serverProposal=\"diffie-hellman-group14-sha1\"")));
        assertFalse(SshAlgorithmCompatibility.isLegacyRsaHostKeyFailure(
                new JSchException("algorithmName=\"server_host_key\" serverProposal=\"ssh-ed25519\"")));
    }

    @Test
    void appendsLegacyAlgorithmOnce() throws Exception {
        Session session = new JSch().getSession("user", "127.0.0.1", 22);
        String original = session.getConfig("server_host_key");
        SshAlgorithmCompatibility.enableLegacyRsaHostKey(session);
        SshAlgorithmCompatibility.enableLegacyRsaHostKey(session);
        String enabled = session.getConfig("server_host_key");
        assertTrue(enabled.startsWith(original));
        assertTrue(enabled.endsWith(",ssh-rsa"));
        assertFalse(enabled.endsWith(",ssh-rsa,ssh-rsa"));
    }
}

package com.scterm.ssh;

import com.jcraft.jsch.HostKeyRepository;
import com.scterm.model.HostKeyPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnownHostsRepositoryTest {

    private static byte[] writeString(DataOutputStream out, String value) throws Exception {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
        return bytes;
    }

    private static void writeMpInt(DataOutputStream out, BigInteger value) throws Exception {
        byte[] bytes = value.toByteArray();
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    /** Builds an SSH wire-format public key blob: string type, mpint e, mpint n. */
    private static byte[] sshRsaBlob(BigInteger modulus) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buffer);
        writeString(out, "ssh-rsa");
        writeMpInt(out, BigInteger.valueOf(65537));
        writeMpInt(out, modulus);
        return buffer.toByteArray();
    }

    @Test
    void acceptNewPersistsUnknownHostAndThenAcceptsIt(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("known_hosts");
        KnownHostsRepository repo = new KnownHostsRepository(file, HostKeyPolicy.ACCEPT_NEW);
        byte[] blob = sshRsaBlob(new BigInteger("123456789012345678901234567890123456789"));

        assertEquals(HostKeyRepository.OK, repo.check("10.0.0.5", blob));
        assertTrue(Files.isRegularFile(file));
        String content = Files.readString(file);
        assertTrue(content.startsWith("10.0.0.5 ssh-rsa "));
        assertTrue(content.endsWith("\n"));

        // A fresh repository instance (new app run) must also accept the pinned key.
        KnownHostsRepository reopened = new KnownHostsRepository(file, HostKeyPolicy.ACCEPT_NEW);
        assertEquals(HostKeyRepository.OK, reopened.check("10.0.0.5", blob));
        assertEquals(1, Files.readAllLines(file).size());
    }

    @Test
    void strictModeDoesNotPersistUnknownHost(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("known_hosts");
        KnownHostsRepository repo = new KnownHostsRepository(file, HostKeyPolicy.STRICT);
        byte[] blob = sshRsaBlob(BigInteger.valueOf(99991));

        assertEquals(HostKeyRepository.NOT_INCLUDED, repo.check("strict.example.com", blob));
        assertFalse(Files.exists(file));
    }

    @Test
    void changedKeyIsRejectedEvenInAcceptNewMode(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("known_hosts");
        KnownHostsRepository repo = new KnownHostsRepository(file, HostKeyPolicy.ACCEPT_NEW);
        byte[] original = sshRsaBlob(BigInteger.valueOf(111111));
        byte[] changed = sshRsaBlob(BigInteger.valueOf(222222));
        assertEquals(HostKeyRepository.OK, repo.check("host.test", original));
        assertEquals(HostKeyRepository.CHANGED, repo.check("host.test", changed));
        // The pinned key is untouched.
        assertEquals(HostKeyRepository.OK, repo.check("host.test", original));

        KnownHostsRepository strict = new KnownHostsRepository(file, HostKeyPolicy.STRICT);
        assertEquals(HostKeyRepository.CHANGED, strict.check("host.test", changed));
    }

    @Test
    void supportsBracketedHostPortEntriesAndRemoval(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("known_hosts");
        KnownHostsRepository repo = new KnownHostsRepository(file, HostKeyPolicy.ACCEPT_NEW);
        byte[] blob = sshRsaBlob(BigInteger.valueOf(424242));
        assertEquals(HostKeyRepository.OK, repo.check("[10.0.0.9]:2222", blob));
        assertEquals(1, repo.getHostKey().length);
        assertEquals("[10.0.0.9]:2222", repo.getHostKey("[10.0.0.9]:2222", null)[0].getHost());

        repo.remove("[10.0.0.9]:2222", "ssh-rsa");
        assertTrue(repo.getHostKey().length == 0);
        assertTrue(Files.readString(file).isBlank());
    }
}

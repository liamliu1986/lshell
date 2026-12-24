package com.scterm.ssh;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.UserInfo;
import com.scterm.common.FileIo;
import com.scterm.model.HostKeyPolicy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Per-workspace known_hosts store. JSch invokes {@link #check(String, byte[])}
 * with the host spec already formatted the OpenSSH way ({@code host} or
 * {@code [host]:port}).
 *
 * <p>Policy handling happens inside {@code check}: in ACCEPT_NEW mode a new
 * host key is persisted immediately and accepted; a changed key is always
 * reported as CHANGED. In STRICT mode unknown hosts are reported as
 * NOT_INCLUDED and JSch (configured with StrictHostKeyChecking=yes) aborts.</p>
 */
public class KnownHostsRepository implements HostKeyRepository {

    private final Path file;
    private final HostKeyPolicy policy;

    public KnownHostsRepository(Path file, HostKeyPolicy policy) {
        this.file = file;
        this.policy = policy == null ? HostKeyPolicy.ACCEPT_NEW : policy;
    }

    @Override
    public synchronized int check(String host, byte[] key) {
        if (host == null || key == null || key.length == 0) {
            return NOT_INCLUDED;
        }
        String keyType;
        String keyBase64;
        try {
            HostKey parsed = new HostKey(host, key);
            keyType = parsed.getType();
            keyBase64 = parsed.getKey();
        } catch (JSchException ex) {
            return CHANGED;
        }

        boolean sameTypeSeen = false;
        for (Entry entry : readEntries()) {
            if (!entry.host.equalsIgnoreCase(host)) {
                continue;
            }
            if (entry.type.equals(keyType)) {
                sameTypeSeen = true;
                if (constantTimeEquals(entry.key, keyBase64)) {
                    return OK;
                }
            }
        }
        if (sameTypeSeen) {
            // A key of the same type is already pinned for this host but differs.
            return CHANGED;
        }
        if (policy == HostKeyPolicy.ACCEPT_NEW) {
            append(host, keyType, keyBase64);
            return OK;
        }
        return NOT_INCLUDED;
    }

    @Override
    public synchronized void add(HostKey hostkey, UserInfo ui) {
        if (hostkey == null) {
            return;
        }
        for (Entry entry : readEntries()) {
            if (entry.host.equalsIgnoreCase(hostkey.getHost())
                    && entry.type.equals(hostkey.getType())
                    && constantTimeEquals(entry.key, hostkey.getKey())) {
                return;
            }
        }
        append(hostkey.getHost(), hostkey.getType(), hostkey.getKey());
    }

    @Override
    public synchronized void remove(String host, String type) {
        if (host == null) {
            return;
        }
        List<Entry> entries = readEntries();
        boolean changed = entries.removeIf(e -> e.host.equalsIgnoreCase(host)
                && (type == null || e.type.equals(type)));
        if (changed) {
            rewrite(entries);
        }
    }

    @Override
    public synchronized void remove(String host, String type, byte[] key) {
        if (host == null || key == null) {
            return;
        }
        String keyBase64 = Base64.getEncoder().encodeToString(key);
        List<Entry> entries = readEntries();
        boolean changed = entries.removeIf(e -> e.host.equalsIgnoreCase(host)
                && (type == null || e.type.equals(type))
                && constantTimeEquals(e.key, keyBase64));
        if (changed) {
            rewrite(entries);
        }
    }

    @Override
    public synchronized String getKnownHostsRepositoryID() {
        return file.toAbsolutePath().toString();
    }

    @Override
    public synchronized HostKey[] getHostKey() {
        List<HostKey> keys = new ArrayList<>();
        for (Entry entry : readEntries()) {
            try {
                keys.add(new HostKey(entry.host, Base64.getDecoder().decode(entry.key)));
            } catch (Exception ignored) {
                // Skip malformed entries.
            }
        }
        return keys.toArray(new HostKey[0]);
    }

    @Override
    public synchronized HostKey[] getHostKey(String host, String type) {
        List<HostKey> keys = new ArrayList<>();
        for (HostKey key : getHostKey()) {
            if (host != null && !host.equalsIgnoreCase(key.getHost())) {
                continue;
            }
            if (type != null && !type.equals(key.getType())) {
                continue;
            }
            keys.add(key);
        }
        return keys.toArray(new HostKey[0]);
    }

    private List<Entry> readEntries() {
        List<Entry> entries = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return entries;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("@")) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                if (parts.length >= 3) {
                    entries.add(new Entry(parts[0], parts[1], parts[2]));
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("无法读取 known_hosts 文件: " + file, ex);
        }
        return entries;
    }

    private void append(String host, String type, String keyBase64) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            boolean needsNewline = false;
            if (Files.exists(file) && Files.size(file) > 0) {
                // Inspect the raw last byte; readAllLines would hide the terminator.
                byte[] all = Files.readAllBytes(file);
                needsNewline = all[all.length - 1] != '\n';
            }
            String line = (needsNewline ? "\n" : "") + host + " " + type + " " + keyBase64 + "\n";
            FileIo.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new IllegalStateException("无法写入 known_hosts 文件: " + file, ex);
        }
    }

    private void rewrite(List<Entry> entries) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            StringBuilder sb = new StringBuilder();
            for (Entry entry : entries) {
                sb.append(entry.host).append(' ').append(entry.type).append(' ').append(entry.key).append('\n');
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            FileIo.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("无法更新 known_hosts 文件: " + file, ex);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private record Entry(String host, String type, String key) {
    }
}

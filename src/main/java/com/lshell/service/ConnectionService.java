package com.lshell.service;

import com.lshell.common.ApiException;
import com.lshell.common.FileIo;
import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.dto.ConnectionDtos.ConnectionRequest;
import com.lshell.dto.ConnectionDtos.ImportResult;
import com.lshell.model.AppState;
import com.lshell.model.AuthType;
import com.lshell.model.ConnectionProfile;
import com.lshell.model.HostKeyPolicy;
import com.lshell.security.SecretCipher;
import com.lshell.store.AppStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class ConnectionService {

    /** Stored group value for connections at the root of the directory tree. */
    public static final String ROOT_GROUP = "默认";

    private final AppStore store;
    private final SecretCipher cipher;

    public ConnectionService(AppStore store, SecretCipher cipher) {
        this.store = store;
        this.cipher = cipher;
    }

    public record ConnectionRuntime(
            String id,
            String name,
            String host,
            int port,
            String username,
            AuthType authType,
            String password,
            String privateKeyPath,
            String passphrase,
            HostKeyPolicy hostKeyPolicy
    ) {
    }

    public List<ConnectionDto> list() {
        return store.read(state -> state.getConnections().stream().map(this::toDto).toList());
    }

    public ConnectionDto create(ConnectionRequest request) {
        validate(request);
        return store.update(state -> {
            ConnectionProfile profile = new ConnectionProfile();
            profile.setId(UUID.randomUUID().toString());
            String now = Instant.now().toString();
            profile.setCreatedAt(now);
            applyRequest(profile, request, true);
            state.getConnections().add(profile);
            addWithAncestors(state, normalizeFolderPath(profile.getGroup()));
            return toDto(profile);
        });
    }

    public ConnectionDto update(String id, ConnectionRequest request) {
        validate(request);
        return store.update(state -> {
            ConnectionProfile profile = find(state, id);
            applyRequest(profile, request, false);
            addWithAncestors(state, normalizeFolderPath(profile.getGroup()));
            return toDto(profile);
        });
    }

    public void delete(String id) {
        store.update(state -> {
            boolean removed = state.getConnections().removeIf(c -> c.getId().equals(id));
            if (!removed) {
                throw notFound(id);
            }
            return null;
        });
    }

    public ConnectionRuntime runtime(String id) {
        return store.read(state -> {
            ConnectionProfile p = find(state, id);
            return new ConnectionRuntime(
                    p.getId(), p.getName(), p.getHost(), p.getPort(), p.getUsername(), p.getAuthType(),
                    decrypt(p.getPassword(), p.getName(), "密码"),
                    p.getPrivateKeyPath(),
                    decrypt(p.getPassphrase(), p.getName(), "私钥口令"),
                    p.getHostKeyPolicy()
            );
        });
    }

    public void markConnected(String id) {
        store.update(state -> {
            find(state, id).setLastConnectedAt(Instant.now().toString());
            return null;
        });
    }

    public ConnectionDto get(String id) {
        return store.read(state -> toDto(find(state, id)));
    }

    public ImportResult importSshConfig() {
        Path home = Paths.get(System.getProperty("user.home"));
        Path configPath = home.resolve(".ssh").resolve("config");
        if (!Files.isRegularFile(configPath)) {
            throw ApiException.notFound("SSH_CONFIG_NOT_FOUND", "未找到 ~/.ssh/config 文件，无法导入。");
        }
        String content;
        try {
            content = FileIo.readString(configPath, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw ApiException.badRequest("SSH_CONFIG_UNREADABLE", "无法读取 ~/.ssh/config：" + ex.getMessage());
        }
        List<SshConfigParser.ParsedHost> parsed = SshConfigParser.parse(content);
        String localUser = System.getProperty("user.name", "root");
        return store.update(state -> {
            Set<String> existing = new HashSet<>();
            for (ConnectionProfile c : state.getConnections()) {
                existing.add(dedupeKey(c.getName(), c.getHost(), c.getPort(), c.getUsername()));
            }
            int imported = 0;
            int skipped = 0;
            List<String> importedNames = new ArrayList<>();
            String now = Instant.now().toString();
            for (SshConfigParser.ParsedHost h : parsed) {
                String name = limit(h.alias().trim(), 80);
                String host = limit(h.hostName().trim(), 255);
                String username = limit(h.user() == null || h.user().isBlank() ? localUser : h.user().trim(), 80);
                int port = h.port();
                if (name.isEmpty() || host.isEmpty() || username.isEmpty()) {
                    skipped++;
                    continue;
                }
                String key = dedupeKey(name, host, port, username);
                if (!existing.add(key)) {
                    skipped++;
                    continue;
                }
                ConnectionProfile c = new ConnectionProfile();
                c.setId(UUID.randomUUID().toString());
                c.setName(name);
                c.setHost(host);
                c.setPort(port);
                c.setUsername(username);
                c.setHostKeyPolicy(HostKeyPolicy.ACCEPT_NEW);
                c.setGroup("SSH Config");
                c.setDescription("从 ~/.ssh/config 导入");
                String identityFile = h.identityFile();
                if (identityFile != null && !identityFile.isBlank()) {
                    identityFile = expandTokens(identityFile.trim(), home, host, username);
                    if (identityFile.length() > 1024) {
                        identityFile = identityFile.substring(0, 1024);
                    }
                    c.setAuthType(AuthType.PRIVATE_KEY);
                    c.setPrivateKeyPath(identityFile);
                } else {
                    c.setAuthType(AuthType.PASSWORD);
                }
                c.setCreatedAt(now);
                c.setUpdatedAt(now);
                state.getConnections().add(c);
                imported++;
                importedNames.add(name);
            }
            return new ImportResult(imported, skipped, List.copyOf(importedNames), configPath.toString());
        });
    }

    // ---- Connection directory tree ---------------------------------------------------------

    /**
     * Normalizes a directory path: trims segments, accepts "/" or "\" as
     * separators, drops empty segments and maps the reserved root name ("默认")
     * to an empty string. Throws ApiException for invalid segments.
     */
    public static String normalizeFolderPath(String raw) {
        if (raw == null) {
            return "";
        }
        String p = raw.trim().replace('\\', '/');
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        if (p.isEmpty() || ROOT_GROUP.equals(p)) {
            return "";
        }
        String[] segments = p.split("/");
        List<String> cleaned = new ArrayList<>();
        for (String segment : segments) {
            String name = segment.trim();
            if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                throw ApiException.badRequest("FOLDER_NAME_INVALID", "目录名称不能为空，且不能使用 . 或 ..。");
            }
            if (ROOT_GROUP.equals(name)) {
                throw ApiException.badRequest("FOLDER_NAME_RESERVED", "“默认”是根目录保留名称，请换一个目录名。");
            }
            if (name.length() > 40) {
                throw ApiException.badRequest("FOLDER_NAME_TOO_LONG", "单级目录名称不能超过 40 个字符。");
            }
            cleaned.add(name);
        }
        String result = String.join("/", cleaned);
        if (result.length() > 160) {
            throw ApiException.badRequest("FOLDER_PATH_TOO_LONG", "目录路径不能超过 160 个字符。");
        }
        return result;
    }

    /** Returns a connection's directory path ("" for root). */
    public static String folderOf(ConnectionProfile profile) {
        String group = profile.getGroup();
        if (group == null || group.isBlank() || ROOT_GROUP.equals(group.trim())) {
            return "";
        }
        return normalizeFolderPath(group);
    }

    /** Lists all directories (explicit ones plus ancestors implied by connections), sorted by path. */
    public List<String> listFolders() {
        return store.read(state -> new ArrayList<>(collectFolders(state)));
    }

    /** Creates a directory (including missing parent directories). */
    public void createFolder(String rawPath) {
        String path = normalizeFolderPath(rawPath);
        if (path.isEmpty()) {
            throw ApiException.badRequest("FOLDER_NAME_INVALID", "目录名称不能为空。");
        }
        store.update(state -> {
            Set<String> existing = collectFolders(state);
            if (existing.contains(path)) {
                throw ApiException.conflict("FOLDER_EXISTS", "目录「" + path + "」已存在。");
            }
            addWithAncestors(state, path);
            state.setFolders(new ArrayList<>(collectFolders(state)));
            return null;
        });
    }

    /**
     * Renames a directory (newName is a single path segment; same parent).
     * Subdirectories and connections in the subtree are moved with it.
     */
    public void renameFolder(String rawPath, String newName) {
        String oldPath = normalizeFolderPath(rawPath);
        if (oldPath.isEmpty()) {
            throw ApiException.badRequest("FOLDER_NAME_INVALID", "根目录不能重命名。");
        }
        String cleanedNew = normalizeFolderPath(newName);
        if (cleanedNew.isEmpty() || cleanedNew.contains("/")) {
            throw ApiException.badRequest("FOLDER_NAME_INVALID", "请输入单级目录名称（不能包含 /）。");
        }
        String parent = oldPath.contains("/") ? oldPath.substring(0, oldPath.lastIndexOf('/')) : "";
        String targetPath = parent.isEmpty() ? cleanedNew : parent + "/" + cleanedNew;
        if (targetPath.equals(oldPath)) {
            return;
        }
        store.update(state -> {
            Set<String> existing = collectFolders(state);
            if (existing.contains(targetPath)) {
                throw ApiException.conflict("FOLDER_EXISTS", "目录「" + targetPath + "」已存在。");
            }
            LinkedHashSet<String> rebuilt = new LinkedHashSet<>();
            for (String folder : state.getFolders()) {
                String normalized;
                try {
                    normalized = normalizeFolderPath(folder);
                } catch (RuntimeException ex) {
                    continue;
                }
                if (normalized.isEmpty()) {
                    continue;
                }
                addPathAndAncestors(rebuilt, replacePrefix(normalized, oldPath, targetPath));
            }
            String now = Instant.now().toString();
            for (ConnectionProfile c : state.getConnections()) {
                String group = folderOf(c);
                if (isInSubtree(group, oldPath)) {
                    String moved = replacePrefix(group, oldPath, targetPath);
                    c.setGroup(moved.isEmpty() ? ROOT_GROUP : moved);
                    c.setUpdatedAt(now);
                }
                addPathAndAncestors(rebuilt, folderOf(c));
            }
            addPathAndAncestors(rebuilt, targetPath);
            state.setFolders(new ArrayList<>(rebuilt));
            return null;
        });
    }

    /**
     * Deletes a directory and its subdirectories. Connections inside are moved
     * to the parent directory (or the root) and are never deleted.
     */
    public void deleteFolder(String rawPath) {
        String path = normalizeFolderPath(rawPath);
        if (path.isEmpty()) {
            throw ApiException.badRequest("FOLDER_NAME_INVALID", "根目录不能删除。");
        }
        store.update(state -> {
            String parent = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
            String now = Instant.now().toString();
            for (ConnectionProfile c : state.getConnections()) {
                String group = folderOf(c);
                if (isInSubtree(group, path)) {
                    c.setGroup(parent.isEmpty() ? ROOT_GROUP : parent);
                    c.setUpdatedAt(now);
                }
            }
            LinkedHashSet<String> rebuilt = new LinkedHashSet<>();
            for (String folder : state.getFolders()) {
                String normalized;
                try {
                    normalized = normalizeFolderPath(folder);
                } catch (RuntimeException ex) {
                    continue;
                }
                if (normalized.isEmpty() || isInSubtree(normalized, path)) {
                    continue;
                }
                addPathAndAncestors(rebuilt, normalized);
            }
            for (ConnectionProfile c : state.getConnections()) {
                addPathAndAncestors(rebuilt, folderOf(c));
            }
            state.setFolders(new ArrayList<>(rebuilt));
            return null;
        });
    }

    /** Moves a connection into the given directory (root when blank/"默认"). */
    public ConnectionDto moveConnection(String id, String targetFolder) {
        String target = normalizeFolderPath(targetFolder);
        return store.update(state -> {
            ConnectionProfile profile = find(state, id);
            profile.setGroup(target.isEmpty() ? ROOT_GROUP : target);
            profile.setUpdatedAt(Instant.now().toString());
            addWithAncestors(state, target);
            return toDto(profile);
        });
    }

    private Set<String> collectFolders(AppState state) {
        Set<String> set = new LinkedHashSet<>();
        for (String folder : state.getFolders()) {
            try {
                addPathAndAncestors(set, normalizeFolderPath(folder));
            } catch (RuntimeException ignored) {
                // Ignore legacy invalid entries rather than breaking the whole tree.
            }
        }
        for (ConnectionProfile c : state.getConnections()) {
            try {
                addPathAndAncestors(set, folderOf(c));
            } catch (RuntimeException ignored) {
                // Ignore invalid legacy group values.
            }
        }
        List<String> sorted = new ArrayList<>(set);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);
        return new LinkedHashSet<>(sorted);
    }

    private void addWithAncestors(AppState state, String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        LinkedHashSet<String> rebuilt = new LinkedHashSet<>();
        for (String folder : state.getFolders()) {
            try {
                addPathAndAncestors(rebuilt, normalizeFolderPath(folder));
            } catch (RuntimeException ignored) {
                // skip malformed legacy entries
            }
        }
        addPathAndAncestors(rebuilt, path);
        state.setFolders(new ArrayList<>(rebuilt));
    }

    private static void addPathAndAncestors(Set<String> target, String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        String[] segments = path.split("/");
        String acc = "";
        for (String segment : segments) {
            if (segment.isEmpty()) {
                continue;
            }
            acc = acc.isEmpty() ? segment : acc + "/" + segment;
            target.add(acc);
        }
    }

    private static boolean isInSubtree(String path, String root) {
        return path != null && (path.equals(root) || path.startsWith(root + "/"));
    }

    private static String replacePrefix(String path, String oldPrefix, String newPrefix) {
        if (path.equals(oldPrefix)) {
            return newPrefix;
        }
        if (path.startsWith(oldPrefix + "/")) {
            return newPrefix + path.substring(oldPrefix.length());
        }
        return path;
    }

    private void validate(ConnectionRequest req) {
        if (req == null) {
            throw ApiException.badRequest("CONNECTION_INVALID", "连接信息不能为空。");
        }
        if (req.name() == null || req.name().isBlank()) {
            throw ApiException.badRequest("CONNECTION_NAME_REQUIRED", "连接名称不能为空。");
        }
        if (req.name().trim().length() > 80) {
            throw ApiException.badRequest("CONNECTION_NAME_TOO_LONG", "连接名称不能超过 80 个字符。");
        }
        if (req.host() == null || req.host().isBlank()) {
            throw ApiException.badRequest("CONNECTION_HOST_REQUIRED", "主机地址不能为空。");
        }
        if (req.host().trim().length() > 255) {
            throw ApiException.badRequest("CONNECTION_HOST_TOO_LONG", "主机地址过长。");
        }
        if (req.port() == null || req.port() < 1 || req.port() > 65535) {
            throw ApiException.badRequest("CONNECTION_PORT_INVALID", "端口号必须在 1-65535 之间。");
        }
        if (req.username() == null || req.username().isBlank()) {
            throw ApiException.badRequest("CONNECTION_USER_REQUIRED", "用户名不能为空。");
        }
        if (req.username().trim().length() > 80) {
            throw ApiException.badRequest("CONNECTION_USER_TOO_LONG", "用户名过长。");
        }
        if (req.authType() == null) {
            throw ApiException.badRequest("CONNECTION_AUTH_REQUIRED", "认证方式不能为空。");
        }
        if (req.group() != null) {
            normalizeFolderPath(req.group());
        }
        if (req.description() != null && req.description().trim().length() > 300) {
            throw ApiException.badRequest("CONNECTION_DESC_TOO_LONG", "备注过长。");
        }
        if (req.privateKeyPath() != null && req.privateKeyPath().trim().length() > 1024) {
            throw ApiException.badRequest("CONNECTION_KEY_PATH_TOO_LONG", "私钥文件路径过长。");
        }
    }

    private void applyRequest(ConnectionProfile profile, ConnectionRequest req, boolean creating) {
        profile.setName(req.name().trim());
        profile.setHost(req.host().trim());
        profile.setPort(req.port());
        profile.setUsername(req.username().trim());
        profile.setAuthType(req.authType());
        profile.setHostKeyPolicy(req.hostKeyPolicy() == null ? HostKeyPolicy.ACCEPT_NEW : req.hostKeyPolicy());
        String folderPath = normalizeFolderPath(req.group());
        profile.setGroup(folderPath.isEmpty() ? ROOT_GROUP : folderPath);
        String keyPath = req.privateKeyPath() == null || req.privateKeyPath().isBlank() ? null : req.privateKeyPath().trim();
        profile.setPrivateKeyPath(keyPath);
        profile.setDescription(req.description() == null || req.description().isBlank() ? null : req.description().trim());

        // Secret semantics: null preserves an existing value, empty string clears it.
        if (req.password() != null) {
            profile.setPassword(req.password().isEmpty() ? null : cipher.encrypt(req.password()));
        }
        if (req.passphrase() != null) {
            profile.setPassphrase(req.passphrase().isEmpty() ? null : cipher.encrypt(req.passphrase()));
        }

        if (profile.getAuthType() == AuthType.PASSWORD && profile.getPassword() == null) {
            throw ApiException.badRequest("SSH_PASSWORD_REQUIRED",
                    creating ? "密码认证需要填写密码。" : "密码认证需要填写密码（已保存的密码被清空）。");
        }
        if (profile.getAuthType() == AuthType.PRIVATE_KEY && (profile.getPrivateKeyPath() == null
                || profile.getPrivateKeyPath().isBlank())) {
            throw ApiException.badRequest("SSH_KEY_REQUIRED", "私钥认证需要填写私钥文件路径。");
        }
        profile.setUpdatedAt(Instant.now().toString());
    }

    private ConnectionProfile find(AppState state, String id) {
        return state.getConnections().stream()
                .filter(c -> c.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> notFound(id));
    }

    private ApiException notFound(String id) {
        return ApiException.notFound("CONNECTION_NOT_FOUND", "未找到该 SSH 连接配置。");
    }

    private String decrypt(String encrypted, String connectionName, String label) {
        try {
            return cipher.decrypt(encrypted);
        } catch (ApiException ex) {
            throw new ApiException(ex.getStatus(), ex.getCode(),
                    "无法解密连接「" + connectionName + "」的" + label + "，主密钥可能已更换，请编辑连接重新填写。", ex);
        }
    }

    private ConnectionDto toDto(ConnectionProfile p) {
        return new ConnectionDto(
                p.getId(), p.getName(), p.getHost(), p.getPort(), p.getUsername(), p.getAuthType(),
                p.getPassword() != null, p.getPrivateKeyPath(), p.getPassphrase() != null,
                p.getHostKeyPolicy(), p.getGroup(), p.getDescription(),
                p.getCreatedAt(), p.getUpdatedAt(), p.getLastConnectedAt()
        );
    }

    private static String dedupeKey(String name, String host, int port, String username) {
        return (name + "|" + host + "|" + port + "|" + username).toLowerCase(Locale.ROOT);
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String expandTokens(String value, Path home, String host, String user) {
        String expanded = value;
        if (expanded.equals("~")) {
            expanded = home.toString();
        } else if (expanded.startsWith("~/") || expanded.startsWith("~\\")) {
            expanded = home.resolve(expanded.substring(2)).toString();
        }
        expanded = expanded.replace("%d", home.toString())
                .replace("%h", host)
                .replace("%r", user);
        return expanded;
    }
}

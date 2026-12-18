package com.lshell.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.common.ApiException;
import com.lshell.common.FileIo;
import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.dto.ConnectionDtos.ConnectionRequest;
import com.lshell.model.AuthType;
import com.lshell.model.HostKeyPolicy;
import com.lshell.store.AppStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Imports SSH connections and directory folders from a local FinalShell
 * installation ({@code <finalshell>/conn/**}) into Lshell. Passwords are
 * decrypted from FinalShell's format and re-encrypted with Lshell's
 * AES-256-GCM workspace key. Non-SSH entries (e.g. RDP) are skipped.
 */
public final class FinalShellImporter {

    public record ImportResult(
            int importedConnections,
            int importedFolders,
            int skippedConnections,
            int skippedFolders,
            List<String> warnings,
            String sourceDir
    ) {
    }

    /** Locates FinalShell's conn directory for the current OS, or null if not found. */
    public static Path detectConnDir() {
        List<Path> candidates = new ArrayList<>();
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank()) {
            candidates.add(Paths.get(localAppData, "finalshell", "conn"));
        }
        String appData = System.getenv("APPDATA");
        if (appData != null && !appData.isBlank()) {
            candidates.add(Paths.get(appData, "finalshell", "conn"));
        }
        String home = System.getProperty("user.home", "");
        if (!home.isBlank()) {
            candidates.add(Paths.get(home, "AppData", "Local", "finalshell", "conn"));
            candidates.add(Paths.get(home, "Library", "FinalShell", "conn"));
            candidates.add(Paths.get(home, ".finalshell", "conn"));
        }
        for (Path candidate : candidates) {
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** Imports everything from the default FinalShell location. */
    public ImportResult importConnections(ConnectionService service) {
        Path connDir = detectConnDir();
        if (connDir == null) {
            throw ApiException.notFound("FINALSHELL_NOT_FOUND",
                    "未找到 FinalShell 的连接配置目录。请确认本机已安装并登录过 FinalShell。");
        }
        return importConnections(service, connDir);
    }

    public ImportResult importConnections(ConnectionService service, Path connDir) {
        if (service == null) {
            throw ApiException.badRequest("FINALSHELL_IMPORT_FAILED", "连接服务不可用。");
        }
        if (connDir == null || !Files.isDirectory(connDir)) {
            throw ApiException.notFound("FINALSHELL_NOT_FOUND",
                    "未找到 FinalShell 的连接配置目录：" + connDir);
        }
        ObjectMapper mapper = AppStore.createMapper();
        List<String> warnings = new ArrayList<>();
        List<Path> jsonFiles = new ArrayList<>();
        try (var stream = Files.walk(connDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.equals("folder.json") || name.endsWith("_connect_config.json");
                    })
                    .sorted()
                    .forEach(jsonFiles::add);
        } catch (IOException ex) {
            throw ApiException.badRequest("FINALSHELL_IMPORT_FAILED", "无法读取 FinalShell 配置目录：" + ex.getMessage());
        }

        Map<String, FolderNode> foldersById = new LinkedHashMap<>();
        List<JsonNode> connections = new ArrayList<>();
        for (Path file : jsonFiles) {
            String fileName = file.getFileName().toString();
            JsonNode node;
            try {
                node = mapper.readTree(FileIo.readString(file, StandardCharsets.UTF_8));
            } catch (Exception ex) {
                warnings.add("跳过无法解析的文件 " + fileName + "：" + ex.getMessage());
                continue;
            }
            if (node == null || !node.isObject()) {
                continue;
            }
            if (node.path("delete_time").asLong(0) > 0) {
                continue; // item in FinalShell's recycle bin
            }
            if (fileName.equals("folder.json")) {
                String id = node.path("id").asText("");
                if (!id.isBlank()) {
                    foldersById.put(id, new FolderNode(id, node.path("name").asText(""),
                            node.path("parent_id").asText("root")));
                }
            } else {
                connections.add(node);
            }
        }

        Map<String, String> folderPathCache = new HashMap<>();
        Set<String> existingFolders = new HashSet<>();
        try {
            existingFolders.addAll(service.listFolders());
        } catch (RuntimeException ex) {
            warnings.add("读取现有目录失败：" + ex.getMessage());
        }
        // Materialize FinalShell folders in parent-before-child order, including empty folders.
        int importedFolders = 0;
        int skippedFolders = 0;
        List<String> folderPaths = new ArrayList<>();
        for (String id : foldersById.keySet()) {
            String path = resolveFolderPath(id, foldersById, folderPathCache, new HashSet<>(), warnings);
            if (!path.isEmpty() && !folderPaths.contains(path)) {
                folderPaths.add(path);
            }
        }
        folderPaths.sort((a, b) -> {
            int depth = Integer.compare(a.split("/").length, b.split("/").length);
            return depth != 0 ? depth : a.compareToIgnoreCase(b);
        });
        for (String path : folderPaths) {
            if (existingFolders.contains(path)) {
                continue;
            }
            try {
                service.createFolder(path);
                addAncestors(existingFolders, path);
                importedFolders++;
            } catch (ApiException ex) {
                if ("FOLDER_EXISTS".equals(ex.getCode())) {
                    addAncestors(existingFolders, path);
                } else {
                    skippedFolders++;
                    warnings.add("跳过目录「" + path + "」：" + ex.getMessage());
                }
            } catch (RuntimeException ex) {
                skippedFolders++;
                warnings.add("跳过目录「" + path + "」：" + ex.getMessage());
            }
        }

        Set<String> existingKeys = new HashSet<>();
        for (ConnectionDto c : service.list()) {
            existingKeys.add(dedupeKey(c.name(), c.host(), c.port(), c.username()));
        }
        int importedConnections = 0;
        int skippedConnections = 0;
        for (JsonNode node : connections) {
            String name = node.path("name").asText("").trim();
            String host = node.path("host").asText("").trim();
            String username = node.path("user_name").asText("").trim();
            int connectionType = node.path("conection_type").asInt(100);
            if (connectionType != 100) {
                skippedConnections++;
                warnings.add("跳过非 SSH 连接「" + (name.isEmpty() ? host : name) + "」（类型 " + connectionType + "，如 RDP/本地终端）");
                continue;
            }
            if (host.isEmpty() || username.isEmpty()) {
                skippedConnections++;
                warnings.add("跳过信息不完整的连接「" + (name.isEmpty() ? "未命名" : name) + "」");
                continue;
            }
            if (name.isEmpty()) {
                name = host;
            }
            int port = node.path("port").asInt(22);
            if (port < 1 || port > 65535) {
                port = 22;
            }
            String encrypted = node.path("password").asText("");
            String password;
            try {
                password = FinalShellCrypto.decrypt(encrypted);
            } catch (RuntimeException ex) {
                skippedConnections++;
                warnings.add("跳过连接「" + name + "」：密码解密失败（" + ex.getMessage() + "）");
                continue;
            }
            int authType = node.path("authentication_type").asInt(1);
            if (authType != 1) {
                skippedConnections++;
                warnings.add("跳过连接「" + name + "」：仅支持导入 FinalShell 的密码认证连接");
                continue;
            }
            if (password == null || password.isEmpty()) {
                skippedConnections++;
                warnings.add("跳过连接「" + name + "」：密码为空，Lshell 密码认证需要密码");
                continue;
            }
            String key = dedupeKey(name, host, port, username);
            if (!existingKeys.add(key)) {
                skippedConnections++;
                continue;
            }
            String parentId = node.path("parent_id").asText("root");
            String folderPath = resolveFolderPath(parentId, foldersById, folderPathCache, new HashSet<>(), warnings);
            if (folderPath.isEmpty() && !parentId.isBlank() && !"root".equals(parentId) && !foldersById.containsKey(parentId)) {
                warnings.add("连接「" + name + "」引用的目录不存在，已放到根目录");
            }
            String description = node.path("description").asText("").trim();
            ConnectionRequest request = new ConnectionRequest(
                    name, host, port, username, AuthType.PASSWORD, password,
                    null, null, HostKeyPolicy.ACCEPT_NEW,
                    folderPath.isEmpty() ? ConnectionService.ROOT_GROUP : folderPath,
                    description.isEmpty() ? null : description
            );
            try {
                service.create(request);
                importedConnections++;
            } catch (RuntimeException ex) {
                skippedConnections++;
                warnings.add("跳过连接「" + name + "」：" + ex.getMessage());
            }
        }
        return new ImportResult(importedConnections, importedFolders, skippedConnections, skippedFolders,
                List.copyOf(warnings), connDir.toString());
    }

    private static String resolveFolderPath(String id, Map<String, FolderNode> folders, Map<String, String> cache,
                                           Set<String> visiting, List<String> warnings) {
        if (id == null || id.isBlank() || "root".equals(id)) {
            return "";
        }
        if (cache.containsKey(id)) {
            return cache.get(id);
        }
        FolderNode node = folders.get(id);
        if (node == null) {
            return "";
        }
        if (!visiting.add(id)) {
            warnings.add("跳过存在循环引用的目录：" + node.name);
            return "";
        }
        String parentPath;
        try {
            parentPath = resolveFolderPath(node.parentId, folders, cache, visiting, warnings);
        } finally {
            visiting.remove(id);
        }
        String leaf = node.name == null ? "" : node.name.trim();
        String candidate = parentPath.isEmpty() ? leaf : (leaf.isEmpty() ? parentPath : parentPath + "/" + leaf);
        String normalized;
        try {
            normalized = ConnectionService.normalizeFolderPath(candidate);
        } catch (RuntimeException ex) {
            warnings.add("跳过无效目录「" + candidate + "」：" + ex.getMessage());
            normalized = parentPath;
        }
        cache.put(id, normalized);
        return normalized;
    }

    private static void addAncestors(Set<String> target, String path) {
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

    private static String dedupeKey(String name, String host, int port, String username) {
        return (name + "|" + host + "|" + port + "|" + username).toLowerCase(Locale.ROOT);
    }

    private record FolderNode(String id, String name, String parentId) {
    }
}

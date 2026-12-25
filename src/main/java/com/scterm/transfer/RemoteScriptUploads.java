package com.scterm.transfer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * 远程脚本上传计划相关的纯函数。
 *
 * <p>这里不连接 SSH/SFTP，便于桌面与 Android 共享同一套文件名、路径、校验值和
 * 冲突策略规则。所有远程路径仅用于展示和传给既有 SFTP 层，不触发命令执行。</p>
 */
public final class RemoteScriptUploads {

    public static final int MAX_FILE_NAME_LENGTH = 120;

    private RemoteScriptUploads() {
    }

    public static String defaultFileName(String language) {
        String lang = language == null ? "" : language.trim().toLowerCase(Locale.ROOT);
        return switch (lang) {
            case "sh", "bash", "zsh", "shell", "shellscript" -> "script.sh";
            case "python", "py" -> "script.py";
            case "javascript", "js", "node" -> "script.js";
            case "perl", "pl" -> "script.pl";
            case "ruby", "rb" -> "script.rb";
            case "php" -> "script.php";
            case "yaml", "yml" -> "script.yml";
            case "json" -> "script.json";
            case "text", "txt" -> "script.txt";
            default -> "script.sh";
        };
    }

    public static String sanitizeFileName(String raw) {
        if (raw == null) {
            return "script.sh";
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replace("\u0000", "")
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            return "script.sh";
        }
        if (name.length() > MAX_FILE_NAME_LENGTH) {
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 12) {
                String extension = name.substring(dot);
                int keep = Math.max(1, MAX_FILE_NAME_LENGTH - extension.length());
                name = name.substring(0, keep) + extension;
            } else {
                name = name.substring(0, MAX_FILE_NAME_LENGTH);
            }
        }
        return name;
    }

    public static String normalizeDirectory(String raw) {
        if (raw == null || raw.isBlank()) {
            return "/";
        }
        String path = raw.trim().replace('\\', '/');
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        String[] parts = path.split("/");
        java.util.List<String> stack = new java.util.ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (!stack.isEmpty()) {
                    stack.remove(stack.size() - 1);
                }
                continue;
            }
            stack.add(part);
        }
        return "/" + String.join("/", stack);
    }

    public static String joinRemotePath(String directory, String fileName) {
        String dir = normalizeDirectory(directory);
        String name = sanitizeFileName(fileName);
        return "/".equals(dir) ? "/" + name : dir + "/" + name;
    }

    public static String normalizePolicy(String policy) {
        if (policy == null || policy.isBlank()) {
            return RemoteScriptUploadPlan.POLICY_FAIL;
        }
        String normalized = policy.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "OVERWRITE", "RENAME", "BACKUP", "FAIL" -> normalized;
            default -> RemoteScriptUploadPlan.POLICY_FAIL;
        };
    }

    public static String sha256Text(String content) {
        byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(Character.forDigit((b >> 4) & 0xf, 16));
                out.append(Character.forDigit(b & 0xf, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JRE 不支持 SHA-256", ex);
        }
    }

    public static long utf8Length(String content) {
        return content == null ? 0 : content.getBytes(StandardCharsets.UTF_8).length;
    }

    public static String chmodCommand(String remotePath) {
        String path = remotePath == null || remotePath.isBlank() ? "/" : remotePath.replace('\\', '/');
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return "chmod +x " + shellQuote(path);
    }

    /** Minimal POSIX shell quoting for a single absolute path. */
    public static String shellQuote(String value) {
        String safe = value == null ? "" : value;
        return "'" + safe.replace("'", "'\\''") + "'";
    }

    public static String backupFileName(String fileName, String timestamp) {
        String base = sanitizeFileName(fileName);
        int dot = base.lastIndexOf('.');
        String stamp = timestamp == null || timestamp.isBlank() ? "backup" : timestamp.replaceAll("[^A-Za-z0-9._-]", "");
        if (dot > 0) {
            return base.substring(0, dot) + "." + stamp + base.substring(dot);
        }
        return base + "." + stamp;
    }

    public static String renamedFileName(String fileName, int collisionNumber) {
        String base = sanitizeFileName(fileName);
        int dot = base.lastIndexOf('.');
        String suffix = "." + Math.max(1, collisionNumber);
        if (dot > 0) {
            return base.substring(0, dot) + suffix + base.substring(dot);
        }
        return base + suffix;
    }

    public static RemoteScriptUploadPlan plan(String connectionId, String connectionName, String sessionId,
                                              String remoteDirectory, String fileName, String content,
                                              String conflictPolicy, boolean addExecutePermission) {
        String safeName = sanitizeFileName(fileName);
        String dir = normalizeDirectory(remoteDirectory);
        return new RemoteScriptUploadPlan(
                connectionId,
                connectionName,
                sessionId,
                dir,
                safeName,
                joinRemotePath(dir, safeName),
                utf8Length(content),
                sha256Text(content),
                normalizePolicy(conflictPolicy),
                addExecutePermission,
                addExecutePermission ? chmodCommand(joinRemotePath(dir, safeName)) : null
        );
    }
}

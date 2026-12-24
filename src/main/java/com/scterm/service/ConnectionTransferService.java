package com.scterm.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scterm.common.ApiException;
import com.scterm.common.FileIo;
import com.scterm.dto.ConnectionDtos.ConnectionDto;
import com.scterm.dto.ConnectionDtos.ConnectionRequest;
import com.scterm.model.AuthType;
import com.scterm.model.HostKeyPolicy;
import com.scterm.update.UpdateSupport;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Exports and imports SSH connections using Scterm's own, fixed JSON format
 * ({@code scterm-connections}, version 1).
 *
 * <p>The format is intentionally strict so that exported files can be moved
 * between machines and always re-imported:</p>
 * <pre>
 * {
 *   "format": "scterm-connections",
 *   "version": 1,
 *   "exportedAt": "2026-12-18T15:20:00Z",
 *   "source": "Scterm 0.2.0",
 *   "folders": ["生产环境", "生产环境/电商"],
 *   "connections": [
 *     {
 *       "name": "Web-01", "host": "10.0.0.11", "port": 22, "username": "root",
 *       "authType": "PASSWORD", "privateKeyPath": null,
 *       "group": "生产环境/电商", "description": "", "hostKeyPolicy": "ACCEPT_NEW"
 *     }
 *   ],
 *   "secrets": {
 *     "protected": true, "kdf": "PBKDF2-HMAC-SHA256", "iterations": 210000,
 *     "salt": "…", "iv": "…", "data": "…"
 *   }
 * }
 * </pre>
 *
 * <p>Secrets (passwords and private key passphrases) are never written in
 * clear text: when the user asks to include them, they are encrypted with
 * AES-256-GCM using a key derived from the export passphrase
 * (PBKDF2-HMAC-SHA256, 210 000 iterations).</p>
 */
public final class ConnectionTransferService {

    public static final String FORMAT_ID = "scterm-connections";
    public static final String LEGACY_FORMAT_ID = "lshell-connections";
    public static final int FORMAT_VERSION = 1;
    public static final String FILE_PREFIX = "scterm-connections";
    public static final String LEGACY_FILE_PREFIX = "lshell-connections";
    public static final String FILE_SUFFIX = ".json";

    private static final String KDF = "PBKDF2-HMAC-SHA256";
    private static final String KDF_ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int KDF_ITERATIONS = 210_000;
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private final ObjectMapper mapper = com.scterm.store.AppStore.createMapper();
    private final SecureRandom random = new SecureRandom();

    /** Options used when exporting connections. */
    public record ExportOptions(boolean includeSecrets, String passphrase) {

        public ExportOptions {
            if (includeSecrets && (passphrase == null || passphrase.length() < 4)) {
                throw ApiException.badRequest("EXPORT_PASSPHRASE_TOO_SHORT", "导出密码至少需要 4 个字符。");
            }
        }
    }

    public record ExportSummary(int connections, int folders, boolean secretsIncluded, String suggestedFileName) {
    }

    public record ImportSummary(int importedConnections, int importedFolders, int skipped, List<String> warnings) {
    }

    /** Simple holder so that both desktop and Android share one mapper configuration. */
    private static final class AppStoreMapperHolder {
        private static final ObjectMapper MAPPER = com.scterm.store.AppStore.createMapper();
    }


    // ------------------------------------------------------------------ export

    /** Builds the export payload as JSON text. */
    public String exportToJson(ConnectionService connections, ExportOptions options) {
        ExportOptions opts = options == null ? new ExportOptions(false, null) : options;
        List<ConnectionDto> all = connections.list();
        Map<String, Map<String, String>> secrets = new HashMap<>();

        ObjectNode root = mapper.createObjectNode();
        root.put("format", FORMAT_ID);
        root.put("version", FORMAT_VERSION);
        root.put("exportedAt", Instant.now().toString());
        root.put("source", "Scterm " + UpdateSupport.CURRENT_VERSION);

        ArrayNode folderArray = root.putArray("folders");
        for (String folder : connections.listFolders()) {
            folderArray.add(folder);
        }

        ArrayNode connectionArray = root.putArray("connections");
        for (ConnectionDto dto : all) {
            ObjectNode node = connectionArray.addObject();
            node.put("name", dto.name());
            node.put("host", dto.host());
            node.put("port", dto.port());
            node.put("username", dto.username());
            node.put("authType", dto.authType() == null ? AuthType.PASSWORD.name() : dto.authType().name());
            if (dto.privateKeyPath() == null || dto.privateKeyPath().isBlank()) {
                node.putNull("privateKeyPath");
            } else {
                node.put("privateKeyPath", dto.privateKeyPath());
            }
            node.put("group", dto.group() == null ? "" : dto.group());
            node.put("description", dto.description() == null ? "" : dto.description());
            node.put("aiRules", dto.aiRules() == null ? "" : dto.aiRules());
            node.put("hostKeyPolicy", dto.hostKeyPolicy() == null
                    ? HostKeyPolicy.ACCEPT_NEW.name() : dto.hostKeyPolicy().name());

            if (opts.includeSecrets()) {
                ConnectionService.ConnectionRuntime runtime = connections.runtime(dto.id());
                Map<String, String> entry = new HashMap<>();
                entry.put("password", runtime.password() == null ? "" : runtime.password());
                entry.put("passphrase", runtime.passphrase() == null ? "" : runtime.passphrase());
                secrets.put(secretKey(dto), entry);
            }
        }

        if (opts.includeSecrets()) {
            root.set("secrets", encryptSecrets(secrets, opts.passphrase()));
        }
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception ex) {
            throw ApiException.badRequest("EXPORT_FAILED", "无法生成导出文件：" + ex.getMessage());
        }
    }

    /** Exports all connections into {@code target}. */
    public ExportSummary exportTo(ConnectionService connections, Path target, ExportOptions options) {
        String json = exportToJson(connections, options);
        try {
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            FileIo.writeString(target, json, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw ApiException.badRequest("EXPORT_FAILED", "无法写入导出文件：" + ex.getMessage());
        }
        ExportOptions opts = options == null ? new ExportOptions(false, null) : options;
        return new ExportSummary(connections.list().size(), connections.listFolders().size(),
                opts.includeSecrets(), suggestedFileName());
    }

    public static String suggestedFileName() {
        return FILE_PREFIX + "-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(java.time.ZoneId.systemDefault()).format(Instant.now()) + FILE_SUFFIX;
    }

    // ------------------------------------------------------------------ import

    /** Imports connections from an export file. */
    public ImportSummary importFrom(ConnectionService connections, Path source, String passphrase) {
        String json;
        try {
            json = FileIo.readString(source, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw ApiException.badRequest("IMPORT_READ_FAILED", "无法读取导入文件：" + ex.getMessage());
        }
        return importFromJson(connections, json, passphrase);
    }

    /** Imports connections from the JSON payload of an export file. */
    public ImportSummary importFromJson(ConnectionService connections, String json, String passphrase) {
        JsonNode root;
        try {
            root = mapper.readTree(json == null ? "" : json);
        } catch (Exception ex) {
            throw ApiException.badRequest("IMPORT_PARSE_FAILED", "导入文件不是有效的 JSON：" + ex.getMessage());
        }
        if (root == null || !root.isObject()) {
            throw ApiException.badRequest("IMPORT_FORMAT_INVALID", "导入文件格式不正确。");
        }
        String format = root.path("format").asText("");
        if (!FORMAT_ID.equals(format) && !LEGACY_FORMAT_ID.equals(format)) {
            throw ApiException.badRequest("IMPORT_FORMAT_INVALID",
                    "这不是 Smartchat Term 连接导出文件（format 应为 " + FORMAT_ID
                            + "，旧版 " + LEGACY_FORMAT_ID + " 也可导入）。");
        }
        int version = root.path("version").asInt(0);
        if (version <= 0 || version > FORMAT_VERSION) {
            throw ApiException.badRequest("IMPORT_VERSION_UNSUPPORTED",
                    "导出文件版本不受支持（" + version + "），请升级到最新版本后再导入。");
        }

        Map<String, Map<String, String>> secrets = readSecrets(root, passphrase);

        List<String> warnings = new ArrayList<>();
        int importedFolders = 0;
        Set<String> existingFolders = new HashSet<>(connections.listFolders());
        List<String> folders = new ArrayList<>();
        for (JsonNode node : root.path("folders")) {
            String folder = node.asText("").trim();
            if (!folder.isEmpty()) {
                folders.add(folder);
            }
        }
        folders.sort(Comparator.comparingInt((String f) -> f.split("/").length).thenComparing(f -> f));
        for (String folder : folders) {
            try {
                connections.createFolder(folder);
                existingFolders.add(folder);
                importedFolders++;
            } catch (ApiException ex) {
                if (!"FOLDER_EXISTS".equals(ex.getCode())) {
                    warnings.add("目录「" + folder + "」创建失败：" + ex.getMessage());
                }
            } catch (RuntimeException ex) {
                warnings.add("目录「" + folder + "」创建失败：" + ex.getMessage());
            }
        }

        Set<String> existing = new HashSet<>();
        for (ConnectionDto dto : connections.list()) {
            existing.add(secretKey(dto));
        }

        int imported = 0;
        int skipped = 0;
        for (JsonNode node : root.path("connections")) {
            String name = node.path("name").asText("").trim();
            String host = node.path("host").asText("").trim();
            String username = node.path("username").asText("").trim();
            int port = node.path("port").asInt(22);
            if (name.isEmpty() || host.isEmpty() || username.isEmpty()) {
                skipped++;
                warnings.add("连接「" + (name.isEmpty() ? "(未命名)" : name) + "」缺少主机或用户名，已跳过。");
                continue;
            }
            AuthType authType = parseEnum(AuthType.class, node.path("authType").asText(null), AuthType.PASSWORD);
            HostKeyPolicy policy = parseEnum(HostKeyPolicy.class,
                    node.path("hostKeyPolicy").asText(null), HostKeyPolicy.ACCEPT_NEW);
            String privateKeyPath = node.path("privateKeyPath").asText(null);
            if (privateKeyPath != null && privateKeyPath.isBlank()) {
                privateKeyPath = null;
            }
            if (authType == AuthType.PRIVATE_KEY && privateKeyPath == null) {
                warnings.add("连接「" + name + "」缺少私钥路径，已按密码认证导入，请补全凭据。");
                authType = AuthType.PASSWORD;
            }
            String group = node.path("group").asText("");
            if (group.isBlank() || ConnectionService.ROOT_GROUP.equals(group)) {
                group = null;
            }
            String description = node.path("description").asText("");
            if (description.isBlank()) {
                description = null;
            }
            String aiRules = node.path("aiRules").asText("");
            if (aiRules.isBlank()) {
                aiRules = null;
            }
            String key = secretKey(name, host, port, username);
            if (!existing.add(key)) {
                skipped++;
                continue;
            }
            Map<String, String> secret = secrets.get(key);
            String password = secret == null ? null : secret.get("password");
            String keyPassphrase = secret == null ? null : secret.get("passphrase");
            if (password != null && password.isEmpty()) {
                password = null;
            }
            if (keyPassphrase != null && keyPassphrase.isEmpty()) {
                keyPassphrase = null;
            }
            if (authType == AuthType.PASSWORD && password == null) {
                warnings.add("连接「" + name + "」未包含密码，导入后请补充密码再使用。");
            }
            try {
                connections.createImported(new ConnectionRequest(name, host, port, username, authType, password,
                        privateKeyPath, keyPassphrase, policy, group, description, aiRules));
                imported++;
            } catch (RuntimeException ex) {
                skipped++;
                warnings.add("连接「" + name + "」导入失败：" + ex.getMessage());
            }
        }
        return new ImportSummary(imported, importedFolders, skipped, List.copyOf(warnings));
    }

    /** Returns true when the given JSON payload contains protected secrets. */
    public static boolean requiresPassphrase(String json) {
        try {
            JsonNode root = com.scterm.store.AppStore.createMapper()
                    .readTree(json == null ? "" : json);
            return root != null && root.has("secrets");
        } catch (Exception ex) {
            return false;
        }
    }

    // ------------------------------------------------------------------ helpers

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, E fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static String secretKey(ConnectionDto dto) {
        return secretKey(dto.name(), dto.host(), dto.port(), dto.username());
    }

    private static String secretKey(String name, String host, int port, String username) {
        return name.trim() + "|" + host.trim() + "|" + port + "|" + username.trim();
    }

    private ObjectNode encryptSecrets(Map<String, Map<String, String>> secrets, String passphrase) {
        ArrayNode payload = mapper.createArrayNode();
        for (Map.Entry<String, Map<String, String>> entry : secrets.entrySet()) {
            ObjectNode node = payload.addObject();
            node.put("key", entry.getKey());
            node.put("password", entry.getValue().getOrDefault("password", ""));
            node.put("passphrase", entry.getValue().getOrDefault("passphrase", ""));
        }
        byte[] plain;
        try {
            plain = mapper.writeValueAsBytes(payload);
        } catch (Exception ex) {
            throw ApiException.badRequest("EXPORT_FAILED", "无法加密敏感信息：" + ex.getMessage());
        }
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(salt);
        random.nextBytes(iv);
        try {
            SecretKey key = deriveKey(passphrase, salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plain);
            ObjectNode node = mapper.createObjectNode();
            node.put("protected", true);
            node.put("kdf", KDF);
            node.put("iterations", KDF_ITERATIONS);
            node.put("cipher", "AES-256-GCM");
            node.put("salt", Base64.getEncoder().encodeToString(salt));
            node.put("iv", Base64.getEncoder().encodeToString(iv));
            node.put("data", Base64.getEncoder().encodeToString(cipherText));
            return node;
        } catch (Exception ex) {
            throw ApiException.badRequest("EXPORT_FAILED", "无法加密敏感信息：" + ex.getMessage());
        }
    }

    private Map<String, Map<String, String>> readSecrets(JsonNode root, String passphrase) {
        JsonNode secrets = root.get("secrets");
        if (secrets == null || secrets.isNull()) {
            return Map.of();
        }
        if (passphrase == null || passphrase.isEmpty()) {
            throw ApiException.badRequest("IMPORT_PASSPHRASE_REQUIRED", "该导出文件包含加密的密码，请输入导出密码。");
        }
        try {
            byte[] salt = Base64.getDecoder().decode(secrets.path("salt").asText(""));
            byte[] iv = Base64.getDecoder().decode(secrets.path("iv").asText(""));
            byte[] data = Base64.getDecoder().decode(secrets.path("data").asText(""));
            SecretKey key = deriveKey(passphrase, salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(data);
            JsonNode payload = mapper.readTree(new String(plain, StandardCharsets.UTF_8));
            Map<String, Map<String, String>> result = new HashMap<>();
            for (JsonNode node : payload) {
                Map<String, String> entry = new HashMap<>();
                entry.put("password", node.path("password").asText(""));
                entry.put("passphrase", node.path("passphrase").asText(""));
                result.put(node.path("key").asText(""), entry);
            }
            return result;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badRequest("IMPORT_PASSPHRASE_INVALID", "导出密码不正确或文件已损坏。");
        }
    }

    private static SecretKey deriveKey(String passphrase, byte[] salt) throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance(KDF_ALGORITHM);
        PBEKeySpec spec = new PBEKeySpec(passphrase.toCharArray(), salt, KDF_ITERATIONS, KEY_BITS);
        byte[] keyBytes = factory.generateSecret(spec).getEncoded();
        spec.clearPassword();
        return new SecretKeySpec(keyBytes, "AES");
    }
}

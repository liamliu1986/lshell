package com.lshell.service;

import com.lshell.config.AppProperties;
import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.dto.ConnectionDtos.ConnectionRequest;
import com.lshell.model.AuthType;
import com.lshell.security.SecretCipher;
import com.lshell.store.AppStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FinalShellImporterTest {

    /** Encrypts plaintext with FinalShell's format (used only to build test fixtures). */
    private static String encryptLikeFinalShell(String plain, byte[] head) throws Exception {
        byte[] key = FinalShellCrypto.deriveDesKey(head);
        Cipher cipher = Cipher.getInstance("DES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "DES"));
        byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] combined = new byte[head.length + encrypted.length];
        System.arraycopy(head, 0, combined, 0, head.length);
        System.arraycopy(encrypted, 0, combined, head.length, encrypted.length);
        return Base64.getEncoder().encodeToString(combined);
    }

    @Test
    void decryptsFinalShellPasswords() throws Exception {
        byte[] head = {0x12, 0x34, 0x56, 0x78, (byte) 0x9a, (byte) 0xbc, (byte) 0xde, (byte) 0xf0};
        String cipherText = encryptLikeFinalShell("devops.1234-中文", head);
        assertEquals("devops.1234-中文", FinalShellCrypto.decrypt(cipherText));
        assertEquals("", FinalShellCrypto.decrypt(""));
        assertEquals("", FinalShellCrypto.decrypt(null));
        // Invalid ciphertext should surface a friendly error rather than garbage.
        com.lshell.common.ApiException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.lshell.common.ApiException.class, () -> FinalShellCrypto.decrypt("not-valid-ciphertext"));
        assertEquals("FINALSHELL_PASSWORD_INVALID", ex.getCode());
    }

    @Test
    void importsFoldersConnectionsPasswordsAndSkipsUnsupported(@TempDir Path dir) throws Exception {
        Path dataDir = dir.resolve("data");
        AppProperties props = new AppProperties();
        props.setDataDir(dataDir);
        AppStore store = new AppStore(props, AppStore.createMapper());
        SecretCipher cipher = new SecretCipher(props);
        ConnectionService service = new ConnectionService(store, cipher);

        // An existing connection that duplicates one from FinalShell must be skipped.
        service.create(new ConnectionRequest("dup-box", "10.9.9.9", 22, "root", AuthType.PASSWORD, "keep-pw",
                null, null, null, "默认", null));

        Path connDir = dir.resolve("finalshell").resolve("conn");
        Files.createDirectories(connDir.resolve("f1"));
        Files.createDirectories(connDir.resolve("f1").resolve("f2"));
        Files.createDirectories(connDir.resolve("f3"));
        Files.createDirectories(connDir.resolve("deleted"));
        Files.writeString(connDir.resolve("f1").resolve("folder.json"),
                "{\"id\":\"f1\",\"name\":\"生产环境\",\"parent_id\":\"root\",\"delete_time\":0}");
        Files.writeString(connDir.resolve("f1").resolve("f2").resolve("folder.json"),
                "{\"id\":\"f2\",\"name\":\"电商\",\"parent_id\":\"f1\",\"delete_time\":0}");
        Files.writeString(connDir.resolve("f3").resolve("folder.json"),
                "{\"id\":\"f3\",\"name\":\"空目录\",\"parent_id\":\"root\",\"delete_time\":0}");
        Files.writeString(connDir.resolve("deleted").resolve("folder.json"),
                "{\"id\":\"deleted\",\"name\":\"回收站目录\",\"parent_id\":\"root\",\"delete_time\":123}");

        byte[] head1 = {0x21, 0x11, 0x32, 0x43, 0x54, 0x65, 0x76, (byte) 0x87};
        byte[] head2 = {0x01, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88};
        String pw1 = encryptLikeFinalShell("prod-pass-1", head1);
        String pw2 = encryptLikeFinalShell("root-pass-2", head2);
        String pw3 = encryptLikeFinalShell("dup-secret", head1);

        writeConnectConfig(connDir.resolve("f1").resolve("f2").resolve("aaa_connect_config.json"),
                "{\"id\":\"aaa\",\"name\":\"shop-web\",\"host\":\"10.1.2.3\",\"port\":22,\"user_name\":\"deploy\","
                        + "\"password\":\"" + pw1 + "\",\"parent_id\":\"f2\",\"conection_type\":100,"
                        + "\"authentication_type\":1,\"description\":\"电商前端\",\"delete_time\":0}");
        writeConnectConfig(connDir.resolve("root_connect_config.json"),
                "{\"id\":\"rootconn\",\"name\":\"root-box\",\"host\":\"10.1.2.4\",\"port\":2222,\"user_name\":\"root\","
                        + "\"password\":\"" + pw2 + "\",\"parent_id\":\"root\",\"conection_type\":100,"
                        + "\"authentication_type\":1,\"description\":\"\",\"delete_time\":0}");
        writeConnectConfig(connDir.resolve("rdp_connect_config.json"),
                "{\"id\":\"rdp\",\"name\":\"win-rdp\",\"host\":\"10.1.2.5\",\"port\":3389,\"user_name\":\"administrator\","
                        + "\"password\":\"" + pw2 + "\",\"parent_id\":\"root\",\"conection_type\":101,"
                        + "\"authentication_type\":1,\"delete_time\":0}");
        writeConnectConfig(connDir.resolve("dup_connect_config.json"),
                "{\"id\":\"dup\",\"name\":\"dup-box\",\"host\":\"10.9.9.9\",\"port\":22,\"user_name\":\"root\","
                        + "\"password\":\"" + pw3 + "\",\"parent_id\":\"root\",\"conection_type\":100,"
                        + "\"authentication_type\":1,\"delete_time\":0}");
        writeConnectConfig(connDir.resolve("bin_connect_config.json"),
                "{\"id\":\"bin\",\"name\":\"deleted-conn\",\"host\":\"10.1.2.6\",\"port\":22,\"user_name\":\"root\","
                        + "\"password\":\"" + pw2 + "\",\"parent_id\":\"root\",\"conection_type\":100,"
                        + "\"authentication_type\":1,\"delete_time\":99}");

        FinalShellImporter.ImportResult result = new FinalShellImporter().importConnections(service, connDir);
        assertEquals(2, result.importedConnections());
        assertEquals(3, result.importedFolders());
        assertEquals(2, result.skippedConnections()); // RDP + duplicate
        assertEquals(0, result.skippedFolders());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("非 SSH")));

        // Folder tree is materialized including the empty folder, but the deleted folder is ignored.
        java.util.List<String> folders = service.listFolders();
        assertTrue(folders.contains("生产环境"));
        assertTrue(folders.contains("生产环境/电商"));
        assertTrue(folders.contains("空目录"));
        assertFalse(folders.contains("回收站目录"));

        // Passwords are decrypted and re-encrypted with Lshell's workspace key.
        java.util.List<ConnectionDto> all = service.list();
        assertEquals(3, all.size()); // dup-box (existing) + shop-web + root-box
        ConnectionDto shop = all.stream().filter(c -> c.name().equals("shop-web")).findFirst().orElseThrow();
        assertEquals("10.1.2.3", shop.host());
        assertEquals("deploy", shop.username());
        assertEquals("生产环境/电商", shop.group());
        assertEquals("电商前端", shop.description());
        assertEquals("prod-pass-1", service.runtime(shop.id()).password());

        ConnectionDto rootBox = all.stream().filter(c -> c.name().equals("root-box")).findFirst().orElseThrow();
        assertEquals(2222, rootBox.port());
        assertEquals("默认", rootBox.group());
        assertEquals("root-pass-2", service.runtime(rootBox.id()).password());

        // Existing duplicate is untouched.
        ConnectionDto dup = all.stream().filter(c -> c.name().equals("dup-box")).findFirst().orElseThrow();
        assertEquals("keep-pw", service.runtime(dup.id()).password());

        String stored = Files.readString(dataDir.resolve("lshell.json"), StandardCharsets.UTF_8);
        assertFalse(stored.contains("prod-pass-1"));
        assertFalse(stored.contains("root-pass-2"));
    }

    private static void writeConnectConfig(Path path, String json) throws Exception {
        Files.createDirectories(path.getParent());
        Files.writeString(path, json, StandardCharsets.UTF_8);
    }
}

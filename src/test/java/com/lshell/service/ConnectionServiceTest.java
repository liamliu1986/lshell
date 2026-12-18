package com.lshell.service;

import com.lshell.common.ApiException;
import com.lshell.config.AppProperties;
import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.dto.ConnectionDtos.ConnectionRequest;
import com.lshell.dto.ConnectionDtos.ImportResult;
import com.lshell.model.AuthType;
import com.lshell.model.HostKeyPolicy;
import com.lshell.security.SecretCipher;
import com.lshell.store.AppStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionServiceTest {

    private static AppProperties props(Path dir) {
        AppProperties p = new AppProperties();
        p.setDataDir(dir);
        return p;
    }

    private static ConnectionService service(Path dir) {
        AppProperties p = props(dir);
        return new ConnectionService(new AppStore(p, AppStore.createMapper()), new SecretCipher(p));
    }

    private static ConnectionRequest request(String name, String password) {
        return new ConnectionRequest(name, "10.0.0.8", 22, "root", AuthType.PASSWORD, password,
                null, null, null, null, null);
    }

    @Test
    void createsConnectionWithDefaultsAndEncryptsPasswordAtRest(@TempDir Path dir) throws Exception {
        ConnectionService service = service(dir);
        ConnectionDto dto = service.create(request("  web-1  ", "s3cret!"));
        assertEquals("web-1", dto.name());
        assertEquals("10.0.0.8", dto.host());
        assertEquals(22, dto.port());
        assertEquals("默认", dto.group());
        assertEquals(HostKeyPolicy.ACCEPT_NEW, dto.hostKeyPolicy());
        assertTrue(dto.hasPassword());
        assertNull(dto.lastConnectedAt());

        String json = Files.readString(dir.resolve("lshell.json"));
        assertFalse(json.contains("s3cret!"));
        assertTrue(json.contains("enc:v1:"));

        ConnectionService.ConnectionRuntime runtime = service.runtime(dto.id());
        assertEquals("s3cret!", runtime.password());
        assertEquals("root", runtime.username());

        service.markConnected(dto.id());
        assertNotNull(service.get(dto.id()).lastConnectedAt());
    }

    @Test
    void validatesRequiredFieldsAndPort(@TempDir Path dir) {
        ConnectionService service = service(dir.resolve("validation"));
        assertEquals("CONNECTION_INVALID", assertThrows(ApiException.class, () -> service.create(null)).getCode());
        assertEquals("CONNECTION_NAME_REQUIRED", assertThrows(ApiException.class,
                () -> service.create(new ConnectionRequest(" ", "h", 22, "u", AuthType.PASSWORD, "p", null, null, null, null, null))).getCode());
        assertEquals("CONNECTION_HOST_REQUIRED", assertThrows(ApiException.class,
                () -> service.create(new ConnectionRequest("n", "", 22, "u", AuthType.PASSWORD, "p", null, null, null, null, null))).getCode());
        assertEquals("CONNECTION_PORT_INVALID", assertThrows(ApiException.class,
                () -> service.create(new ConnectionRequest("n", "h", 0, "u", AuthType.PASSWORD, "p", null, null, null, null, null))).getCode());
        assertEquals("CONNECTION_PORT_INVALID", assertThrows(ApiException.class,
                () -> service.create(new ConnectionRequest("n", "h", 70000, "u", AuthType.PASSWORD, "p", null, null, null, null, null))).getCode());
        assertEquals("CONNECTION_USER_REQUIRED", assertThrows(ApiException.class,
                () -> service.create(new ConnectionRequest("n", "h", 22, " ", AuthType.PASSWORD, "p", null, null, null, null, null))).getCode());
        assertEquals("SSH_PASSWORD_REQUIRED", assertThrows(ApiException.class,
                () -> service.create(new ConnectionRequest("n", "h", 22, "u", AuthType.PASSWORD, null, null, null, null, null, null))).getCode());
        assertEquals("SSH_KEY_REQUIRED", assertThrows(ApiException.class,
                () -> service.create(new ConnectionRequest("n", "h", 22, "u", AuthType.PRIVATE_KEY, null, " ", null, null, null, null))).getCode());
    }

    @Test
    void secretUpdateSemanticsPreserveClearReplaceAndRollback(@TempDir Path dir) {
        ConnectionService service = service(dir);
        ConnectionDto created = service.create(request("box", "first-pass"));

        // null preserves the stored password
        ConnectionDto kept = service.update(created.id(), request("box-renamed", null));
        assertEquals("box-renamed", kept.name());
        assertEquals("first-pass", service.runtime(created.id()).password());

        // non-empty replaces
        service.update(created.id(), request("box-renamed", "second-pass"));
        assertEquals("second-pass", service.runtime(created.id()).password());

        // empty clears the password, which is invalid for PASSWORD auth -> rollback
        ApiException ex = assertThrows(ApiException.class, () -> service.update(created.id(), request("should-not-stick", "")));
        assertEquals("SSH_PASSWORD_REQUIRED", ex.getCode());
        ConnectionDto afterFailure = service.get(created.id());
        assertEquals("box-renamed", afterFailure.name());
        assertEquals("second-pass", service.runtime(created.id()).password());

        // clearing is allowed when switching to private key auth
        ConnectionRequest keyRequest = new ConnectionRequest("box-key", "10.0.0.8", 22, "root",
                AuthType.PRIVATE_KEY, "", "~/.ssh/id_ed25519", "key-pass", HostKeyPolicy.STRICT, "prod", "desc");
        ConnectionDto converted = service.update(created.id(), keyRequest);
        assertEquals(AuthType.PRIVATE_KEY, converted.authType());
        assertFalse(converted.hasPassword());
        assertTrue(converted.hasPassphrase());
        assertEquals("~/.ssh/id_ed25519", converted.privateKeyPath());
        assertEquals("prod", converted.group());
        assertEquals("desc", converted.description());
        assertEquals("key-pass", service.runtime(created.id()).passphrase());
        assertNull(service.runtime(created.id()).password());
    }

    @Test
    void deletesAndRejectsUnknownIds(@TempDir Path dir) {
        ConnectionService service = service(dir);
        ConnectionDto created = service.create(request("temp", "pw"));
        service.delete(created.id());
        assertTrue(service.list().isEmpty());
        assertEquals("CONNECTION_NOT_FOUND", assertThrows(ApiException.class, () -> service.delete(created.id())).getCode());
        assertEquals("CONNECTION_NOT_FOUND", assertThrows(ApiException.class, () -> service.get("missing")).getCode());
    }

    @Test
    void importsSshConfigAndSkipsDuplicates(@TempDir Path dir) throws Exception {
        String previousHome = System.getProperty("user.home");
        Path fakeHome = dir.resolve("home");
        Files.createDirectories(fakeHome.resolve(".ssh"));
        Files.writeString(fakeHome.resolve(".ssh").resolve("config"), """
                Host alpha
                    HostName alpha.example.com
                    User alice
                    Port 2201
                Host beta
                    HostName beta.example.com
                    IdentityFile ~/.ssh/id_rsa
                Host *
                    User ignored
                """);
        try {
            System.setProperty("user.home", fakeHome.toString());
            ConnectionService service = service(dir.resolve("data"));
            ImportResult first = service.importSshConfig();
            assertEquals(2, first.imported());
            assertEquals(0, first.skipped());
            assertEquals(java.util.List.of("alpha", "beta"), first.importedNames());
            ConnectionDto alpha = service.list().stream().filter(c -> c.name().equals("alpha")).findFirst().orElseThrow();
            assertEquals(2201, alpha.port());
            assertEquals("alice", alpha.username());
            assertEquals(AuthType.PASSWORD, alpha.authType());
            ConnectionDto beta = service.list().stream().filter(c -> c.name().equals("beta")).findFirst().orElseThrow();
            assertEquals(AuthType.PRIVATE_KEY, beta.authType());
            assertTrue(beta.privateKeyPath().endsWith("id_rsa"));
            assertEquals("SSH Config", beta.group());

            ImportResult second = service.importSshConfig();
            assertEquals(0, second.imported());
            assertEquals(2, second.skipped());
            assertTrue(service.listFolders().contains("SSH Config"));
        } finally {
            System.setProperty("user.home", previousHome);
        }
    }

    private static ConnectionRequest requestIn(String name, String group) {
        return new ConnectionRequest(name, "10.0.0.8", 22, "root", AuthType.PASSWORD, "pw",
                null, null, null, group, null);
    }

    @Test
    void supportsDirectoryTreeFoldersAndMovesConnections(@TempDir Path dir) {
        ConnectionService service = service(dir);
        ConnectionDto rootConn = service.create(request("root-box", "pw"));
        assertEquals("默认", rootConn.group());
        assertTrue(service.listFolders().isEmpty());

        // Creating a nested directory also materializes its ancestors.
        service.createFolder("生产环境/电商/Web");
        assertEquals(java.util.List.of("生产环境", "生产环境/电商", "生产环境/电商/Web"), service.listFolders());
        assertEquals("FOLDER_EXISTS", assertThrows(ApiException.class,
                () -> service.createFolder("生产环境/电商")).getCode());
        assertEquals("FOLDER_NAME_INVALID", assertThrows(ApiException.class,
                () -> service.createFolder("  ")).getCode());
        assertEquals("FOLDER_NAME_RESERVED", assertThrows(ApiException.class,
                () -> service.createFolder("默认/子目录")).getCode());
        assertEquals("FOLDER_NAME_INVALID", assertThrows(ApiException.class,
                () -> service.createFolder("生产/../坏")).getCode());
        assertEquals("FOLDER_NAME_TOO_LONG", assertThrows(ApiException.class,
                () -> service.createFolder("x".repeat(41))).getCode());

        // Connections with a nested group join the directory tree automatically.
        ConnectionDto api = service.create(requestIn("api", "生产环境\\电商\\API"));
        assertEquals("生产环境/电商/API", api.group());
        assertTrue(service.listFolders().contains("生产环境/电商/API"));
        assertEquals("FOLDER_NAME_RESERVED", assertThrows(ApiException.class,
                () -> service.create(requestIn("bad", "默认/子"))).getCode());

        // Moving a root connection into a new path creates the path implicitly.
        service.moveConnection(rootConn.id(), "开发/测试");
        assertEquals("开发/测试", service.get(rootConn.id()).group());
        assertTrue(service.listFolders().contains("开发"));
        assertTrue(service.listFolders().contains("开发/测试"));
        service.moveConnection(rootConn.id(), "默认");
        assertEquals("默认", service.get(rootConn.id()).group());

        // Renaming a directory moves descendants and connections, keeping the parent.
        service.renameFolder("生产环境/电商", "商城");
        java.util.List<String> renamed = service.listFolders();
        assertTrue(renamed.contains("生产环境/商城"));
        assertTrue(renamed.contains("生产环境/商城/Web"));
        assertTrue(renamed.contains("生产环境/商城/API"));
        assertFalse(renamed.contains("生产环境/电商"));
        assertFalse(renamed.contains("生产环境/电商/Web"));
        assertEquals("生产环境/商城/API", service.get(api.id()).group());
        service.createFolder("生产环境/旧目录");
        assertEquals("FOLDER_EXISTS", assertThrows(ApiException.class,
                () -> service.renameFolder("生产环境/商城", "旧目录")).getCode());
        // Renaming to the same name is a no-op.
        service.renameFolder("生产环境/商城", "商城");
        assertTrue(service.listFolders().contains("生产环境/商城/API"));
        assertEquals("FOLDER_NAME_INVALID", assertThrows(ApiException.class,
                () -> service.renameFolder("生产环境/商城", "a/b")).getCode());
        assertEquals("FOLDER_NAME_INVALID", assertThrows(ApiException.class,
                () -> service.renameFolder("", "x")).getCode());

        // Deleting a directory subtree moves its connections to the parent directory.
        ConnectionDto temp = service.create(requestIn("tmp", "生产环境/商城/临时"));
        service.deleteFolder("生产环境/商城/临时");
        assertEquals("生产环境/商城", service.get(temp.id()).group());
        assertFalse(service.listFolders().contains("生产环境/商城/临时"));
        service.deleteFolder("生产环境");
        assertEquals("默认", service.get(api.id()).group());
        assertEquals("默认", service.get(temp.id()).group());
        assertFalse(service.listFolders().stream().anyMatch(f -> f.startsWith("生产环境")));
        assertTrue(service.listFolders().contains("开发/测试"));
    }
}

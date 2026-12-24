package com.scterm.service;

import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;
import com.scterm.dto.ConnectionDtos.ConnectionDto;
import com.scterm.model.AuthType;
import com.scterm.model.HostKeyPolicy;
import com.scterm.security.SecretCipher;
import com.scterm.store.AppStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionTransferServiceTest {

    private record Fixture(ConnectionService service, AppProperties properties) {
    }

    private static Fixture fixture(Path dir) {
        AppProperties props = new AppProperties();
        props.setDataDir(dir);
        AppStore store = new AppStore(props, AppStore.createMapper());
        ConnectionService service = new ConnectionService(store, new SecretCipher(props));
        return new Fixture(service, props);
    }

    private static void seed(ConnectionService service) {
        service.createFolder("生产环境");
        service.createFolder("生产环境/电商");
        service.create(new com.scterm.dto.ConnectionDtos.ConnectionRequest(
                "Web-01", "10.0.0.11", 22, "root", AuthType.PASSWORD, "s3cret-pw", null, null,
                HostKeyPolicy.ACCEPT_NEW, "生产环境/电商", "电商前端", "修改前必须备份"));
        service.create(new com.scterm.dto.ConnectionDtos.ConnectionRequest(
                "DB-01", "10.0.0.12", 2222, "dba", AuthType.PASSWORD, "db-pw", null, null,
                HostKeyPolicy.ACCEPT_NEW, null, null));
    }

    @Test
    void exportsAndImportsWithoutSecrets(@TempDir Path dir) {
        Fixture source = fixture(dir.resolve("a"));
        seed(source.service());
        ConnectionTransferService transfer = new ConnectionTransferService();

        String json = transfer.exportToJson(source.service(),
                new ConnectionTransferService.ExportOptions(false, null));
        assertTrue(json.contains("\"format\" : \"scterm-connections\""));
        assertTrue(json.contains("\"version\" : 1"));
        assertFalse(json.contains("\"secrets\""));
        assertFalse(json.contains("s3cret-pw"));

        Fixture target = fixture(dir.resolve("b"));
        ConnectionTransferService.ImportSummary summary =
                transfer.importFromJson(target.service(), json, null);
        assertEquals(2, summary.importedConnections());
        assertTrue(summary.importedFolders() >= 2);
        assertEquals(0, summary.skipped());

        ConnectionDto web = target.service().list().stream()
                .filter(c -> c.name().equals("Web-01")).findFirst().orElseThrow();
        assertEquals("10.0.0.11", web.host());
        assertEquals(22, web.port());
        assertEquals("root", web.username());
        assertEquals("生产环境/电商", web.group());
        assertEquals("电商前端", web.description());
        assertEquals("修改前必须备份", web.aiRules());
        assertFalse(web.hasPassword());

        ConnectionDto db = target.service().list().stream()
                .filter(c -> c.name().equals("DB-01")).findFirst().orElseThrow();
        assertEquals(2222, db.port());
        assertTrue(target.service().listFolders().contains("生产环境/电商"));
    }

    @Test
    void exportsAndImportsSecretsWithPassphrase(@TempDir Path dir) {
        Fixture source = fixture(dir.resolve("a"));
        seed(source.service());
        ConnectionTransferService transfer = new ConnectionTransferService();

        String json = transfer.exportToJson(source.service(),
                new ConnectionTransferService.ExportOptions(true, "export-pass"));
        assertTrue(json.contains("\"secrets\""));
        assertTrue(json.contains("PBKDF2-HMAC-SHA256"));
        assertFalse(json.contains("s3cret-pw"));

        Fixture target = fixture(dir.resolve("b"));
        ApiException wrong = assertThrows(ApiException.class,
                () -> transfer.importFromJson(target.service(), json, "wrong-pass"));
        assertEquals("IMPORT_PASSPHRASE_INVALID", wrong.getCode());

        ApiException missing = assertThrows(ApiException.class,
                () -> transfer.importFromJson(target.service(), json, null));
        assertEquals("IMPORT_PASSPHRASE_REQUIRED", missing.getCode());

        ConnectionTransferService.ImportSummary summary =
                transfer.importFromJson(target.service(), json, "export-pass");
        assertEquals(2, summary.importedConnections());
        ConnectionDto web = target.service().list().stream()
                .filter(c -> c.name().equals("Web-01")).findFirst().orElseThrow();
        assertEquals("s3cret-pw", target.service().runtime(web.id()).password());
    }

    @Test
    void writesAndReadsExportFile(@TempDir Path dir) throws Exception {
        Fixture source = fixture(dir.resolve("a"));
        seed(source.service());
        ConnectionTransferService transfer = new ConnectionTransferService();
        Path target = dir.resolve("export").resolve("scterm-connections.json");

        ConnectionTransferService.ExportSummary summary = transfer.exportTo(source.service(), target,
                new ConnectionTransferService.ExportOptions(false, null));
        assertEquals(2, summary.connections());
        assertTrue(summary.folders() >= 2);
        assertTrue(Files.isRegularFile(target));
        String json = Files.readString(target, StandardCharsets.UTF_8);
        assertTrue(json.contains("scterm-connections"));

        Fixture restored = fixture(dir.resolve("b"));
        ConnectionTransferService.ImportSummary imported =
                transfer.importFrom(restored.service(), target, null);
        assertEquals(2, imported.importedConnections());
    }

    @Test
    void importsLegacyLshellFormat(@TempDir Path dir) {
        Fixture target = fixture(dir.resolve("legacy-target"));
        String legacy = """
                {
                  "format": "lshell-connections",
                  "version": 1,
                  "folders": ["旧目录"],
                  "connections": [
                    {
                      "name": "Legacy-Web",
                      "host": "192.0.2.10",
                      "port": 22,
                      "username": "ops",
                      "authType": "PASSWORD",
                      "group": "旧目录",
                      "hostKeyPolicy": "ACCEPT_NEW"
                    }
                  ]
                }
                """;
        ConnectionTransferService.ImportSummary summary =
                new ConnectionTransferService().importFromJson(target.service(), legacy, null);
        assertEquals(1, summary.importedConnections());
        ConnectionDto connection = target.service().list().getFirst();
        assertEquals("Legacy-Web", connection.name());
        assertEquals("192.0.2.10", connection.host());
        assertEquals("旧目录", connection.group());
    }

    @Test
    void skipsDuplicatesAndRejectsForeignFiles(@TempDir Path dir) {
        Fixture source = fixture(dir.resolve("a"));
        seed(source.service());
        ConnectionTransferService transfer = new ConnectionTransferService();
        String json = transfer.exportToJson(source.service(),
                new ConnectionTransferService.ExportOptions(false, null));

        Fixture target = fixture(dir.resolve("b"));
        transfer.importFromJson(target.service(), json, null);
        ConnectionTransferService.ImportSummary second = transfer.importFromJson(target.service(), json, null);
        assertEquals(0, second.importedConnections());
        assertEquals(2, second.skipped());

        ApiException invalid = assertThrows(ApiException.class,
                () -> transfer.importFromJson(target.service(), "{\"format\":\"other-tool\"}", null));
        assertEquals("IMPORT_FORMAT_INVALID", invalid.getCode());

        ApiException broken = assertThrows(ApiException.class,
                () -> transfer.importFromJson(target.service(), "not-json", null));
        assertEquals("IMPORT_PARSE_FAILED", broken.getCode());
        assertNotNull(broken.getMessage());
    }
}

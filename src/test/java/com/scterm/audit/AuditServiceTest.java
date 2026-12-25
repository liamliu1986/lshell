package com.scterm.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scterm.store.AppStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditServiceTest {

    @TempDir
    Path tempDir;

    private AuditRecord record(String id, long time, String connectionId, String connectionName,
                               String command, String risk, String status, String approval,
                               Integer exitCode, Boolean known, Long duration, Integer outputLength) {
        return new AuditRecord(id, time, connectionId, connectionName, "session-1", "call-1",
                command, risk, risk + " 标签", List.of("原因一"), false, approval, status,
                exitCode, known, false, duration, outputLength, false, null);
    }

    @Test
    void appendsReadsAndFiltersRecords() {
        AuditService service = new AuditService(tempDir, AppStore.createMapper());
        service.record(record("a", 1000, "c1", "Web-1", "df -h", "L0", "SUCCESS",
                "APPROVED_ONCE", 0, true, 120L, 88));
        service.record(record("b", 2000, "c2", "DB-1", "systemctl restart nginx", "L3",
                "SUCCESS", "APPROVED_EXTRA_CONFIRM", 0, true, 340L, 12));
        service.record(record("c", 3000, "c1", "Web-1", "cat /etc/shadow", "L1",
                "REJECTED", "REJECTED", null, false, null, null));

        List<AuditRecord> all = service.list();
        assertEquals(3, all.size());
        assertEquals("c", all.get(0).id(), "应按时间倒序");

        assertEquals(2, service.query("c1", null, null, null, 100).size());
        assertEquals(1, service.query(null, "L3", null, null, 100).size());
        assertEquals(1, service.query(null, null, "REJECTED", null, 100).size());
        assertEquals(1, service.query(null, null, null, "shadow", 100).size());
        assertEquals(0, service.query("missing", null, null, null, 100).size());
        assertEquals(2, service.query(null, null, null, "  ", 2).size());
        assertEquals(1, service.query(null, null, null, null, 1500L, 2500L, 100).size());
        assertEquals(2, service.query(null, null, null, null, 2000L, null, 100).size());
    }

    @Test
    void exportsMarkdownAndJsonWithoutOutputBody() {
        AuditService service = new AuditService(tempDir, AppStore.createMapper());
        service.record(record("a", 1000, "c1", "Web|生产", "df -h", "L0", "SUCCESS",
                "APPROVED_ONCE", 0, true, 120L, 88));

        List<AuditRecord> records = service.query(null, null, null, null, 10);
        String markdown = service.toMarkdown(records);
        String json = service.toJson(records);

        assertTrue(markdown.contains("Smartchat Term 命令审计报告"));
        assertTrue(markdown.contains("df -h"));
        assertTrue(markdown.contains("Web\\|生产"));
        assertTrue(markdown.contains("APPROVED_ONCE"));
        assertFalse(markdown.contains("secret-output-body"));

        assertTrue(json.contains("\"format\" : \"scterm-command-audit\""));
        assertTrue(json.contains("\"command\" : \"df -h\""));
        assertFalse(json.contains("secret-output-body"));
    }

    @Test
    void skipsCorruptTrailingLineAndContinuesAppending() throws Exception {
        AuditService service = new AuditService(tempDir, AppStore.createMapper());
        service.record(record("a", 1000, "c1", "Web-1", "uptime", "L0", "SUCCESS",
                "APPROVED_ONCE", 0, true, 10L, 5));
        Path file = service.file();
        Files.writeString(file, "{broken json\n", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        service.record(record("b", 2000, "c1", "Web-1", "whoami", "L0", "SUCCESS",
                "APPROVED_ONCE", 0, true, 8L, 3));

        List<AuditRecord> records = service.list();
        assertEquals(2, records.size());
        assertEquals("b", records.get(0).id());
    }

    @Test
    void toleratesLegacyRowsMissingIdOrTimestamp() throws Exception {
        AuditService service = new AuditService(tempDir, AppStore.createMapper());
        Path file = service.file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"command\":\"legacy\"}\n", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        service.record(record("new", 2000, "c1", "Web-1", "uptime", "L0", "SUCCESS",
                "APPROVED_ONCE", 0, true, 10L, 5));

        List<AuditRecord> records = service.list();
        assertEquals(2, records.size());
        assertEquals("new", records.get(0).id());
    }

    @Test
    void recordsFileUploadMetadataWithoutScriptBody() {
        AuditService service = new AuditService(tempDir, AppStore.createMapper());
        AuditRecord upload = new AuditRecord(
                "upload-1", 4000, "c1", "Web-1", "s1", "upload-1",
                "上传脚本：/srv/check.sh", "FILE_TRANSFER", "脚本上传",
                List.of(), false,
                "UPLOAD_CONFIRMED", "SUCCESS", null, null, false, null,
                12, false, null, "FILE_UPLOAD",
                "correlation=upload-1; path=/srv/check.sh; sha256=abc; bytes=12; backup=/srv/check.old.sh");

        service.record(upload);
        List<AuditRecord> records = service.query(null, null, "SUCCESS", null,
                "check.sh", null, null, 10);
        List<AuditRecord> uploadsOnly = service.query(null, null, null, "FILE_UPLOAD",
                null, null, null, 10);

        assertEquals(1, records.size());
        assertEquals(1, uploadsOnly.size());
        assertEquals("FILE_UPLOAD", records.get(0).eventType());
        assertEquals("upload-1", records.get(0).toolCallId());
        assertTrue(records.get(0).detail().contains("correlation=upload-1"));
        assertTrue(records.get(0).detail().contains("backup=/srv/check.old.sh"));
        String markdown = service.toMarkdown(records);
        assertTrue(markdown.contains("FILE_UPLOAD"));
        assertTrue(markdown.contains("backup=/srv/check.old.sh"));
    }

    @Test
    void createsAuditFileInsideDataDirectory() {
        AuditService service = new AuditService(tempDir, new ObjectMapper());
        assertTrue(service.file().normalize().startsWith(tempDir.resolve("audit").normalize()));
    }
}

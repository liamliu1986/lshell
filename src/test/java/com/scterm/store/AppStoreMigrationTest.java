package com.scterm.store;

import com.scterm.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppStoreMigrationTest {

    @Test
    void copiesLegacyLshellWorkspaceIntoSctermDirectory(@TempDir Path temp) throws Exception {
        Path legacy = temp.resolve(".lshell");
        Path modern = temp.resolve(".scterm");
        Files.createDirectories(legacy.resolve("audit"));
        Files.writeString(legacy.resolve("lshell.json"), "{}", StandardCharsets.UTF_8);
        Files.write(legacy.resolve("master.key"), new byte[32]);
        Files.writeString(legacy.resolve("known_hosts"), "known", StandardCharsets.UTF_8);
        Files.writeString(legacy.resolve("audit").resolve("command-audit.jsonl"),
                "{\"event\":\"READY\"}\n", StandardCharsets.UTF_8);

        AppProperties properties = new AppProperties();
        properties.setDataDir(modern);
        new AppStore(properties, AppStore.createMapper());

        assertTrue(Files.isRegularFile(modern.resolve("scterm.json")));
        assertTrue(Files.isRegularFile(modern.resolve("master.key")));
        assertTrue(Files.isRegularFile(modern.resolve("known_hosts")));
        assertTrue(Files.isRegularFile(modern.resolve("audit").resolve("command-audit.jsonl")));
        assertEquals("{}", Files.readString(modern.resolve("scterm.json"), StandardCharsets.UTF_8));
        // The legacy directory must remain untouched for downgrades/backups.
        assertTrue(Files.isRegularFile(legacy.resolve("lshell.json")));
    }
}

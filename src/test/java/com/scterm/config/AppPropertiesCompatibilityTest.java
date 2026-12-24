package com.scterm.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppPropertiesCompatibilityTest {

    @Test
    void readsLegacySystemPropertiesWhenNewOnesAreAbsent() {
        System.clearProperty("scterm.dataDir");
        System.clearProperty("scterm.connectTimeoutMs");
        System.setProperty("lshell.dataDir", "target/legacy-lshell-data");
        System.setProperty("lshell.connectTimeoutMs", "1234");
        try {
            AppProperties properties = AppProperties.load();
            String dataDir = properties.getDataDir().toString().replace('\\', '/');
            assertTrue(dataDir.endsWith("target/legacy-lshell-data"), dataDir);
            assertEquals(1234, properties.getConnectTimeoutMs());
        } finally {
            System.clearProperty("lshell.dataDir");
            System.clearProperty("lshell.connectTimeoutMs");
        }
    }
}

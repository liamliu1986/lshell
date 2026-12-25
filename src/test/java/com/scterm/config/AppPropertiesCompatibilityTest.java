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

    @Test
    void readsAiToolRoundLimitAndClampsToSafeRange() {
        System.setProperty("scterm.aiMaxToolRounds", "0");
        try {
            assertEquals(10, AppProperties.load().getAiMaxToolRounds());
        } finally {
            System.clearProperty("scterm.aiMaxToolRounds");
        }

        System.setProperty("scterm.aiMaxToolRounds", "999");
        try {
            assertEquals(100, AppProperties.load().getAiMaxToolRounds());
        } finally {
            System.clearProperty("scterm.aiMaxToolRounds");
        }

        System.setProperty("lshell.aiMaxToolRounds", "12");
        try {
            assertEquals(12, AppProperties.load().getAiMaxToolRounds());
        } finally {
            System.clearProperty("lshell.aiMaxToolRounds");
        }
    }
}

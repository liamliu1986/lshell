package com.scterm.config;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Application settings for the desktop client. Loaded from environment
 * variables / system properties with sensible defaults so the app can run
 * directly from a jar without external configuration files.
 */
public class AppProperties {

    private Path dataDir = defaultDataDir();
    private int connectTimeoutMs = 12_000;
    private int execDefaultTimeoutSeconds = 60;
    private int execMaxOutputChars = 30_000;
    private int execMaxOutputBytes = 262_144;
    private int aiMaxToolRounds = 50;

    public static AppProperties load() {
        AppProperties p = new AppProperties();
        String dataDir = firstSetting(
                "scterm.dataDir", "SCTERM_DATA_DIR",
                "lshell.dataDir", "LSHELL_DATA_DIR");
        if (dataDir != null && !dataDir.isBlank()) {
            p.setDataDir(Paths.get(dataDir.trim()));
        }
        Integer connectTimeout = intSetting(
                "scterm.connectTimeoutMs", "SCTERM_CONNECT_TIMEOUT_MS",
                "lshell.connectTimeoutMs", "LSHELL_CONNECT_TIMEOUT_MS");
        if (connectTimeout != null && connectTimeout > 0) {
            p.setConnectTimeoutMs(connectTimeout);
        }
        Integer execTimeout = intSetting(
                "scterm.execDefaultTimeoutSeconds", "SCTERM_EXEC_TIMEOUT_SECONDS",
                "lshell.execDefaultTimeoutSeconds", "LSHELL_EXEC_TIMEOUT_SECONDS");
        if (execTimeout != null && execTimeout > 0) {
            p.setExecDefaultTimeoutSeconds(execTimeout);
        }
        Integer aiToolRounds = intSetting(
                "scterm.aiMaxToolRounds", "SCTERM_AI_MAX_TOOL_ROUNDS",
                "lshell.aiMaxToolRounds", "LSHELL_AI_MAX_TOOL_ROUNDS");
        if (aiToolRounds != null) {
            p.setAiMaxToolRounds(aiToolRounds);
        }
        return p;
    }

    private static Path defaultDataDir() {
        return Paths.get(System.getProperty("user.home"), ".scterm");
    }

    private static String firstSetting(String... keys) {
        for (int i = 0; i + 1 < keys.length; i += 2) {
            String value = setting(keys[i], keys[i + 1]);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String setting(String systemProperty, String envVariable) {
        String value = System.getProperty(systemProperty);
        if (value == null || value.isBlank()) {
            value = System.getenv(envVariable);
        }
        return value;
    }

    private static Integer intSetting(String... keys) {
        String value = firstSetting(keys);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public Path getDataDir() {
        return dataDir;
    }

    public void setDataDir(Path dataDir) {
        this.dataDir = dataDir.toAbsolutePath().normalize();
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getExecDefaultTimeoutSeconds() {
        return execDefaultTimeoutSeconds;
    }

    public void setExecDefaultTimeoutSeconds(int execDefaultTimeoutSeconds) {
        this.execDefaultTimeoutSeconds = execDefaultTimeoutSeconds;
    }

    public int getExecMaxOutputChars() {
        return execMaxOutputChars;
    }

    public void setExecMaxOutputChars(int execMaxOutputChars) {
        this.execMaxOutputChars = execMaxOutputChars;
    }

    public int getExecMaxOutputBytes() {
        return execMaxOutputBytes;
    }

    public void setExecMaxOutputBytes(int execMaxOutputBytes) {
        this.execMaxOutputBytes = execMaxOutputBytes;
    }

    public int getAiMaxToolRounds() {
        return aiMaxToolRounds;
    }

    public void setAiMaxToolRounds(int aiMaxToolRounds) {
        this.aiMaxToolRounds = Math.max(10, Math.min(100, aiMaxToolRounds));
    }
}

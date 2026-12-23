package com.lshell.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lshell.store.AppStore;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateSupportTest {

    private final ObjectMapper mapper = AppStore.createMapper();

    @Test
    void comparesDottedNumericVersions() {
        assertTrue(UpdateSupport.isNewer("0.1.4", "0.1.3"));
        assertTrue(UpdateSupport.isNewer("v0.2.0", "0.1.9"));
        assertTrue(UpdateSupport.isNewer("0.1.10", "0.1.9"));
        assertTrue(UpdateSupport.isNewer("1.0.0", "0.99.99"));
        assertTrue(UpdateSupport.isNewer("0.1.3", "0.1"));
        assertTrue(UpdateSupport.isNewer("0.1.4-beta", "0.1.3"));
        assertFalse(UpdateSupport.isNewer("0.1.3", "0.1.3"));
        assertFalse(UpdateSupport.isNewer("v0.1.2", "0.1.3"));
        assertEquals(0, UpdateSupport.compareVersions("v0.1.3", "0.1.3.0"));
        assertEquals("1.2.3", UpdateSupport.normalizeVersion(" v1.2.3 "));
    }

    @Test
    void parsesReleaseAndSelectsPlatformAsset() throws Exception {
        String json = """
                {
                  "tag_name": "v0.2.0",
                  "name": "Lshell v0.2.0",
                  "body": "  ### 更新\\n- 新功能  ",
                  "html_url": "https://github.com/liamliu1986/lshell/releases/tag/v0.2.0",
                  "assets": [
                    {"name": "Lshell-Android-0.2.0.apk", "browser_download_url": "https://example.com/a.apk", "size": 4000000, "digest": "sha256:aaaa"},
                    {"name": "Lshell-Setup-0.2.0.exe", "browser_download_url": "https://example.com/s.exe", "size": 28000000, "digest": "sha256:bbbb"}
                  ]
                }
                """;
        JsonNode root = mapper.readTree(json);
        UpdateSupport.UpdateInfo windows = UpdateSupport.parseRelease(root, UpdateSupport.WINDOWS_ASSET_REGEX);
        assertEquals("0.2.0", windows.version());
        assertEquals("v0.2.0", windows.tag());
        assertEquals("### 更新\n- 新功能", windows.notes());
        assertEquals("Lshell-Setup-0.2.0.exe", windows.assetName());
        assertEquals("https://example.com/s.exe", windows.assetUrl());
        assertEquals(28000000L, windows.assetSize());
        assertEquals("sha256:bbbb", windows.assetDigest());

        UpdateSupport.UpdateInfo android = UpdateSupport.parseRelease(root, UpdateSupport.ANDROID_ASSET_REGEX);
        assertEquals("Lshell-Android-0.2.0.apk", android.assetName());
        assertEquals("https://example.com/a.apk", android.assetUrl());

        UpdateSupport.UpdateInfo missing = UpdateSupport.parseRelease(root, "nothing-.*\\.zip");
        assertNull(missing.assetName());
        assertNull(missing.assetUrl());
        assertNull(UpdateSupport.parseRelease(null, UpdateSupport.WINDOWS_ASSET_REGEX));
    }

    @Test
    void downloadUrlsPreferDirectThenMirrors() {
        String asset = "https://github.com/liamliu1986/lshell/releases/download/v0.1.3/Lshell-Android-0.1.3.apk";
        java.util.List<String> urls = UpdateSupport.downloadUrls(asset);
        assertEquals(asset, urls.get(0));
        assertTrue(urls.size() >= 2);
        assertTrue(urls.get(1).contains("gh-proxy"));
        assertTrue(urls.get(1).endsWith(asset));
        assertTrue(UpdateSupport.downloadUrls("  ").isEmpty());
        assertEquals(java.util.List.of("https://example.com/a.apk"),
                UpdateSupport.downloadUrls("https://example.com/a.apk"));
    }

    @Test
    void desktopVersionStaysInSyncWithReleaseMetadata() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"), StandardCharsets.UTF_8);
        String mavenVersion = firstMatch(pom,
                Pattern.compile("<artifactId>lshell</artifactId>\\s*<version>([^<]+)</version>"));
        assertEquals(UpdateSupport.CURRENT_VERSION, mavenVersion,
                "UpdateSupport.CURRENT_VERSION 必须与 pom.xml 同步");

        String gradle = Files.readString(Path.of("android/app/build.gradle.kts"), StandardCharsets.UTF_8);
        String androidVersion = firstMatch(gradle,
                Pattern.compile("val lshellVersion = \"([^\"]+)\""));
        assertEquals(UpdateSupport.CURRENT_VERSION, androidVersion,
                "UpdateSupport.CURRENT_VERSION 必须与 Android versionName 同步");
        assertFalse(UpdateSupport.isNewer(UpdateSupport.CURRENT_VERSION, UpdateSupport.CURRENT_VERSION));
    }

    private static String firstMatch(String text, Pattern pattern) {
        Matcher matcher = pattern.matcher(text);
        assertTrue(matcher.find(), () -> "版本元数据不匹配：" + pattern.pattern());
        return matcher.group(1);
    }

    @Test
    void verifiesSha256Digest() throws Exception {
        String hex = UpdateSupport.sha256Hex(new ByteArrayInputStream("lshell-update".getBytes(StandardCharsets.UTF_8)));
        assertEquals(64, hex.length());
        assertTrue(UpdateSupport.digestMatches(null, hex));
        assertTrue(UpdateSupport.digestMatches("", hex));
        assertTrue(UpdateSupport.digestMatches(hex, hex));
        assertTrue(UpdateSupport.digestMatches("sha256:" + hex.toUpperCase(), hex));
        assertFalse(UpdateSupport.digestMatches("sha256:" + "0".repeat(64), hex));
        assertFalse(UpdateSupport.digestMatches("sha256:" + hex, "deadbeef"));
    }
}

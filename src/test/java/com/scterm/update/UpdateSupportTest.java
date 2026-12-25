package com.scterm.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scterm.store.AppStore;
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
                  "name": "Scterm v0.2.0",
                  "body": "  ### 更新\\n- 新功能  ",
                  "html_url": "https://github.com/liamliu1986/scterm/releases/tag/v0.2.0",
                  "assets": [
                    {"name": "Scterm-Android-0.2.0.apk", "browser_download_url": "https://example.com/a.apk", "size": 4000000, "digest": "sha256:aaaa"},
                    {"name": "Scterm-Setup-0.2.0.exe", "browser_download_url": "https://example.com/s.exe", "size": 28000000, "digest": "sha256:bbbb"}
                  ]
                }
                """;
        JsonNode root = mapper.readTree(json);
        UpdateSupport.UpdateInfo windows = UpdateSupport.parseRelease(root, UpdateSupport.WINDOWS_ASSET_REGEX);
        assertEquals("0.2.0", windows.version());
        assertEquals("v0.2.0", windows.tag());
        assertEquals("### 更新\n- 新功能", windows.notes());
        assertEquals("Scterm-Setup-0.2.0.exe", windows.assetName());
        assertEquals("https://example.com/s.exe", windows.assetUrl());
        assertEquals(28000000L, windows.assetSize());
        assertEquals("sha256:bbbb", windows.assetDigest());

        UpdateSupport.UpdateInfo android = UpdateSupport.parseRelease(root, UpdateSupport.ANDROID_ASSET_REGEX);
        assertEquals("Scterm-Android-0.2.0.apk", android.assetName());
        assertEquals("https://example.com/a.apk", android.assetUrl());

        UpdateSupport.UpdateInfo missing = UpdateSupport.parseRelease(root, "nothing-.*\\.zip");
        assertNull(missing.assetName());
        assertNull(missing.assetUrl());
        assertNull(UpdateSupport.parseRelease(null, UpdateSupport.WINDOWS_ASSET_REGEX));
    }

    @Test
    void selectsLegacyLshellReleaseAssetsDuringTransition() throws Exception {
        String json = """
                {
                  "tag_name": "v0.5.0",
                  "assets": [
                    {"name": "Lshell-Android-0.5.0.apk", "browser_download_url": "https://example.com/old.apk", "size": 4162114},
                    {"name": "Lshell-Setup-0.5.0.exe", "browser_download_url": "https://example.com/old.exe", "size": 28866367}
                  ]
                }
                """;
        JsonNode root = mapper.readTree(json);
        assertEquals("Lshell-Setup-0.5.0.exe",
                UpdateSupport.parseRelease(root, UpdateSupport.WINDOWS_ASSET_REGEX).assetName());
        assertEquals("Lshell-Android-0.5.0.apk",
                UpdateSupport.parseRelease(root, UpdateSupport.ANDROID_ASSET_REGEX).assetName());
    }

    @Test
    void prefersNewSctermAssetWhenLegacyAliasAlsoExists() throws Exception {
        String json = """
                {
                  "tag_name": "v0.6.0",
                  "assets": [
                    {"name": "Lshell-Setup-0.6.0.exe", "browser_download_url": "https://example.com/legacy.exe"},
                    {"name": "Scterm-Setup-0.6.0.exe", "browser_download_url": "https://example.com/new.exe"}
                  ]
                }
                """;
        JsonNode root = mapper.readTree(json);
        UpdateSupport.UpdateInfo info = UpdateSupport.parseRelease(root, UpdateSupport.WINDOWS_ASSET_REGEX);
        assertEquals("Scterm-Setup-0.6.0.exe", info.assetName());
        assertEquals("https://example.com/new.exe", info.assetUrl());
    }

    @Test
    void downloadUrlsPreferDirectThenMirrors() {
        String asset = "https://github.com/liamliu1986/scterm/releases/download/v0.1.3/Scterm-Android-0.1.3.apk";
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
                Pattern.compile("<artifactId>scterm</artifactId>\\s*<version>([^<]+)</version>"));
        assertEquals(UpdateSupport.CURRENT_VERSION, mavenVersion,
                "UpdateSupport.CURRENT_VERSION 必须与 pom.xml 同步");

        String gradle = Files.readString(Path.of("android/app/build.gradle.kts"), StandardCharsets.UTF_8);
        String androidVersion = firstMatch(gradle,
                Pattern.compile("val sctermVersion = \"([^\"]+)\""));
        assertEquals(UpdateSupport.CURRENT_VERSION, androidVersion,
                "UpdateSupport.CURRENT_VERSION 必须与 Android versionName 同步");

        String readme = Files.readString(Path.of("README.md"), StandardCharsets.UTF_8);
        assertTrue(readme.contains("Scterm-Setup-" + UpdateSupport.CURRENT_VERSION + ".exe"),
                "README 必须指向当前 Windows 安装包版本");
        assertTrue(readme.contains("Scterm-Android-" + UpdateSupport.CURRENT_VERSION + ".apk"),
                "README 必须指向当前 Android 安装包版本");
        assertTrue(Files.exists(Path.of("docs/RELEASE-v" + UpdateSupport.CURRENT_VERSION + ".md")),
                "必须存在当前版本的中文发布说明");

        assertFalse(UpdateSupport.isNewer(UpdateSupport.CURRENT_VERSION, UpdateSupport.CURRENT_VERSION));
    }

    private static String firstMatch(String text, Pattern pattern) {
        Matcher matcher = pattern.matcher(text);
        assertTrue(matcher.find(), () -> "版本元数据不匹配：" + pattern.pattern());
        return matcher.group(1);
    }

    @Test
    void verifiesSha256Digest() throws Exception {
        String hex = UpdateSupport.sha256Hex(new ByteArrayInputStream("scterm-update".getBytes(StandardCharsets.UTF_8)));
        assertEquals(64, hex.length());
        assertTrue(UpdateSupport.digestMatches(null, hex));
        assertTrue(UpdateSupport.digestMatches("", hex));
        assertTrue(UpdateSupport.digestMatches(hex, hex));
        assertTrue(UpdateSupport.digestMatches("sha256:" + hex.toUpperCase(), hex));
        assertFalse(UpdateSupport.digestMatches("sha256:" + "0".repeat(64), hex));
        assertFalse(UpdateSupport.digestMatches("sha256:" + hex, "deadbeef"));
    }
}

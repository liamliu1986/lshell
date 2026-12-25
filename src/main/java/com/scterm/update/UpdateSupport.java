package com.scterm.update;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Platform-independent helpers for the GitHub Releases based auto-updater.
 * Shared by the Windows desktop client and the Android app.
 */
public final class UpdateSupport {

    /** Current desktop version; keep in sync with pom.xml and the Android versionName. */
    public static final String CURRENT_VERSION = "0.6.1";
    public static final String REPO = "liamliu1986/scterm";
    public static final String LATEST_RELEASE_API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String LATEST_RELEASE_PAGE = "https://github.com/" + REPO + "/releases/latest";

    public static final String WINDOWS_ASSET_REGEX = "(?:Scterm|Lshell)-Setup-.*\\.exe";
    public static final String ANDROID_ASSET_REGEX = "(?:Scterm|Lshell)-Android-.*\\.apk";

    private UpdateSupport() {
    }

    /** Release metadata extracted from the GitHub "latest release" JSON. */
    public record UpdateInfo(
            String version,
            String tag,
            String notes,
            String releaseUrl,
            String assetName,
            String assetUrl,
            long assetSize,
            String assetDigest
    ) {
    }

    public static String normalizeVersion(String value) {
        if (value == null) {
            return "";
        }
        String v = value.trim();
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1);
        }
        return v;
    }

    /**
     * Compares dotted numeric versions ("0.1.10" &gt; "0.1.9"). Non-numeric
     * suffixes after a dash/plus are ignored. Returns negative, zero or positive.
     */
    public static int compareVersions(String a, String b) {
        int[] left = versionParts(a);
        int[] right = versionParts(b);
        int length = Math.max(left.length, right.length);
        for (int i = 0; i < length; i++) {
            int l = i < left.length ? left[i] : 0;
            int r = i < right.length ? right[i] : 0;
            if (l != r) {
                return Integer.compare(l, r);
            }
        }
        return 0;
    }

    private static int[] versionParts(String value) {
        String v = normalizeVersion(value);
        int cut = v.length();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '-' || c == '+') {
                cut = i;
                break;
            }
        }
        v = v.substring(0, cut);
        if (v.isEmpty()) {
            return new int[0];
        }
        String[] tokens = v.split("\\.");
        int[] parts = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            String digits = tokens[i].replaceAll("[^0-9].*$", "");
            try {
                parts[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
            } catch (NumberFormatException ex) {
                parts[i] = 0;
            }
        }
        return parts;
    }

    public static boolean isNewer(String candidate, String current) {
        return compareVersions(candidate, current) > 0;
    }

    /**
     * Selects the preferred matching asset. During the rename transition a
     * release may contain both new {@code Scterm-*} and legacy {@code Lshell-*}
     * aliases with identical bytes; prefer the new name regardless of upload order.
     */
    static JsonNode selectAsset(JsonNode assets, String assetNameRegex) {
        JsonNode legacyMatch = null;
        for (JsonNode asset : assets) {
            String name = asset.path("name").asText("");
            if (!name.matches(assetNameRegex)) {
                continue;
            }
            if (name.regionMatches(true, 0, "Scterm-", 0, "Scterm-".length())) {
                return asset;
            }
            if (legacyMatch == null) {
                legacyMatch = asset;
            }
        }
        return legacyMatch;
    }

    /**
     * Parses GitHub's release JSON and selects the preferred asset whose file name
     * matches {@code assetNameRegex}.
     */
    public static UpdateInfo parseRelease(JsonNode root, String assetNameRegex) {
        if (root == null) {
            return null;
        }
        String tag = root.path("tag_name").asText("");
        if (tag.isBlank()) {
            tag = root.path("name").asText("");
        }
        String version = normalizeVersion(tag);
        String notes = root.path("body").asText("");
        String releaseUrl = root.path("html_url").asText(LATEST_RELEASE_PAGE);
        String assetName = null;
        String assetUrl = null;
        String assetDigest = null;
        long assetSize = 0;
        JsonNode assets = root.path("assets");
        if (assets.isArray()) {
            JsonNode selectedAsset = selectAsset(assets, assetNameRegex);
            if (selectedAsset != null) {
                assetName = selectedAsset.path("name").asText("");
                assetUrl = selectedAsset.path("browser_download_url").asText(null);
                assetSize = selectedAsset.path("size").asLong(0);
                String digest = selectedAsset.path("digest").asText("");
                assetDigest = digest.isBlank() ? null : digest;
            }
        }
        return new UpdateInfo(version, tag, notes == null ? "" : notes.trim(), releaseUrl,
                assetName, assetUrl, assetSize, assetDigest);
    }

    /**
     * Download URLs to try in order: the GitHub asset URL first, followed by
     * optional mirrors (for networks where GitHub release assets are slow).
     * The SHA-256 digest published by the GitHub API is verified for every
     * attempt, so a mirror cannot substitute a different file.
     * Override mirrors on desktop with {@code -Dscterm.updateMirror=url1,url2}.
     */
    public static List<String> downloadUrls(String assetUrl) {
        List<String> urls = new ArrayList<>();
        if (assetUrl == null || assetUrl.isBlank()) {
            return urls;
        }
        String direct = assetUrl.trim();
        urls.add(direct);
        if (direct.startsWith("https://github.com/")) {
            String mirrorSetting = System.getProperty("scterm.updateMirror",
                    "https://gh-proxy.com/,https://ghproxy.net/");
            Set<String> seen = new LinkedHashSet<>();
            seen.add(direct);
            for (String part : mirrorSetting.split(",")) {
                String prefix = part.trim();
                if (prefix.isEmpty()) {
                    continue;
                }
                String candidate = (prefix.endsWith("/") ? prefix : prefix + "/") + direct;
                if (seen.add(candidate)) {
                    urls.add(candidate);
                }
            }
        }
        return urls;
    }

    /** Computes the lowercase hex SHA-256 of the given stream (stream is not closed). */
    public static String sha256Hex(InputStream in) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
            return toHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException("SHA-256 unavailable", ex);
        }
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xf, 16));
            sb.append(Character.forDigit(b & 0xf, 16));
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    /** True when there is no digest or the computed SHA-256 matches it ("sha256:<hex>" or "<hex>"). */
    public static boolean digestMatches(String expectedDigest, String actualHex) {
        if (expectedDigest == null || expectedDigest.isBlank()) {
            return true;
        }
        String expected = expectedDigest.trim().toLowerCase(Locale.ROOT);
        if (expected.startsWith("sha256:")) {
            expected = expected.substring("sha256:".length());
        }
        return actualHex != null && expected.equals(actualHex.toLowerCase(Locale.ROOT));
    }
}

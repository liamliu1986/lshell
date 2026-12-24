package com.scterm.security;

import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts secrets at rest with AES-256-GCM. The master key lives in
 * {@code <data-dir>/master.key} and is created on first use.
 */
public class SecretCipher {

    private static final String PREFIX = "enc:v1:";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(AppProperties properties) {
        this.key = loadOrCreateKey(properties.getDataDir());
    }

    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public String encrypt(String plainText) {
        if (plainText == null || plainText.isEmpty()) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherText, 0, combined, iv.length, cipherText.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception ex) {
            throw ApiException.internal("SECRET_ENCRYPT_FAILED", "无法加密敏感信息。", ex);
        }
    }

    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) {
            return null;
        }
        // Tolerate legacy plain values rather than crashing the whole workspace.
        if (!stored.startsWith(PREFIX)) {
            return stored;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (combined.length <= IV_LENGTH) {
                throw new IllegalArgumentException("ciphertext too short");
            }
            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plain = cipher.doFinal(combined, IV_LENGTH, combined.length - IV_LENGTH);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw ApiException.internal("SECRET_DECRYPT_FAILED",
                    "无法解密已保存的凭据，主密钥可能已更换，请重新填写凭据。", ex);
        }
    }

    private static SecretKey loadOrCreateKey(Path dataDir) {
        try {
            Files.createDirectories(dataDir);
            Path keyFile = dataDir.resolve("master.key");
            byte[] keyBytes;
            if (Files.exists(keyFile)) {
                keyBytes = Files.readAllBytes(keyFile);
            } else {
                keyBytes = new byte[32];
                new SecureRandom().nextBytes(keyBytes);
                try {
                    Files.write(keyFile, keyBytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                } catch (FileAlreadyExistsException race) {
                    keyBytes = Files.readAllBytes(keyFile);
                }
                restrictPermissions(keyFile);
            }
            if (keyBytes.length != 32) {
                throw new IllegalStateException("master.key 文件无效，应为 32 字节：" + keyFile);
            }
            return new SecretKeySpec(keyBytes, "AES");
        } catch (IOException ex) {
            throw new IllegalStateException("无法初始化数据目录：" + dataDir, ex);
        }
    }

    private static void restrictPermissions(Path file) {
        try {
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } else {
                file.toFile().setReadable(false, false);
                file.toFile().setReadable(true, true);
                file.toFile().setWritable(false, false);
                file.toFile().setWritable(true, true);
            }
        } catch (Exception ignored) {
            // Best-effort hardening; never fail key creation because of filesystem quirks.
        }
    }
}

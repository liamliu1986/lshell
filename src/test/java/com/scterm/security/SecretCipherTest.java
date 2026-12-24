package com.scterm.security;

import com.scterm.common.ApiException;
import com.scterm.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretCipherTest {

    private static SecretCipher cipher(Path dir) {
        AppProperties props = new AppProperties();
        props.setDataDir(dir);
        return new SecretCipher(props);
    }

    @Test
    void encryptsAndDecryptsRoundTrip(@TempDir Path dir) {
        SecretCipher cipher = cipher(dir);
        String encrypted = cipher.encrypt("s3cret-pass-中文-!@#");
        assertTrue(encrypted.startsWith("enc:v1:"));
        assertFalse(encrypted.contains("s3cret"));
        assertEquals("s3cret-pass-中文-!@#", cipher.decrypt(encrypted));
    }

    @Test
    void usesRandomIvPerEncryption(@TempDir Path dir) {
        SecretCipher cipher = cipher(dir);
        String a = cipher.encrypt("same-secret");
        String b = cipher.encrypt("same-secret");
        assertNotEquals(a, b);
        assertEquals("same-secret", cipher.decrypt(a));
        assertEquals("same-secret", cipher.decrypt(b));
    }

    @Test
    void handlesEmptyAndLegacyPlaintext(@TempDir Path dir) {
        SecretCipher cipher = cipher(dir);
        assertNull(cipher.encrypt(null));
        assertNull(cipher.encrypt(""));
        assertNull(cipher.decrypt(null));
        assertNull(cipher.decrypt(""));
        assertEquals("plain-legacy", cipher.decrypt("plain-legacy"));
        assertFalse(cipher.isEncrypted("plain-legacy"));
        assertTrue(cipher.isEncrypted(cipher.encrypt("x")));
    }

    @Test
    void creates32ByteKeyFile(@TempDir Path dir) throws Exception {
        cipher(dir);
        Path key = dir.resolve("master.key");
        assertTrue(Files.isRegularFile(key));
        assertEquals(32, Files.readAllBytes(key).length);
        // A second instance reuses the same key.
        SecretCipher second = cipher(dir);
        String encrypted = second.encrypt("value");
        assertEquals("value", cipher(dir).decrypt(encrypted));
    }

    @Test
    void failsToDecryptWithAnotherKey(@TempDir Path dir, @TempDir Path other) {
        String encrypted = cipher(dir).encrypt("secret");
        SecretCipher wrong = cipher(other);
        ApiException ex = assertThrows(ApiException.class, () -> wrong.decrypt(encrypted));
        assertEquals("SECRET_DECRYPT_FAILED", ex.getCode());
    }
}

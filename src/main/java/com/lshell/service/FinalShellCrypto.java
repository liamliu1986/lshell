package com.lshell.service;

import com.lshell.common.ApiException;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;

/**
 * Decrypts connection passwords saved by FinalShell ({@code *_connect_config.json}).
 *
 * <p>FinalShell stores {@code Base64(head[8] || DES-ECB-PKCS5(ciphertext))}, where
 * the 8-byte DES key is derived from the 8-byte head using the same
 * {@code java.util.Random} based key schedule published by the FinalShell
 * decoding community. The plaintext is UTF-8.</p>
 */
public final class FinalShellCrypto {

    private static final long MULTIPLIER = 0x5DEECE66DL;
    private static final long ADDEND = 0x0BL;
    private static final long MASK = (1L << 48) - 1;
    private static final long CONSTANT_KS = 3680984568597093857L;

    private FinalShellCrypto() {
    }

    /** Decrypts a FinalShell password field. Returns an empty string for blank input. */
    public static String decrypt(String encrypted) {
        if (encrypted == null || encrypted.isBlank()) {
            return "";
        }
        try {
            String normalized = encrypted.trim().replaceAll("\\s+", "")
                    .replace('-', '+').replace('_', '/');
            int remainder = normalized.length() % 4;
            if (remainder != 0) {
                normalized = normalized + "=".repeat(4 - remainder);
            }
            byte[] all = Base64.getDecoder().decode(normalized);
            if (all.length <= 8) {
                throw new IllegalArgumentException("ciphertext too short");
            }
            byte[] head = Arrays.copyOf(all, 8);
            byte[] data = Arrays.copyOfRange(all, 8, all.length);
            byte[] key = deriveDesKey(head);
            Cipher cipher = Cipher.getInstance("DES/ECB/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "DES"));
            byte[] plain = cipher.doFinal(data);
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(plain))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw ApiException.badRequest("FINALSHELL_PASSWORD_INVALID", "无法解密 FinalShell 密码（内容不是有效的 UTF-8）。");
        } catch (Exception ex) {
            throw ApiException.badRequest("FINALSHELL_PASSWORD_INVALID", "无法解密 FinalShell 密码：" + ex.getMessage());
        }
    }

    static byte[] deriveDesKey(byte[] head) throws Exception {
        int head5 = head[5]; // signed byte, matching Java's (long) head[5]
        int divisor = new JavaRandom(head5).nextInt(127);
        if (divisor == 0) {
            divisor = 1;
        }
        long ks = CONSTANT_KS / divisor;
        JavaRandom random = new JavaRandom(ks);
        int loop = head[0]; // signed byte
        for (int i = 0; i < loop; i++) {
            random.nextLong();
        }
        long n = random.nextLong();
        JavaRandom random2 = new JavaRandom(n);
        long[] parts = {
                head[4],
                random2.nextLong(),
                head[7],
                head[3],
                random2.nextLong(),
                head[1],
                random.nextLong(),
                head[2]
        };
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(64);
        DataOutputStream out = new DataOutputStream(buffer);
        for (long part : parts) {
            out.writeLong(part);
        }
        byte[] md5 = MessageDigest.getInstance("MD5").digest(buffer.toByteArray());
        return Arrays.copyOf(md5, 8);
    }

    /** Exact reimplementation of {@code java.util.Random} needed by the key schedule. */
    private static final class JavaRandom {
        private long seed;

        JavaRandom(long seed) {
            this.seed = (seed ^ MULTIPLIER) & MASK;
        }

        private int next(int bits) {
            seed = (seed * MULTIPLIER + ADDEND) & MASK;
            return (int) (seed >>> (48 - bits));
        }

        int nextInt(int bound) {
            if (bound <= 0) {
                throw new IllegalArgumentException("bound must be positive");
            }
            if ((bound & -bound) == bound) {
                return (int) ((bound * (long) next(31)) >> 31);
            }
            int bits;
            int val;
            do {
                bits = next(31);
                val = bits % bound;
            } while (bits - val + (bound - 1) < 0);
            return val;
        }

        long nextLong() {
            return ((long) next(32) << 32) + next(32);
        }
    }
}

package com.lshell.ssh;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Decodes fragmented UTF-8 SSH output without turning a split multi-byte
 * character into a temporary replacement character. Incomplete trailing bytes
 * are retained until the next channel read.
 */
final class Utf8Chunks {

    private final ByteArrayOutputStream incomplete = new ByteArrayOutputStream();

    synchronized String decode(byte[] bytes, int offset, int length, boolean endOfInput) {
        if (length > 0) {
            incomplete.write(bytes, offset, length);
        }
        byte[] all = incomplete.toByteArray();
        if (all.length == 0) {
            return "";
        }

        int split = endOfInput ? all.length : completePrefixLength(all);
        String result = decodeNow(all, 0, split, endOfInput);
        incomplete.reset();
        if (split < all.length) {
            incomplete.write(all, split, all.length - split);
        }
        return result;
    }

    private static int completePrefixLength(byte[] bytes) {
        int i = 0;
        while (i < bytes.length) {
            int needed = utf8SequenceLength(bytes[i]);
            if (needed <= 0 || i + needed > bytes.length) {
                return i;
            }
            i += needed;
        }
        return bytes.length;
    }

    private static int utf8SequenceLength(byte first) {
        int b = first & 0xFF;
        if ((b & 0x80) == 0x00) {
            return 1;
        }
        if ((b & 0xE0) == 0xC0) {
            return 2;
        }
        if ((b & 0xF0) == 0xE0) {
            return 3;
        }
        if ((b & 0xF8) == 0xF0) {
            return 4;
        }
        return -1;
    }

    private static String decodeNow(byte[] bytes, int offset, int length, boolean endOfInput) {
        if (length <= 0) {
            return "";
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        ByteBuffer input = ByteBuffer.wrap(bytes, offset, length);
        CharBuffer output = CharBuffer.allocate(length * 2 + 1);
        decoder.decode(input, output, endOfInput);
        if (endOfInput) {
            decoder.flush(output);
        }
        output.flip();
        return output.toString();
    }
}

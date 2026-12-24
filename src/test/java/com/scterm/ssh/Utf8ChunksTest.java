package com.scterm.ssh;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Utf8ChunksTest {

    @Test
    void keepsSplitMultibyteCharacterUntilComplete() {
        Utf8Chunks chunks = new Utf8Chunks();
        byte[] utf8 = "目录".getBytes(StandardCharsets.UTF_8);

        String first = chunks.decode(utf8, 0, 2, false);
        String second = chunks.decode(utf8, 2, 1, false);
        String third = chunks.decode(utf8, 3, utf8.length - 3, true);

        assertEquals("", first);
        assertEquals("目", second);
        assertEquals("录", third);
    }

    @Test
    void decodesOrdinaryChunkAndFlushesEmptyTail() {
        Utf8Chunks chunks = new Utf8Chunks();
        byte[] bytes = "display version\n".getBytes(StandardCharsets.UTF_8);

        assertEquals("display version\n", chunks.decode(bytes, 0, bytes.length, false));
        assertEquals("", chunks.decode(new byte[0], 0, 0, true));
    }
}

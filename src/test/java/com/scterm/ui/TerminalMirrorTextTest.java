package com.scterm.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalMirrorTextTest {

    @Test
    void convertsLineBreaksAndTabsToTerminalOperations() {
        RecordingSink sink = new RecordingSink();

        TerminalMirrorText.write(sink, "display version\r\nHuawei\tVRP\n");

        assertEquals(List.of("display version", "Huawei", "VRP"), sink.texts);
        assertEquals(1, sink.carriageReturns);
        assertEquals(2, sink.lineFeeds);
        assertEquals(1, sink.tabs);
    }

    @Test
    void stripsCursorAndOscSequencesFromUntrustedOutput() {
        RecordingSink sink = new RecordingSink();

        TerminalMirrorText.write(sink, "\u001B[2J\u001B[Hstart\u001B]0;evil title\u0007end");

        String joined = String.join("", sink.texts);
        assertEquals("startend", joined);
        assertFalse(joined.contains("\u001B"));
    }

    @Test
    void keepsOrdinaryNetworkDeviceText() {
        RecordingSink sink = new RecordingSink();

        TerminalMirrorText.write(sink, "<HUAWEI>display version");

        assertTrue(String.join("", sink.texts).contains("<HUAWEI>display version"));
    }

    private static final class RecordingSink implements TerminalMirrorText.Sink {
        private final List<String> texts = new ArrayList<>();
        private int carriageReturns;
        private int lineFeeds;
        private int tabs;

        @Override
        public void text(String value) {
            texts.add(value);
        }

        @Override
        public void carriageReturn() {
            carriageReturns++;
        }

        @Override
        public void lineFeed() {
            lineFeeds++;
        }

        @Override
        public void tab() {
            tabs++;
        }
    }
}

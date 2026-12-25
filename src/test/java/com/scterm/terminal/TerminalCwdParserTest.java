package com.scterm.terminal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TerminalCwdParserTest {

    @Test
    void parsesOsc7WithEmptyFileHost() {
        assertEquals("/var/log", TerminalCwdParser.parseOsc7("7;file:///var/log"));
    }

    @Test
    void parsesOsc7WithHostAndStTerminatorPayload() {
        assertEquals("/etc/nginx", TerminalCwdParser.parseOsc7("7;file://server.example/etc/nginx"));
    }

    @Test
    void decodesUriPathAndNormalizesDotSegments() {
        assertEquals("/home/liuzh/项目",
                TerminalCwdParser.parseOsc7("7;file:///home/liuzh/%E9%A1%B9%E7%9B%AE"));
        assertEquals("/var/log",
                TerminalCwdParser.parseOsc7("7;file:///var/tmp/../log/./"));
    }

    @Test
    void ignoresOtherOscSequencesAndInvalidPayloads() {
        assertNull(TerminalCwdParser.parseOsc7("0;Terminal Title"));
        assertNull(TerminalCwdParser.parseOsc7("7;"));
        assertNull(TerminalCwdParser.parseOsc7("7;relative/path"));
        assertNull(TerminalCwdParser.parseOsc7(null));
    }

    @Test
    void acceptsSequenceSplitAcrossReads() {
        TerminalCwdParser parser = new TerminalCwdParser();
        String sequence = "prefix\u001B]7;file:///var/log\u0007suffix";

        feed(parser, sequence, 0, 10);
        assertNull(parser.currentDirectory());

        feed(parser, sequence, 10, 9);
        assertNull(parser.currentDirectory());

        feed(parser, sequence, 19, sequence.length() - 19);
        assertEquals("/var/log", parser.currentDirectory());
    }

    @Test
    void acceptsStTerminatorSplitAcrossReads() {
        TerminalCwdParser parser = new TerminalCwdParser();
        String sequence = "\u001B]7;file:///home\u001B\\";

        feed(parser, sequence, 0, sequence.length() - 1);
        assertNull(parser.currentDirectory());

        feed(parser, sequence, sequence.length() - 1, 1);
        assertEquals("/home", parser.currentDirectory());
    }

    @Test
    void keepsLastDirectoryWhenLaterSequenceIsInvalid() {
        TerminalCwdParser parser = new TerminalCwdParser();
        feedAll(parser, "\u001B]7;file:///srv/app\u0007");
        assertEquals("/srv/app", parser.currentDirectory());

        feedAll(parser, "\u001B]0;new title\u0007");
        assertEquals("/srv/app", parser.currentDirectory());
    }

    private static void feed(TerminalCwdParser parser, String text, int offset, int length) {
        parser.accept(text.toCharArray(), offset, length);
    }

    private static void feedAll(TerminalCwdParser parser, String text) {
        feed(parser, text, 0, text.length());
    }
}

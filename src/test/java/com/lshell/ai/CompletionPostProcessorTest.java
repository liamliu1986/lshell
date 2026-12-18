package com.lshell.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CompletionPostProcessorTest {

    @Test
    void returnsPlainSuffix() {
        assertEquals("a", CompletionPostProcessor.process("uname -", 7, "a"));
        assertEquals(" -la /var/log", CompletionPostProcessor.process("ls", 2, " -la /var/log"));
    }

    @Test
    void stripsRepeatedPrefixAndWrappingBackticks() {
        assertEquals("a", CompletionPostProcessor.process("uname -", 7, "uname -a"));
        assertEquals("a", CompletionPostProcessor.process("uname -", 7, "`a`"));
        assertEquals("-la", CompletionPostProcessor.process("ls ", 3, "ls -la"));
    }

    @Test
    void removesMarkdownCodeFenceAndTakesFirstLine() {
        assertEquals(" -la", CompletionPostProcessor.process("ls", 2, "```bash\n -la\n```"));
        assertEquals(" -la", CompletionPostProcessor.process("ls", 2, " -la\necho ignored"));
        assertEquals("", CompletionPostProcessor.process("ls", 2, "```bash\n```\n"));
    }

    @Test
    void treatsEmptyMarkersAndBlankAsNoSuggestion() {
        assertEquals("", CompletionPostProcessor.process("uname", 5, "无"));
        assertEquals("", CompletionPostProcessor.process("uname", 5, "none"));
        assertEquals("", CompletionPostProcessor.process("uname", 5, "空字符串"));
        assertEquals("", CompletionPostProcessor.process("uname", 5, "   \n\n"));
        assertEquals("", CompletionPostProcessor.process("uname", 5, null));
        assertEquals("", CompletionPostProcessor.process("", 0, " -a"));
        assertEquals("", CompletionPostProcessor.process("   ", 3, " -a"));
    }

    @Test
    void doesNotCompleteMidLineAndRejectsControlCharsOrOversizedText() {
        assertEquals("", CompletionPostProcessor.process("uname", 2, " -a"));
        assertEquals("", CompletionPostProcessor.process("uname", 5, " -a\tb"));
        assertEquals("", CompletionPostProcessor.process("uname", 5, "x".repeat(241)));
        assertEquals("a", CompletionPostProcessor.process("uname -", 7, "a  \r\n"));
    }

    @Test
    void avoidsDoubledWhitespaceSeparator() {
        assertEquals("-la", CompletionPostProcessor.process("ls ", 3, " -la"));
        assertEquals("a", CompletionPostProcessor.process("uname - ", 8, "a"));
    }
}

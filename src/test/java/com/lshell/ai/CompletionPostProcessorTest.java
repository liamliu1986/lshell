package com.lshell.ai;

import com.lshell.dto.AiDtos.CompletionSuggestion;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CompletionPostProcessorTest {

    private static List<String> suffixes(List<CompletionSuggestion> items) {
        return items.stream().map(CompletionSuggestion::suffix).toList();
    }

    @Test
    void returnsPlainSuffixCandidates() {
        assertEquals(List.of("a"), suffixes(CompletionPostProcessor.process("uname -", 7, "a")));
        assertEquals(List.of(" -la /var/log"), suffixes(CompletionPostProcessor.process("ls", 2, " -la /var/log")));
    }

    @Test
    void parsesTabSeparatedDescriptions() {
        List<CompletionSuggestion> result = CompletionPostProcessor.process("uname -",
                7, "a\t显示内核名、版本及硬件信息\nr\t显示内核版本号\n");
        assertEquals(2, result.size());
        assertEquals(new CompletionSuggestion("a", "显示内核名、版本及硬件信息"), result.get(0));
        assertEquals(new CompletionSuggestion("r", "显示内核版本号"), result.get(1));
    }

    @Test
    void parsesDescriptionsWithoutTabsUsingWideGapOrArrow() {
        List<CompletionSuggestion> result = CompletionPostProcessor.process("ls",
                2, " -la  列出全部文件（含隐藏）\n -lh → 以易读单位显示大小\n");
        assertEquals(2, result.size());
        assertEquals(" -la", result.get(0).suffix());
        assertEquals("列出全部文件（含隐藏）", result.get(0).description());
        assertEquals(" -lh", result.get(1).suffix());
        assertEquals("以易读单位显示大小", result.get(1).description());
    }

    @Test
    void parsesLiteralTabMarkersFromModels() {
        List<CompletionSuggestion> result = CompletionPostProcessor.process("uname -",
                7, "a<TAB>显示系统全部信息\nr[TAB]查看内核版本号\ns\\t查看内核名称\nv<tab>TAB 查看内核版本信息\n");
        assertEquals(4, result.size());
        assertEquals(new CompletionSuggestion("a", "显示系统全部信息"), result.get(0));
        assertEquals(new CompletionSuggestion("r", "查看内核版本号"), result.get(1));
        assertEquals(new CompletionSuggestion("s", "查看内核名称"), result.get(2));
        assertEquals(new CompletionSuggestion("v", "查看内核版本信息"), result.get(3));
    }

    @Test
    void stripsDescriptionsOfWrappingBackticksAndCollapsesWhitespace() {
        CompletionSuggestion item = CompletionPostProcessor.process("ls",
                2, " -la\t`列出  全部文件\t（含隐藏）`").get(0);
        assertEquals(" -la", item.suffix());
        assertEquals("列出 全部文件 （含隐藏）", item.description());
    }

    @Test
    void keepsLastEnrichingDescriptionWhenDuplicatesAppear() {
        List<CompletionSuggestion> result = CompletionPostProcessor.process("ls",
                2, " -la\n -la\t列出全部文件\n -la\t另一个说明\n");
        assertEquals(1, result.size());
        assertEquals(" -la", result.get(0).suffix());
        assertEquals("列出全部文件", result.get(0).description());
    }

    @Test
    void emptyMarkersAsDescriptionAreDropped() {
        List<CompletionSuggestion> result = CompletionPostProcessor.process("uname -",
                7, "a\t无\nr\tnone\n");
        assertEquals(2, result.size());
        assertEquals("", result.get(0).description());
        assertEquals("", result.get(1).description());
    }

    @Test
    void returnsUpToTenOrderedUniqueCandidates() {
        List<String> result = suffixes(CompletionPostProcessor.process("ls", 2, """
                 -la
                --help
                 -lah
                 -la
                 -l
                 -a
                 -al
                 -F
                 -lh
                 -lt
                 -ltr
                 -lart
                """));
        assertEquals(10, result.size());
        assertEquals(List.of(" -la", "--help", " -lah", " -l", " -a", " -al", " -F", " -lh", " -lt", " -ltr"), result);
    }

    @Test
    void stripsRepeatedPrefixAndWrappingBackticks() {
        assertEquals(List.of("a"), suffixes(CompletionPostProcessor.process("uname -", 7, "uname -a")));
        assertEquals(List.of("a"), suffixes(CompletionPostProcessor.process("uname -", 7, "`a`")));
        assertEquals(List.of("-la"), suffixes(CompletionPostProcessor.process("ls ", 3, "ls -la")));
    }

    @Test
    void removesMarkdownCodeFenceAndNumberedLists() {
        assertEquals(List.of("-la", "--help"),
                suffixes(CompletionPostProcessor.process("ls", 2, "```bash\n1. -la\n2. --help\n```")));
        assertEquals(List.of("-la", "--help"),
                suffixes(CompletionPostProcessor.process("ls ", 3, "- -la\n- --help")));
        assertEquals(List.of(), CompletionPostProcessor.process("ls", 2, "```bash\n```\n"));
    }

    @Test
    void treatsEmptyMarkersAndBlankAsNoSuggestion() {
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 5, "无"));
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 5, "none"));
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 5, "空字符串"));
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 5, "   \n\n"));
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 5, null));
        assertEquals(List.of(), CompletionPostProcessor.process("", 0, " -a"));
        assertEquals(List.of(), CompletionPostProcessor.process("   ", 3, " -a"));
    }

    @Test
    void doesNotCompleteMidLineAndRejectsControlCharsOrOversizedText() {
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 2, " -a"));
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 5, " -a\u0007b"));
        assertEquals(List.of(), CompletionPostProcessor.process("uname", 5, "x".repeat(241)));
        assertEquals(List.of("a"), suffixes(CompletionPostProcessor.process("uname -", 7, "a  \r\n")));
    }

    @Test
    void avoidsDoubledWhitespaceSeparator() {
        assertEquals(List.of("-la"), suffixes(CompletionPostProcessor.process("ls ", 3, " -la")));
        assertEquals(List.of("a"), suffixes(CompletionPostProcessor.process("uname - ", 8, "a")));
    }

    @Test
    void skipsInvalidCandidatesButKeepsValidOnes() {
        assertEquals(List.of("-la", "-lh"),
                suffixes(CompletionPostProcessor.process("ls ", 3, "```\n -la\necho\u0007bad\n无\n-lh\n```")));
    }
}

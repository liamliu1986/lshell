package com.lshell.ai;

import com.lshell.dto.AiDtos.ChatTurnDto;
import com.lshell.dto.AiDtos.ToolCallDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatTranscriptTest {

    @Test
    void keepsCommandsAndResultsWithTheirOwnHosts() {
        ToolCallDto callA = new ToolCallDto("call-1", "run_command", "hostname", null,
                "s-a", "c-a", "A · a@host-a:22");
        ToolCallDto callB = new ToolCallDto("call-1", "run_command", "hostname", null,
                "s-b", "c-b", "B · b@host-b:22");
        List<ChatTurnDto> history = List.of(
                ChatTurnDto.user("检查 A", "A · a@host-a:22", "s-a", "c-a"),
                ChatTurnDto.assistant("", List.of(callA), "A · a@host-a:22", "s-a", "c-a"),
                ChatTurnDto.tool("call-1", "run_command", "exit code: 0\nhost-a", false,
                        "A · a@host-a:22", "s-a", "c-a"),
                ChatTurnDto.assistant("", List.of(callB), "B · b@host-b:22", "s-b", "c-b"),
                ChatTurnDto.tool("call-1", "run_command", "exit code: 0\nhost-b", false,
                        "B · b@host-b:22", "s-b", "c-b"));

        String markdown = ChatTranscript.toMarkdown(history);

        assertTrue(markdown.contains("## 用户 · A · a@host-a:22"));
        assertTrue(markdown.contains("### 命令 · A · a@host-a:22"));
        assertTrue(markdown.contains("### 命令 · B · b@host-b:22"));
        assertTrue(markdown.contains("host-a"));
        assertTrue(markdown.contains("host-b"));
        assertEquals(2, occurrences(markdown, "**执行结果：成功**"));
        int outputA = markdown.indexOf("```text\nexit code: 0\nhost-a");
        int outputB = markdown.indexOf("```text\nexit code: 0\nhost-b");
        int commandB = markdown.indexOf("### 命令 · B");
        assertTrue(outputA > 0 && outputA < commandB && outputB > commandB);
        assertFalse(markdown.contains("目标："));
    }

    @Test
    void repeatedToolCallIdsInOneSessionKeepTheirOwnOrderedResults() {
        ToolCallDto first = new ToolCallDto("toolu_0", "run_command", "echo first", null,
                "s-a", "c-a", "A");
        ToolCallDto second = new ToolCallDto("toolu_0", "run_command", "echo second", null,
                "s-a", "c-a", "A");
        List<ChatTurnDto> history = List.of(
                ChatTurnDto.assistant("", List.of(first), "A", "s-a", "c-a"),
                ChatTurnDto.tool("toolu_0", "run_command", "first-output", false,
                        "A", "s-a", "c-a"),
                ChatTurnDto.assistant("", List.of(second), "A", "s-a", "c-a"),
                ChatTurnDto.tool("toolu_0", "run_command", "second-output", false,
                        "A", "s-a", "c-a"));

        String markdown = ChatTranscript.toMarkdown(history);

        int firstCommand = markdown.indexOf("echo first");
        int firstOutput = markdown.indexOf("first-output");
        int secondCommand = markdown.indexOf("echo second");
        int secondOutput = markdown.indexOf("second-output");
        assertTrue(firstCommand >= 0 && firstOutput > firstCommand && firstOutput < secondCommand);
        assertTrue(secondOutput > secondCommand);
        assertFalse(markdown.substring(secondCommand).contains("first-output"));
        assertEquals(1, occurrences(markdown, "first-output"));
        assertEquals(1, occurrences(markdown, "second-output"));
    }

    @Test
    void exportsLegacyMessagesAndEscapesLongerCodeFences() {
        ToolCallDto legacyCall = new ToolCallDto("old-1", "run_command",
                "printf '```'\n", "说明");
        List<ChatTurnDto> history = List.of(
                ChatTurnDto.user("旧问题"),
                ChatTurnDto.assistant("旧回复", List.of(legacyCall)),
                ChatTurnDto.tool("old-1", "run_command", "done", false));

        String markdown = ChatTranscript.toMarkdown(history, List.of("连接已断开"));

        assertTrue(markdown.contains("## 用户\n\n旧问题"));
        assertTrue(markdown.contains("## AI 助手\n\n旧回复"));
        assertTrue(markdown.contains("````bash\nprintf '```'"));
        assertTrue(markdown.contains("```text\ndone"));
        assertTrue(markdown.contains("连接已断开"));
        assertTrue(markdown.contains("**执行结果：成功**"));
    }

    @Test
    void includesOrphanedToolResultOnce() {
        ChatTurnDto result = ChatTurnDto.tool("orphan", "run_command", "完整输出", true,
                "A", "s-a", "c-a");
        String markdown = ChatTranscript.toMarkdown(List.of(result));

        assertEquals(1, occurrences(markdown, "完整输出"));
        assertTrue(markdown.contains("失败或已拒绝"));
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }
}

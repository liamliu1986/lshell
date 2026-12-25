package com.scterm.ui;

import com.scterm.ui.TerminalWorkspace.AiTarget;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiTargetMentionTest {

    private final AiTarget wsAi = target("s1", "c1", "WS-AI");
    private final AiTarget webProd = target("s2", "c2", "Web 生产");
    private final AiTarget current = target("s3", "c3", "当前连接");

    @Test
    void usesExplicitTargetAnywhereInMessage() {
        assertSame(wsAi, AiTargetMention.resolve("@WS-AI 检查磁盘", List.of(wsAi, webProd), current));
        assertSame(wsAi, AiTargetMention.resolve("请检查 @WS-AI 的磁盘", List.of(wsAi, webProd), current));
        assertSame(wsAi, AiTargetMention.resolve("@WS-AI，检查磁盘", List.of(wsAi, webProd), current));
    }

    @Test
    void supportsNamesContainingSpacesAndLongestMatch() {
        AiTarget web = target("s4", "c4", "Web");
        AiTarget production = new AiTarget("s5", "c5", "Web 生产", "root@prod:22");
        assertSame(production, AiTargetMention.resolve("@Web 生产 检查状态",
                List.of(web, production), current));
    }

    @Test
    void duplicateNamesRequireDisambiguatingHostInformation() {
        AiTarget first = new AiTarget("s4", "c4", "WS-AI", "liuzhi@100.90.168.76:22");
        AiTarget second = new AiTarget("s5", "c5", "WS-AI", "liuzhi@10.1.242.4:22");
        List<AiTarget> targets = List.of(first, second);
        String mention = AiTargetMention.format(second, targets);
        assertTrue(mention.contains("10.1.242.4"));
        assertSame(second, AiTargetMention.resolve(mention + " 检查", targets, current));
    }

    @Test
    void keepsCurrentTargetWithoutMention() {
        assertSame(current, AiTargetMention.resolve("检查磁盘", List.of(wsAi), current));
        assertSame(current, AiTargetMention.resolve("联系 user@example.com 处理", List.of(wsAi), current));
        assertSame(current, AiTargetMention.resolve("\\@WS-AI 只是普通文本", List.of(wsAi), current));
        assertFalse(AiTargetMention.containsExplicit("\\@WS-AI 只是普通文本", List.of(wsAi)));
    }

    @Test
    void resolvesSavedConnectionWithoutSessionAndDoesNotFallBackToCurrent() {
        AiTarget savedA = new AiTarget(null, "c-a", "未打开A", "ops@a.example:22", "默认", true);
        AiTarget onlineB = target("s-b", "c-b", "当前B");
        List<AiTarget> candidates = List.of(savedA, onlineB);

        AiTarget resolved = AiTargetMention.resolve("@未打开A 查询版本", candidates, onlineB);

        assertSame(savedA, resolved);
        assertTrue(resolved.savedOnly());
        assertEquals("c:c-a", resolved.key());
        assertTrue(AiTargetMention.containsExplicit("@未打开A 查询版本", candidates));
    }

    @Test
    void savedAndOnlineConnectionsUseStableKeysForConflictDetection() {
        AiTarget savedA = new AiTarget(null, "c-a", "A", "ops@a.example:22", "默认", true);
        AiTarget onlineB = target("s-b", "c-b", "B");

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> AiTargetMention.resolve("@A 和 @B 分别检查", List.of(savedA, onlineB), onlineB));
        assertTrue(error.getMessage().contains("只能指定一个目标"));
    }

    @Test
    void rejectsUnknownLeadingMentionAndMultipleTargets() {
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> AiTargetMention.resolve("@不存在 检查", List.of(wsAi), current));
        assertTrue(unknown.getMessage().contains("未找到"));

        IllegalArgumentException multiple = assertThrows(IllegalArgumentException.class,
                () -> AiTargetMention.resolve("@WS-AI 和 @Web 生产 分别检查", List.of(wsAi, webProd), current));
        assertTrue(multiple.getMessage().contains("只能指定一个目标"));

        IllegalArgumentException inlineUnknown = assertThrows(IllegalArgumentException.class,
                () -> AiTargetMention.resolve("检查 @不存在 的磁盘", List.of(wsAi), current));
        assertTrue(inlineUnknown.getMessage().contains("未找到"));
        assertThrows(IllegalArgumentException.class,
                () -> AiTargetMention.resolve("检查，@不存在 的磁盘", List.of(wsAi), current));
        assertThrows(IllegalArgumentException.class,
                () -> AiTargetMention.resolve("@WS-AI 和 @不存在 分别检查", List.of(wsAi), current));
        assertSame(wsAi, AiTargetMention.resolve("检查，@WS-AI 的磁盘", List.of(wsAi), current));
    }

    private static AiTarget target(String sessionId, String connectionId, String name) {
        return new AiTarget(sessionId, connectionId, name, "liuzhi@100.90.168.76:22");
    }
}

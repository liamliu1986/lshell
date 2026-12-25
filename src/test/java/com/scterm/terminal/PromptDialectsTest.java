package com.scterm.terminal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PromptDialectsTest {

    @Test
    void extractsHuaweiAnglePromptCommands() {
        assertEquals("display vlan",
                PromptDialects.extractNetworkCommand("<Core-SW1>display vlan"));
        assertEquals("dis pla",
                PromptDialects.extractNetworkCommand("<SW1>dis pla"));
        assertEquals("", PromptDialects.extractNetworkCommand("<Core-SW1>"));
    }

    @Test
    void extractsVrpAndComwareBracketViewCommands() {
        assertEquals("port link-type access",
                PromptDialects.extractNetworkCommand("[SW1-GigabitEthernet0/0/1]port link-type access"));
        assertEquals("sysname Core",
                PromptDialects.extractNetworkCommand("[SW1]sysname Core"));
        assertEquals("display this",
                PromptDialects.extractNetworkCommand("[Core-SW-ospf-1-area-0.0.0.0]display this"));
    }

    @Test
    void doesNotTreatLinuxBracketPromptAsNetworkCli() {
        assertNull(PromptDialects.extractNetworkCommand("[root@host ~]# systemctl status nginx"));
        assertNull(PromptDialects.extractNetworkCommand("[root@host ~]$ ls -la"));
    }

    @Test
    void extractsCiscoStyleHostPrompts() {
        assertEquals("show vlan brief",
                PromptDialects.extractNetworkCommand("CoreSW#show vlan brief"));
        assertEquals("enable",
                PromptDialects.extractNetworkCommand("AccessSW>enable"));
    }

    @Test
    void infersDialectFromPromptAndRecentOutput() {
        assertEquals(PromptDialects.VRP,
                PromptDialects.infer("dis ip int brief", "<Core-SW1>"));
        assertEquals(PromptDialects.VRP,
                PromptDialects.infer("", "<SW1-GigabitEthernet0/0/1>"));
        assertEquals(PromptDialects.CISCO_LIKE,
                PromptDialects.infer("show vlan", "CoreSW#"));
        assertEquals(PromptDialects.GENERIC_SHELL,
                PromptDialects.infer("ls -la", "user@host:~$ "));
        assertEquals(PromptDialects.GENERIC_SHELL,
                PromptDialects.infer("systemctl status nginx", "[root@host ~]# "));
    }

    @Test
    void completionHintMentionsDeviceSyntaxAndNoWrapperCommands() {
        String hint = PromptDialects.completionHint(PromptDialects.VRP);
        assertEquals(true, hint.contains("华为 VRP"));
        assertEquals(true, hint.contains("display"));
        assertEquals(true, hint.contains("不要"));
    }
}

package com.scterm.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShellInputTest {

    @Test
    void stripsCommonShellPrompts() {
        assertEquals("ls -la", ShellInput.extractCommand("user@host:~$ ls -la"));
        assertEquals("systemctl status nginx", ShellInput.extractCommand("[root@host ~]# systemctl status nginx"));
        assertEquals("git status", ShellInput.extractCommand("➜  project git:(main) git status"));
        assertEquals("kubectl get pods", ShellInput.extractCommand("user@host ~ ❯ kubectl get pods"));
        assertEquals("ls ", ShellInput.extractCommand("user@host:~$ ls "));
    }

    @Test
    void stripsBoxDrawingTwoLinePrompts() {
        assertEquals("uname -", ShellInput.extractCommand("╰─ uname -"));
        assertEquals("uname -", ShellInput.extractCommand("╰─❯ uname -"));
        assertEquals("dir /b", ShellInput.extractCommand("└── dir /b"));
        assertEquals("ls -la", ShellInput.extractCommand("─ ls -la"));
        assertEquals("", ShellInput.extractCommand("╰─ "));
    }

    @Test
    void returnsEmptyForPromptOnlyOrUnknownLine() {
        assertEquals("", ShellInput.extractCommand("user@host:~$ "));
        assertEquals("", ShellInput.extractCommand("user@host:~$"));
        assertEquals("", ShellInput.extractCommand(""));
        assertEquals("", ShellInput.extractCommand("user@host's password: "));
    }

    @Test
    void ignoresMarkersInsideQuotesOrVariables() {
        assertEquals("echo $HOME", ShellInput.extractCommand("user@host:~$ echo $HOME"));
        assertEquals("echo \"$ \"", ShellInput.extractCommand("user@host:~$ echo \"$ \""));
        assertEquals("echo hi # comment", ShellInput.extractCommand("user@host:~$ echo hi # comment"));
    }

    @Test
    void supportsPowerShellAndCmdPrompts() {
        assertEquals("Get-ChildItem", ShellInput.extractCommand("PS C:\\Users\\me> Get-ChildItem"));
        assertEquals("dir", ShellInput.extractCommand("C:\\Users\\me> dir"));
        assertEquals("echo hi > out.txt", ShellInput.extractCommand("user@host:~$ echo hi > out.txt"));
    }
}

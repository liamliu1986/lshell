package com.scterm.ssh;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerminalSessionManagerTest {

    @Test
    void resolvesAiCommandTimeoutWithinSupportedRange() {
        assertEquals(60, TerminalSessionManager.resolveTimeoutSeconds(null, 60));
        assertEquals(1, TerminalSessionManager.resolveTimeoutSeconds(0, 60));
        assertEquals(1, TerminalSessionManager.resolveTimeoutSeconds(-5, 60));
        assertEquals(300, TerminalSessionManager.resolveTimeoutSeconds(301, 60));
        assertEquals(120, TerminalSessionManager.resolveTimeoutSeconds(120, 60));

        // A configured default is also clamped to the exec channel limit.
        assertEquals(300, TerminalSessionManager.resolveTimeoutSeconds(null, 600));
        assertEquals(1, TerminalSessionManager.resolveTimeoutSeconds(null, 0));
    }
}

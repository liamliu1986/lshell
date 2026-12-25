package com.scterm.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FileManagerDirectoryDecisionTest {

    @Test
    void usesReportedTerminalDirectoryOnlyWhenAbsolute() {
        assertEquals("/var/log", FileManagerPanel.resolveInitialRemoteDir("/var/log"));
        assertNull(FileManagerPanel.resolveInitialRemoteDir(null));
        assertNull(FileManagerPanel.resolveInitialRemoteDir("  "));
        assertNull(FileManagerPanel.resolveInitialRemoteDir("relative/path"));
    }

    @Test
    void unknownInitialSftpHomeStillRequiresExplicitUploadConfirmation() {
        assertTrue(FileManagerPanel.requiresUploadConfirmation(false, "/home/ops"));
        assertTrue(FileManagerPanel.requiresUploadConfirmation(true, null));
        assertFalse(FileManagerPanel.requiresUploadConfirmation(true, "/var/log"));
    }
}

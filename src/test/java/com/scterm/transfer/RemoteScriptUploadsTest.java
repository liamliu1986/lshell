package com.scterm.transfer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteScriptUploadsTest {

    @Test
    void sanitizesFileNameAndNormalizesRemoteDirectory() {
        assertEquals("check.sh", RemoteScriptUploads.sanitizeFileName("../check.sh"));
        assertEquals("check.sh", RemoteScriptUploads.sanitizeFileName("C:\\temp\\check.sh"));
        assertEquals("script.sh", RemoteScriptUploads.sanitizeFileName(".."));
        assertEquals("/srv/scripts", RemoteScriptUploads.normalizeDirectory("srv//scripts/./"));
        assertEquals("/var/log", RemoteScriptUploads.normalizeDirectory("/var/./tmp/../log"));
        assertEquals("/", RemoteScriptUploads.normalizeDirectory(null));
    }

    @Test
    void buildsAbsoluteRemotePathAndStableSha256() {
        RemoteScriptUploadPlan plan = RemoteScriptUploads.plan(
                "c1", "Web", "s1", "scripts", "check.sh", "echo ok\n", "OVERWRITE", true);

        assertEquals("/scripts/check.sh", plan.remotePath());
        assertEquals(8, plan.sizeBytes());
        assertEquals("4726de74e6ad02ddb5decee701960c06c6fd91a871f95238350941eed7dbb22a", plan.sha256());
        assertEquals("OVERWRITE", plan.conflictPolicy());
        assertEquals("chmod +x '/scripts/check.sh'", plan.chmodCommand());
        assertFalse(plan.requiresOverwriteDecision());
    }

    @Test
    void defaultsToFailConflictPolicyAndQuotesSingleQuote() {
        RemoteScriptUploadPlan plan = RemoteScriptUploads.plan(
                null, null, null, "/", "a'b.sh", "x", null, false);

        assertEquals("FAIL", plan.conflictPolicy());
        assertTrue(plan.requiresOverwriteDecision());
        assertEquals("/a'b.sh", plan.remotePath());
        assertEquals("chmod +x '/a'\\''b.sh'", RemoteScriptUploads.chmodCommand(plan.remotePath()));
    }

    @Test
    void choosesConservativeDefaultFileNameFromCodeLanguage() {
        assertEquals("script.sh", RemoteScriptUploads.defaultFileName("bash"));
        assertEquals("script.py", RemoteScriptUploads.defaultFileName("Python"));
        assertEquals("script.sh", RemoteScriptUploads.defaultFileName("unknown-device-cli"));
    }

    @Test
    void createsSafeBackupAndRenameNames() {
        assertEquals("check.20261225-103000.sh",
                RemoteScriptUploads.backupFileName("check.sh", "20261225-103000"));
        assertEquals("check.1.sh", RemoteScriptUploads.renamedFileName("check.sh", 1));
        assertEquals("script.2", RemoteScriptUploads.renamedFileName("script", 2));
    }
}

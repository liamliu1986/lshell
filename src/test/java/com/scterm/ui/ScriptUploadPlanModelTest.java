package com.scterm.ui;

import com.scterm.transfer.RemoteScriptUploadPlan;
import com.scterm.transfer.RemoteScriptUploads;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScriptUploadPlanModelTest {

    @Test
    void buildsDialogResultWithNormalizedTargetAndChmodPreview() {
        String code = "#!/bin/sh\necho ok\n";
        RemoteScriptUploadPlan plan = RemoteScriptUploads.plan(
                "c1", "Web", "s1", "srv/scripts", null, code, "BACKUP", true);

        assertEquals("/srv/scripts", plan.remoteDirectory());
        assertEquals("script.sh", plan.fileName());
        assertEquals("/srv/scripts/script.sh", plan.remotePath());
        assertEquals("BACKUP", plan.conflictPolicy());
        assertEquals("chmod +x '/srv/scripts/script.sh'", plan.chmodCommand());
        assertEquals(RemoteScriptUploads.sha256Text(code), plan.sha256());
        assertTrue(plan.sizeBytes() > 0);
    }

    @Test
    void keepsUnknownDirectoryExplicitlyAtRootUntilUserChangesIt() {
        RemoteScriptUploadPlan plan = RemoteScriptUploads.plan(
                "c1", "Web", null, null, "check.sh", "echo ok", "FAIL", false);

        assertEquals("/", plan.remoteDirectory());
        assertEquals("/check.sh", plan.remotePath());
        assertEquals("FAIL", plan.conflictPolicy());
        assertTrue(plan.requiresOverwriteDecision());
    }
}

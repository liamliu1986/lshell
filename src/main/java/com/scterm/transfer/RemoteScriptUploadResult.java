package com.scterm.transfer;

/**
 * 脚本上传结果。执行脚本不属于本结果，必须由用户在终端或 AI 命令审批中另行确认。
 */
public record RemoteScriptUploadResult(
        String remotePath,
        long sizeBytes,
        String sha256,
        String conflictPolicy,
        String backupPath,
        boolean executePermissionAdded
) {
}

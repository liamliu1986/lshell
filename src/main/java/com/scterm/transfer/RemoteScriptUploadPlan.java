package com.scterm.transfer;

/**
 * 脚本上传前的只读计划。
 *
 * <p>它不执行 SFTP、不修改远端文件，也不执行 {@code chmod}；UI 必须向用户展示这些字段，
 * 并把“上传文件”和“后续执行”拆成两次独立确认。</p>
 */
public record RemoteScriptUploadPlan(
        String connectionId,
        String connectionName,
        String sessionId,
        String remoteDirectory,
        String fileName,
        String remotePath,
        long sizeBytes,
        String sha256,
        String conflictPolicy,
        boolean addExecutePermission,
        String chmodCommand
) {
    public static final String POLICY_FAIL = "FAIL";
    public static final String POLICY_OVERWRITE = "OVERWRITE";
    public static final String POLICY_RENAME = "RENAME";
    public static final String POLICY_BACKUP = "BACKUP";

    public RemoteScriptUploadPlan {
        remoteDirectory = RemoteScriptUploads.normalizeDirectory(remoteDirectory);
        fileName = RemoteScriptUploads.sanitizeFileName(fileName);
        remotePath = RemoteScriptUploads.joinRemotePath(remoteDirectory, fileName);
        conflictPolicy = RemoteScriptUploads.normalizePolicy(conflictPolicy);
        sha256 = sha256 == null ? "" : sha256.toLowerCase(java.util.Locale.ROOT);
        chmodCommand = addExecutePermission ? RemoteScriptUploads.chmodCommand(remotePath) : null;
    }

    public boolean requiresOverwriteDecision() {
        return POLICY_FAIL.equals(conflictPolicy);
    }
}

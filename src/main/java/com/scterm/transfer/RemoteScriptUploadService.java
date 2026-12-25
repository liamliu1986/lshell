package com.scterm.transfer;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 通过既有 SFTP 通道上传 AI/本地脚本。
 *
 * <p>该服务刻意不打开 Shell、不执行 {@code chmod} 命令、不运行上传后的脚本；
 * 执行权限通过 SFTP 属性设置，执行动作仍由终端或 AI 审批链路单独授权。</p>
 */
public final class RemoteScriptUploadService {

    private static final DateTimeFormatter BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private RemoteScriptUploadService() {
    }

    public static RemoteScriptUploadResult uploadText(ChannelSftp sftp, RemoteScriptUploadPlan plan, String content)
            throws SftpException {
        if (sftp == null) {
            throw new IllegalArgumentException("SFTP 通道不能为空");
        }
        if (plan == null) {
            throw new IllegalArgumentException("上传计划不能为空");
        }
        byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
        String requestedPath = plan.remotePath();
        String finalPath = requestedPath;
        String backupPath = null;

        ensureRemoteDirectory(sftp, plan.remoteDirectory());

        boolean exists = exists(sftp, requestedPath);
        if (exists) {
            switch (plan.conflictPolicy()) {
                case RemoteScriptUploadPlan.POLICY_FAIL -> throw new SftpException(
                        ChannelSftp.SSH_FX_FAILURE, "远程文件已存在：" + requestedPath);
                case RemoteScriptUploadPlan.POLICY_RENAME -> finalPath = resolveAvailableName(sftp, requestedPath);
                case RemoteScriptUploadPlan.POLICY_BACKUP -> {
                    backupPath = backupExisting(sftp, requestedPath);
                    sftp.put(new ByteArrayInputStream(bytes), requestedPath, ChannelSftp.OVERWRITE);
                    finalPath = requestedPath;
                }
                case RemoteScriptUploadPlan.POLICY_OVERWRITE ->
                    sftp.put(new ByteArrayInputStream(bytes), requestedPath, ChannelSftp.OVERWRITE);
                default -> throw new SftpException(ChannelSftp.SSH_FX_FAILURE,
                        "不支持的冲突策略：" + plan.conflictPolicy());
            }
        } else {
            sftp.put(new ByteArrayInputStream(bytes), requestedPath, ChannelSftp.OVERWRITE);
        }

        boolean chmodApplied = false;
        if (plan.addExecutePermission()) {
            SftpATTRS attrs = sftp.stat(finalPath);
            int permissions = attrs.getPermissions() | 0b001_001_001;
            sftp.chmod(permissions, finalPath);
            chmodApplied = true;
        }

        return new RemoteScriptUploadResult(finalPath, bytes.length,
                RemoteScriptUploads.sha256Text(new String(bytes, StandardCharsets.UTF_8)),
                plan.conflictPolicy(), backupPath, chmodApplied);
    }

    public static void ensureRemoteDirectory(ChannelSftp sftp, String absoluteDirectory) throws SftpException {
        String dir = RemoteScriptUploads.normalizeDirectory(absoluteDirectory);
        if ("/".equals(dir)) {
            return;
        }
        String[] parts = dir.split("/");
        StringBuilder current = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            current.append('/').append(part);
            String path = current.toString();
            try {
                SftpATTRS attrs = sftp.stat(path);
                if (!attrs.isDir()) {
                    throw new SftpException(ChannelSftp.SSH_FX_FAILURE, "远程路径不是目录：" + path);
                }
            } catch (SftpException ex) {
                if (ex.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                    sftp.mkdir(path);
                } else {
                    throw ex;
                }
            }
        }
    }

    private static boolean exists(ChannelSftp sftp, String path) {
        try {
            sftp.stat(path);
            return true;
        } catch (SftpException ex) {
            return false;
        }
    }

    private static String backupExisting(ChannelSftp sftp, String path) throws SftpException {
        String parent = parent(path);
        String name = fileName(path);
        String backupName = RemoteScriptUploads.backupFileName(name, LocalDateTime.now().format(BACKUP_STAMP));
        String backup = RemoteScriptUploads.joinRemotePath(parent, backupName);
        int suffix = 1;
        while (exists(sftp, backup)) {
            backupName = RemoteScriptUploads.backupFileName(name,
                    LocalDateTime.now().format(BACKUP_STAMP) + "-" + suffix);
            backup = RemoteScriptUploads.joinRemotePath(parent, backupName);
            suffix++;
        }
        sftp.rename(path, backup);
        return backup;
    }

    private static String resolveAvailableName(ChannelSftp sftp, String path) {
        String parent = parent(path);
        String name = fileName(path);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10_000; i++) {
            String candidateName = base + "." + i + extension;
            String candidate = RemoteScriptUploads.joinRemotePath(parent, candidateName);
            if (!exists(sftp, candidate)) {
                return candidate;
            }
        }
        return RemoteScriptUploads.joinRemotePath(parent,
                base + "." + System.currentTimeMillis() + extension);
    }

    private static String parent(String absolutePath) {
        int slash = absolutePath.lastIndexOf('/');
        if (slash <= 0) {
            return "/";
        }
        return absolutePath.substring(0, slash);
    }

    private static String fileName(String absolutePath) {
        int slash = absolutePath.lastIndexOf('/');
        return slash < 0 ? absolutePath : absolutePath.substring(slash + 1);
    }
}

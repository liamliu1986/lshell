package com.lshell.ui;

import com.lshell.config.AppProperties;
import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.service.ConnectionService;
import com.lshell.service.ConnectionTransferService;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.file.Path;
import java.util.List;

/**
 * Desktop dialogs for the fixed-format connection transfer:
 * exporting connections into a {@code lshell-connections-*.json} file and
 * asking for the export passphrase when an encrypted file is imported.
 */
public final class ConnectionTransferDialog {

    private ConnectionTransferDialog() {
    }

    /** Opens the export dialog; returns true when a file was written. */
    public static boolean showExport(Component parent, AppContext context, ToastStack toasts) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "导出连接", JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        List<ConnectionDto> connections = context.connections.list();
        int folders = context.connections.listFolders().size();

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JPanel form = new JPanel();
        form.setOpaque(false);
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));

        JLabel title = Widgets.boldLabel("导出为 Smartchat Term 导出文件", 15, Theme.TEXT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(title);
        form.add(Box.createVerticalStrut(8));

        JLabel summary = Widgets.label("将导出 " + connections.size() + " 个连接、" + folders + " 个目录，"
                + "文件格式固定为 lshell-connections JSON，可用于跨机器迁移。", 12, Theme.TEXT_MUTED);
        summary.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(summary);
        form.add(Box.createVerticalStrut(14));

        JCheckBox includeSecrets = new JCheckBox("包含密码等敏感信息");
        includeSecrets.setOpaque(false);
        includeSecrets.setFocusable(false);
        includeSecrets.setFont(Theme.ui(12.5f));
        includeSecrets.setForeground(Theme.TEXT_SOFT);
        includeSecrets.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(includeSecrets);
        form.add(Box.createVerticalStrut(6));

        JLabel secretHint = Widgets.label("勾选后必须设置导出密码，密码与私钥口令将以 AES-256-GCM 加密写入文件；"
                + "不勾选则只导出主机、账号与目录等基本信息。", 11.5f, Theme.TEXT_FAINT);
        secretHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(secretHint);
        form.add(Box.createVerticalStrut(10));

        JPanel passRow = new JPanel(new BorderLayout(10, 0));
        passRow.setOpaque(false);
        passRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel passLabel = Widgets.boldLabel("导出密码", 11.5f, Theme.TEXT_MUTED);
        JPasswordField passField = Widgets.passwordField("至少 4 个字符");
        passField.setEnabled(false);
        passField.setPreferredSize(new Dimension(260, 36));
        passRow.add(passLabel, BorderLayout.WEST);
        passRow.add(passField, BorderLayout.CENTER);
        form.add(passRow);
        form.add(Box.createVerticalStrut(4));

        JLabel passStatus = Widgets.label("", 11, Theme.TEXT_FAINT);
        passStatus.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(passStatus);
        form.add(Box.createVerticalStrut(12));

        JLabel formatHint = Widgets.label("文件格式：lshell-connections v1（JSON）　"
                + "文件名示例：" + ConnectionTransferService.suggestedFileName(), 11, Theme.TEXT_FAINT);
        formatHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(formatHint);

        includeSecrets.addActionListener(e -> {
            passField.setEnabled(includeSecrets.isSelected());
            passStatus.setText(includeSecrets.isSelected() ? "请输入导出密码，稍后导入时需要它解密。" : "");
        });

        root.add(form, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setOpaque(false);
        JLabel status = Widgets.label("", 12, Theme.TEXT_MUTED);
        footer.add(status, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = Widgets.secondaryButton("取消", null);
        cancel.addActionListener(e -> dialog.dispose());
        JButton exportBtn = Widgets.primaryButton("选择位置并导出", Icons.of("upload", 15, new Color(0x04121f)));
        buttons.add(cancel);
        buttons.add(exportBtn);
        footer.add(buttons, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        final boolean[] exported = {false};
        exportBtn.addActionListener(e -> {
            if (includeSecrets.isSelected()) {
                String pass = new String(passField.getPassword());
                if (pass.length() < 4) {
                    status.setText("导出密码至少需要 4 个字符。");
                    status.setForeground(Theme.RED);
                    return;
                }
            }
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("保存连接导出文件");
            chooser.setFileFilter(new FileNameExtensionFilter("Smartchat Term 连接导出文件 (*.json)", "json"));
            chooser.setSelectedFile(new File(System.getProperty("user.home"),
                    ConnectionTransferService.suggestedFileName()));
            if (chooser.showSaveDialog(dialog) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            File target = chooser.getSelectedFile();
            if (!target.getName().endsWith(ConnectionTransferService.FILE_SUFFIX)) {
                target = new File(target.getParentFile(), target.getName() + ConnectionTransferService.FILE_SUFFIX);
            }
            try {
                ConnectionTransferService.ExportOptions options = new ConnectionTransferService.ExportOptions(
                        includeSecrets.isSelected(),
                        includeSecrets.isSelected() ? new String(passField.getPassword()) : null);
                ConnectionTransferService.ExportSummary summaryResult =
                        new ConnectionTransferService().exportTo(context.connections, target.toPath(), options);
                exported[0] = true;
                toasts.success("已导出 " + summaryResult.connections() + " 个连接、"
                        + summaryResult.folders() + " 个目录到 " + target.getName()
                        + (summaryResult.secretsIncluded() ? "（敏感信息已加密）" : ""));
                dialog.dispose();
            } catch (Exception ex) {
                status.setText("导出失败：" + ex.getMessage());
                status.setForeground(Theme.RED);
            }
        });

        dialog.setContentPane(root);
        dialog.pack();
        dialog.setSize(620, Math.max(420, dialog.getHeight()));
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        return exported[0];
    }

    /** Asks for the export passphrase; returns null when the user cancels. */
    public static String askPassphrase(Component parent, String fileName) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "输入导出密码", JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JPanel form = new JPanel();
        form.setOpaque(false);
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));

        JLabel title = Widgets.boldLabel("该导出文件包含加密的密码", 14, Theme.TEXT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(title);
        form.add(Box.createVerticalStrut(10));

        JLabel detail = Widgets.label("<html><body style='width:420px'>请输入导出「" + escapeHtml(fileName)
                + "」时设置的导出密码，用于解密其中的密码与私钥口令。</body></html>", 12, Theme.TEXT_MUTED);
        detail.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(detail);
        form.add(Box.createVerticalStrut(12));

        JPasswordField field = Widgets.passwordField("导出密码");
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        field.setPreferredSize(new Dimension(480, 38));
        field.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        form.add(field);
        form.add(Box.createVerticalStrut(14));

        root.add(form, BorderLayout.CENTER);

        final String[] result = {null};
        JButton cancel = Widgets.secondaryButton("取消", null);
        cancel.addActionListener(e -> dialog.dispose());
        JButton ok = Widgets.primaryButton("确定", Icons.of("check", 15, new Color(0x04121f)));
        ok.addActionListener(e -> {
            result[0] = new String(field.getPassword());
            dialog.dispose();
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(ok);
        root.add(buttons, BorderLayout.SOUTH);

        dialog.getRootPane().setDefaultButton(ok);
        dialog.setContentPane(root);
        dialog.pack();
        dialog.setSize(540, Math.max(230, dialog.getHeight()));
        dialog.setLocationRelativeTo(parent);
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                field.setText("");
            }
        });
        dialog.setVisible(true);
        return result[0] == null || result[0].isEmpty() ? null : result[0];
    }

    private static String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

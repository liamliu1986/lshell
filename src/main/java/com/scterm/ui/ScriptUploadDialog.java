package com.scterm.ui;

import com.scterm.transfer.RemoteScriptUploadPlan;
import com.scterm.transfer.RemoteScriptUploads;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;

/**
 * AI 代码块上传前预览对话框。
 *
 * <p>这里只收集上传计划；“上传并执行”也会先返回计划，由调用方在上传成功后再次展示
 * 完整命令并走既有批准/执行链路。对话框自身不连接 SFTP，也不执行远程命令。</p>
 */
public final class ScriptUploadDialog extends JDialog {

    public record Result(RemoteScriptUploadPlan plan, boolean runAfterUpload) {
    }

    /** 由主窗口装配：打开远程 SFTP 目录选择器并返回绝对目录；取消时返回原值或 null。 */
    public interface DirectoryBrowser {
        String browse(String initialPath);
    }

    private final String content;
    private final DirectoryBrowser directoryBrowser;
    private final JTextField directoryField = Widgets.textField("/path");
    private final JTextField fileNameField = Widgets.textField("script.sh");
    private final JComboBox<String> policyCombo = new JComboBox<>(new String[]{
            "遇到同名文件先询问（FAIL）", "直接覆盖（OVERWRITE）", "自动重命名（RENAME）", "备份旧文件（BACKUP）"
    });
    private final JCheckBox executableCheck = new JCheckBox("通过 SFTP 添加可执行权限（不执行脚本）");
    private final JLabel sizeLabel = new JLabel();
    private final JTextArea shaArea = new JTextArea(2, 34);
    private final JTextArea commandArea = new JTextArea(2, 34);
    private final JLabel directoryWarning = new JLabel(" ");
    private final JButtonHint uploadHint = new JButtonHint();
    private Result result;

    private ScriptUploadDialog(Window owner, Component parent, String targetLabel, String initialDirectory,
                               String initialFileName, String language, String content,
                               DirectoryBrowser directoryBrowser) {
        super(owner, "上传脚本到指定连接", DEFAULT_MODALITY_TYPE);
        this.content = content == null ? "" : content;
        this.directoryBrowser = directoryBrowser;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(true);

        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));
        root.add(buildForm(targetLabel, initialDirectory, initialFileName, language), BorderLayout.CENTER);
        root.add(buildActions(), BorderLayout.SOUTH);

        setContentPane(root);
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setMinimumSize(new Dimension(560, getHeight()));
        setLocationRelativeTo(parent);
    }

    public static Result show(Component parent, String targetLabel, String initialDirectory,
                              String initialFileName, String language, String content,
                              DirectoryBrowser directoryBrowser) {
        Window owner = SwingUtilities.getWindowAncestor(parent);
        ScriptUploadDialog dialog = new ScriptUploadDialog(owner, parent, targetLabel, initialDirectory,
                initialFileName, language, content, directoryBrowser);
        dialog.setVisible(true);
        return dialog.result;
    }

    private JComponent buildForm(String targetLabel, String initialDirectory, String initialFileName,
                                 String language) {
        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.insets = new Insets(4, 0, 4, 10);

        addRow(form, gbc, "目标连接", readOnlyValue(targetLabel));
        addRow(form, gbc, "远程目录", buildDirectoryField());

        boolean directoryKnown = initialDirectory != null && !initialDirectory.isBlank();
        directoryField.setText(directoryKnown ? RemoteScriptUploads.normalizeDirectory(initialDirectory) : "");
        directoryWarning.setText(directoryKnown ? " " : "终端尚未上报 Shell 当前目录；请输入或确认绝对目录，留空不会默认使用家目录。");
        directoryWarning.setFont(Theme.ui(11.5f));
        directoryWarning.setForeground(directoryKnown ? Theme.TEXT_FAINT : Theme.AMBER);
        gbc.gridx = 1;
        gbc.gridy++;
        gbc.insets = new Insets(0, 0, 2, 0);
        form.add(directoryWarning, gbc);

        addRow(form, gbc, "文件名", fileNameField);

        fileNameField.setText(RemoteScriptUploads.sanitizeFileName(
                initialFileName == null || initialFileName.isBlank()
                        ? RemoteScriptUploads.defaultFileName(language) : initialFileName));
        directoryField.getDocument().addDocumentListener(new SimpleDocumentListener(this::refreshPreview));
        fileNameField.getDocument().addDocumentListener(new SimpleDocumentListener(this::refreshPreview));

        policyCombo.setSelectedIndex(0);
        Widgets.styleInput(policyCombo);
        policyCombo.addActionListener(e -> refreshPreview());
        addRow(form, gbc, "同名文件", policyCombo);

        executableCheck.setSelected(true);
        styleCheck(executableCheck);
        executableCheck.addActionListener(e -> refreshPreview());
        addRow(form, gbc, "权限", executableCheck);

        sizeLabel.setFont(Theme.ui(12.5f));
        sizeLabel.setForeground(Theme.TEXT_SOFT);
        addRow(form, gbc, "大小", sizeLabel);

        shaArea.setEditable(false);
        shaArea.setFont(Theme.mono(11.5f));
        shaArea.setLineWrap(true);
        shaArea.setWrapStyleWord(true);
        shaArea.setBackground(Theme.BG_CODE);
        shaArea.setForeground(Theme.TEXT_SOFT);
        shaArea.setBorder(BorderFactory.createEmptyBorder(7, 9, 7, 9));
        addRow(form, gbc, "SHA-256", inScroll(shaArea));

        commandArea.setEditable(false);
        commandArea.setFont(Theme.mono(11.5f));
        commandArea.setLineWrap(true);
        commandArea.setWrapStyleWord(true);
        commandArea.setBackground(Theme.BG_CODE);
        commandArea.setForeground(new Color(0xf6c98b));
        commandArea.setBorder(BorderFactory.createEmptyBorder(7, 9, 7, 9));
        addRow(form, gbc, "权限命令预览", inScroll(commandArea));

        JTextArea notice = Widgets.wrapped("第一版通过 SFTP 上传；不会向交互 Shell 注入包装语法。"
                + "“上传并执行”会在上传成功后再次展示完整命令并要求批准。", Theme.ui(12f), Theme.TEXT_MUTED, 48, 3);
        gbc.gridx = 0;
        gbc.gridy++;
        gbc.gridwidth = 2;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(10, 0, 0, 0);
        form.add(notice, gbc);

        refreshPreview();
        return form;
    }

    private JComponent buildDirectoryField() {
        JPanel panel = new JPanel(new BorderLayout(6, 0));
        panel.setOpaque(false);
        panel.add(directoryField, BorderLayout.CENTER);
        if (directoryBrowser != null) {
            JButton browse = Widgets.secondaryButton("浏览…", null);
            browse.addActionListener(e -> {
                try {
                    String selected = directoryBrowser.browse(directoryField.getText());
                    if (selected != null && !selected.isBlank()) {
                        directoryField.setText(RemoteScriptUploads.normalizeDirectory(selected));
                    }
                } catch (Exception ex) {
                    javax.swing.JOptionPane.showMessageDialog(this,
                            ex.getMessage() == null ? "无法打开远程目录浏览器" : ex.getMessage(),
                            "目录浏览不可用", javax.swing.JOptionPane.WARNING_MESSAGE);
                }
            });
            panel.add(browse, BorderLayout.EAST);
        }
        return panel;
    }

    private JComponent buildActions() {
        JPanel actions = new JPanel(new BorderLayout(10, 0));
        actions.setOpaque(false);

        JLabel hint = new JLabel(" ");
        hint.setFont(Theme.ui(11.5f));
        hint.setForeground(Theme.TEXT_FAINT);
        actions.add(hint, BorderLayout.WEST);
        uploadHint.label = hint;

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = Widgets.secondaryButton("取消", null);
        cancel.addActionListener(e -> dispose());
        JButton uploadOnly = Widgets.secondaryButton("只上传", null);
        uploadOnly.addActionListener(e -> submit(false));
        JButton uploadAndRun = Widgets.primaryButton("上传并执行…", null);
        uploadAndRun.addActionListener(e -> submit(true));
        buttons.add(cancel);
        buttons.add(uploadOnly);
        buttons.add(uploadAndRun);
        actions.add(buttons, BorderLayout.EAST);
        getRootPane().setDefaultButton(uploadOnly);
        return actions;
    }

    private void submit(boolean runAfterUpload) {
        RemoteScriptUploadPlan plan = currentPlan();
        if (plan == null) {
            uploadHint.label.setText("远程目录或文件名无效。");
            uploadHint.label.setForeground(Theme.RED);
            return;
        }
        result = new Result(plan, runAfterUpload);
        dispose();
    }

    private RemoteScriptUploadPlan currentPlan() {
        String dir = directoryField.getText();
        String name = fileNameField.getText();
        if (dir == null || dir.isBlank() || name == null || name.isBlank() || name.contains("/")
                || name.contains("\\") || ".".equals(name) || "..".equals(name)) {
            return null;
        }
        if (!RemoteScriptUploads.normalizeDirectory(dir).startsWith("/")) {
            return null;
        }
        return RemoteScriptUploads.plan(null, null, null, dir, name, content,
                policyAt(policyCombo.getSelectedIndex()), executableCheck.isSelected());
    }

    private void refreshPreview() {
        boolean directoryKnown = !directoryField.getText().isBlank();
        directoryWarning.setText(directoryKnown ? " "
                : "终端尚未上报 Shell 当前目录；请输入或确认绝对目录，留空不会默认使用家目录。");
        directoryWarning.setForeground(directoryKnown ? Theme.TEXT_FAINT : Theme.AMBER);
        RemoteScriptUploadPlan plan = currentPlan();
        if (plan == null) {
            sizeLabel.setText(directoryKnown ? "文件名无效" : "等待输入远程绝对目录");
            shaArea.setText("");
            commandArea.setText("");
            return;
        }
        sizeLabel.setText(formatBytes(plan.sizeBytes()) + "（UTF-8）");
        shaArea.setText(plan.sha256());
        commandArea.setText(plan.addExecutePermission() ? plan.chmodCommand() : "（不修改执行权限）");
        commandArea.setCaretPosition(0);
    }

    private static String policyAt(int index) {
        return switch (index) {
            case 1 -> RemoteScriptUploadPlan.POLICY_OVERWRITE;
            case 2 -> RemoteScriptUploadPlan.POLICY_RENAME;
            case 3 -> RemoteScriptUploadPlan.POLICY_BACKUP;
            default -> RemoteScriptUploadPlan.POLICY_FAIL;
        };
    }

    private static JComponent inScroll(JTextArea area) {
        JScrollPane scroll = new JScrollPane(area);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        return scroll;
    }

    private static JLabel readOnlyValue(String value) {
        JLabel label = new JLabel(value == null || value.isBlank() ? "未知目标" : value);
        label.setFont(Theme.uiBold(12.5f));
        label.setForeground(Theme.TEXT);
        return label;
    }

    private static void addRow(JPanel panel, GridBagConstraints gbc, String label, JComponent field) {
        gbc.gridwidth = 1;
        gbc.weightx = 0;
        gbc.fill = GridBagConstraints.NONE;
        gbc.gridx = 0;
        gbc.gridy++;
        gbc.insets = new Insets(5, 0, 5, 10);
        JLabel title = new JLabel(label);
        title.setFont(Theme.ui(12.5f));
        title.setForeground(Theme.TEXT_MUTED);
        panel.add(title, gbc);

        gbc.gridx = 1;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        panel.add(field, gbc);
    }

    private static void styleCheck(JCheckBox check) {
        check.setOpaque(false);
        check.setFont(Theme.ui(12.5f));
        check.setForeground(Theme.TEXT_SOFT);
        check.setFocusPainted(false);
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double value = bytes;
        String[] units = {"B", "KB", "MB", "GB"};
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(java.util.Locale.ROOT, "%.1f %s", value, units[unit]);
    }

    private static final class JButtonHint {
        JLabel label;
    }

    private static final class SimpleDocumentListener implements javax.swing.event.DocumentListener {
        private final Runnable action;

        private SimpleDocumentListener(Runnable action) {
            this.action = action;
        }

        @Override
        public void insertUpdate(javax.swing.event.DocumentEvent e) {
            action.run();
        }

        @Override
        public void removeUpdate(javax.swing.event.DocumentEvent e) {
            action.run();
        }

        @Override
        public void changedUpdate(javax.swing.event.DocumentEvent e) {
            action.run();
        }
    }
}

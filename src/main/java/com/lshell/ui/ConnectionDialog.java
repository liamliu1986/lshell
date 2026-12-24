package com.lshell.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.lshell.common.ApiException;
import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.dto.ConnectionDtos.ConnectionRequest;
import com.lshell.model.AuthType;
import com.lshell.model.HostKeyPolicy;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Modal create/edit form for an SSH connection profile. In edit mode secrets
 * follow the preserve/clear/replace contract: leaving a secret blank keeps the
 * stored value, ticking "clear" removes it, typing a value replaces it.
 */
public final class ConnectionDialog {

    private static final AuthType[] AUTH_TYPES = {AuthType.PASSWORD, AuthType.PRIVATE_KEY};
    private static final String[] AUTH_LABELS = {"密码认证", "私钥认证 (Public Key)"};
    private static final HostKeyPolicy[] POLICIES = {HostKeyPolicy.ACCEPT_NEW, HostKeyPolicy.STRICT};
    private static final String[] POLICY_LABELS = {"首次连接自动信任 (ACCEPT_NEW)", "严格校验 known_hosts (STRICT)"};
    private static final String PRODUCTION_RULES = "生产环境：优先只读检查；任何修改、重启、删除或发布操作前说明影响和回滚方案，并先备份关键配置与数据；未经明确批准不得执行。";
    private static final String TEST_RULES = "测试环境：可提出更直接的验证步骤；修改前说明影响，仍须逐项等待用户批准；结束后报告验证结果。";

    private ConnectionDialog() {
    }

    /** Result of the dialog; {@code null} from {@link #open} means cancelled. */
    public record Result(ConnectionDto connection, boolean connectNow) {
    }

    public static Result open(Component parent, AppContext context, ConnectionDto existing) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, existing == null ? "新建连接" : "编辑连接",
                JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setResizable(true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        boolean editing = existing != null;

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);

        // ---- Header ----
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(18, 22, 14, 22));
        Color accent = existing == null ? Theme.ACCENT : Theme.INDIGO;
        JComponent tile = Widgets.iconTile(Icons.of(existing == null ? "plus" : "edit", 19, accent),
                Theme.alpha(accent, 30), 40);
        header.add(tile, BorderLayout.WEST);
        JPanel headerTexts = new JPanel(new BorderLayout(0, 3));
        headerTexts.setOpaque(false);
        headerTexts.add(Widgets.boldLabel(existing == null ? "新建 SSH 连接" : "编辑 SSH 连接", 16, Theme.TEXT),
                BorderLayout.NORTH);
        headerTexts.add(Widgets.label(existing == null
                        ? "填写服务器的连接与认证信息，凭据仅加密保存在本机。"
                        : "修改连接信息；留空的密码或口令会保留原值。", 12, Theme.TEXT_MUTED),
                BorderLayout.SOUTH);
        header.add(headerTexts, BorderLayout.CENTER);
        root.add(header, BorderLayout.NORTH);

        // ---- Form fields ----
        JTextField nameField = Widgets.textField("例如：生产环境 Web 服务器");
        JTextField hostField = Widgets.textField("例如：192.168.1.10 或 example.com");
        JTextField portField = Widgets.textField("22");
        JTextField userField = Widgets.textField("例如：root");
        JComboBox<String> authCombo = new JComboBox<>(AUTH_LABELS);
        Widgets.styleInput(authCombo);
        JPasswordField passwordField = Widgets.passwordField(
                editing && existing.hasPassword() ? "已保存密码，留空保持不变" : "SSH 登录密码");
        JPasswordField passphraseField = Widgets.passwordField(
                editing && existing.hasPassphrase() ? "已保存口令，留空保持不变" : "私钥口令（可选）");
        JTextField keyPathField = Widgets.textField("例如：~/.ssh/id_ed25519");
        JComboBox<String> groupCombo = new JComboBox<>();
        groupCombo.setEditable(true);
        Widgets.styleInput(groupCombo);
        groupCombo.addItem(com.lshell.service.ConnectionService.ROOT_GROUP);
        try {
            for (String folder : context.connections.listFolders()) {
                groupCombo.addItem(folder);
            }
        } catch (RuntimeException ignored) {
            // Directory list is optional; the user can still type a path.
        }
        groupCombo.setToolTipText("选择已有目录，或输入目录路径（用 / 分隔多级目录，例如：生产环境/电商）");
        JComboBox<String> policyCombo = new JComboBox<>(POLICY_LABELS);
        Widgets.styleInput(policyCombo);
        JTextArea descArea = new JTextArea(2, 20);
        descArea.setFont(Theme.ui(13));
        descArea.setForeground(Theme.TEXT);
        descArea.setCaretColor(Theme.TEXT);
        descArea.setLineWrap(true);
        descArea.setWrapStyleWord(true);
        descArea.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "可选：备注这台服务器的用途");
        Widgets.roundedTextArea(descArea);

        JTextArea aiRulesArea = new JTextArea(4, 20);
        aiRulesArea.setFont(Theme.ui(12.5f));
        aiRulesArea.setForeground(Theme.TEXT);
        aiRulesArea.setCaretColor(Theme.TEXT);
        aiRulesArea.setLineWrap(true);
        aiRulesArea.setWrapStyleWord(true);
        aiRulesArea.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT,
                "可选：例如“所有变更必须先备份”“禁止重启服务”");
        Widgets.roundedTextArea(aiRulesArea);
        JScrollPane aiRulesScroll = new JScrollPane(aiRulesArea);
        aiRulesScroll.setBorder(BorderFactory.createEmptyBorder());
        aiRulesScroll.setOpaque(false);
        aiRulesScroll.getViewport().setOpaque(false);
        aiRulesScroll.setPreferredSize(new Dimension(500, 76));
        aiRulesScroll.getVerticalScrollBar().setUnitIncrement(14);
        Widgets.styleScrollBar(aiRulesScroll.getVerticalScrollBar());
        JLabel aiRulesCount = Widgets.label("0 / 4000", 10.5f, Theme.TEXT_FAINT);
        aiRulesCount.setHorizontalAlignment(SwingConstants.RIGHT);
        JButton productionTemplate = Widgets.secondaryButton("追加生产规范", null);
        JButton testTemplate = Widgets.secondaryButton("追加测试规范", null);
        for (JButton b : new JButton[]{productionTemplate, testTemplate}) {
            b.setFont(Theme.ui(11));
            b.setFocusable(false);
            b.setToolTipText("将模板追加到现有规则，不覆盖已经填写的内容");
        }
        productionTemplate.addActionListener(e -> appendTemplate(aiRulesArea, PRODUCTION_RULES));
        testTemplate.addActionListener(e -> appendTemplate(aiRulesArea, TEST_RULES));
        JPanel aiTemplateRow = Widgets.transparent(new BorderLayout(8, 4));
        JPanel templateButtons = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 6, 0));
        templateButtons.add(productionTemplate);
        templateButtons.add(testTemplate);
        aiTemplateRow.add(templateButtons, BorderLayout.WEST);
        aiTemplateRow.add(aiRulesCount, BorderLayout.EAST);
        JPanel aiRulesField = Widgets.transparent(new BorderLayout(0, 5));
        aiRulesField.add(aiRulesScroll, BorderLayout.CENTER);
        aiRulesField.add(aiTemplateRow, BorderLayout.SOUTH);
        JPanel aiRulesGroup = fieldGroup("AI 连接级补充规则（可选）", aiRulesField);
        JTextArea aiWarning = Widgets.wrapped(
                "仅约束回答与操作偏好，不能跳过本地风险检查、命令确认或人工审批。",
                Theme.ui(11f), Theme.TEXT_MUTED, 60, 2);
        aiWarning.setAlignmentX(Component.LEFT_ALIGNMENT);
        aiWarning.setFocusable(false);

        JCheckBox clearPassword = styledCheck("清除已保存的密码");
        JCheckBox clearPassphrase = styledCheck("清除已保存的私钥口令");
        clearPassword.setVisible(false);
        clearPassphrase.setVisible(false);
        JLabel passwordState = Widgets.label("", 11, Theme.TEXT_FAINT);

        // Toggle state
        final int[] authIndex = {0};
        CardLayout authCards = new CardLayout();
        JPanel authDeck = Widgets.transparent(authCards);

        if (editing) {
            nameField.setText(existing.name());
            hostField.setText(existing.host());
            portField.setText(String.valueOf(existing.port()));
            userField.setText(existing.username());
            if (existing.authType() == AuthType.PRIVATE_KEY) {
                authIndex[0] = 1;
            }
            authCombo.setSelectedIndex(authIndex[0]);
            keyPathField.setText(existing.privateKeyPath() == null ? "" : existing.privateKeyPath());
            groupCombo.setSelectedItem(existing.group() == null || "默认".equals(existing.group())
                    || existing.group().isBlank() ? com.lshell.service.ConnectionService.ROOT_GROUP : existing.group());
            policyCombo.setSelectedIndex(existing.hostKeyPolicy() == HostKeyPolicy.STRICT ? 1 : 0);
            descArea.setText(existing.description() == null ? "" : existing.description());
            aiRulesArea.setText(existing.aiRules() == null ? "" : existing.aiRules());
            if (existing.hasPassword()) {
                passwordState.setText("已保存加密密码，留空保持不变");
            }
            clearPassword.setVisible(existing.hasPassword());
            clearPassphrase.setVisible(existing.hasPassphrase());
        } else {
            userField.setText(System.getProperty("user.name", ""));
            passwordState.setText("密码将以 AES-256-GCM 加密保存在本机");
        }
        Runnable updateRulesCount = () -> aiRulesCount.setText(aiRulesArea.getText().strip().length() + " / 4000");
        aiRulesArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { updateRulesCount.run(); }
            @Override public void removeUpdate(DocumentEvent e) { updateRulesCount.run(); }
            @Override public void changedUpdate(DocumentEvent e) { updateRulesCount.run(); }
        });
        updateRulesCount.run();
        if (!editing || !existing.hasPassphrase()) {
            passphraseField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "私钥口令（可选）");
        }

        // Password panel
        JPanel passwordPanel = Widgets.transparent(new BorderLayout(0, 6));
        passwordPanel.add(passwordField, BorderLayout.NORTH);
        JPanel passwordMeta = Widgets.transparent(new BorderLayout(8, 0));
        passwordMeta.add(passwordState, BorderLayout.WEST);
        passwordMeta.add(clearPassword, BorderLayout.EAST);
        passwordPanel.add(passwordMeta, BorderLayout.SOUTH);
        authDeck.add(passwordPanel, "password");

        // Private key panel
        JPanel keyPanel = Widgets.transparent(new BorderLayout(0, 6));
        JPanel keyRow = Widgets.transparent(new BorderLayout(8, 0));
        keyRow.add(keyPathField, BorderLayout.CENTER);
        JButton browse = Widgets.secondaryButton("浏览…", Icons.of("folder", 14, Theme.TEXT_SOFT));
        browse.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #13203a; foreground: #e6edf8; borderColor: #2b3d5a; hoverBackground: #1a2c4c;"
                + " pressedBackground: #0f1a2f; margin: 7, 10, 7, 10;");
        browse.addActionListener(e -> chooseKeyFile(dialog, keyPathField));
        keyRow.add(browse, BorderLayout.EAST);
        keyPanel.add(keyRow, BorderLayout.NORTH);
        JPanel passRow = Widgets.transparent(new BorderLayout(8, 0));
        passRow.add(passphraseField, BorderLayout.CENTER);
        passRow.add(clearPassphrase, BorderLayout.EAST);
        keyPanel.add(passRow, BorderLayout.SOUTH);
        authDeck.add(keyPanel, "key");

        authCombo.addActionListener(e -> {
            authIndex[0] = authCombo.getSelectedIndex();
            authCards.show(authDeck, authIndex[0] == 1 ? "key" : "password");
            dialog.revalidate();
            dialog.pack();
        });
        authCards.show(authDeck, authIndex[0] == 1 ? "key" : "password");

        // ---- Compose form ----
        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints formGc = new GridBagConstraints();
        formGc.gridx = 0;
        formGc.gridy = 0;
        formGc.fill = GridBagConstraints.HORIZONTAL;
        formGc.anchor = GridBagConstraints.WEST;
        formGc.weightx = 1;

        addFieldPair(form, formGc, "连接名称", nameField, "端口", portField, 120);
        addFormRow(form, formGc, fieldGroup("主机地址", hostField));
        addFieldPair(form, formGc, "用户名", userField, "所属目录", groupCombo, 190);
        addFormRow(form, formGc, fieldGroup("认证方式", authCombo));
        addFormRow(form, formGc, authDeck, 6);
        addFormRow(form, formGc, fieldGroup("主机密钥校验策略", policyCombo));
        addFormRow(form, formGc, fieldGroup("备注（可选）", descArea));
        addFormRow(form, formGc, aiRulesGroup);
        addFormRow(form, formGc, aiWarning, 0);

        ScrollableFormPanel formWrap = new ScrollableFormPanel(new BorderLayout());
        formWrap.setOpaque(false);
        formWrap.setBorder(BorderFactory.createEmptyBorder(0, 22, 6, 22));
        formWrap.add(form, BorderLayout.NORTH);

        JScrollPane formScroll = new JScrollPane(formWrap);
        formScroll.setBorder(BorderFactory.createEmptyBorder());
        formScroll.setOpaque(false);
        formScroll.getViewport().setOpaque(false);
        formScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        formScroll.getVerticalScrollBar().setUnitIncrement(16);
        Widgets.styleScrollBar(formScroll.getVerticalScrollBar());
        formScroll.setPreferredSize(new Dimension(560, 470));
        root.add(formScroll, BorderLayout.CENTER);

        // ---- Footer ----
        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createEmptyBorder(10, 22, 16, 22));

        JLabel errorLabel = Widgets.label("", 12, Theme.RED);
        footer.add(errorLabel, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JCheckBox connectNow = styledCheck(editing ? "保存后重新连接" : "保存后立即连接");
        connectNow.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
        final boolean[] connectAfter = {!editing};
        connectNow.setSelected(!editing);
        buttons.add(connectNow);

        JButton cancel = Widgets.secondaryButton("取消", null);
        JButton save = Widgets.primaryButton(editing ? "保存修改" : "保存连接",
                Icons.of("check", 15, new Color(0x04121f)));
        buttons.add(cancel);
        buttons.add(save);
        footer.add(buttons, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        Result[] result = {null};
        boolean[] busy = {false};

        cancel.addActionListener(e -> dialog.dispose());
        save.addActionListener(e -> {
            if (busy[0]) {
                return;
            }
            errorLabel.setText("");
            String portText = portField.getText() == null ? "" : portField.getText().trim();
            int port = 22;
            if (!portText.isEmpty()) {
                try {
                    port = Integer.parseInt(portText);
                } catch (NumberFormatException ex) {
                    showError(errorLabel, "端口号必须是 1-65535 之间的数字。", portField);
                    return;
                }
                if (port < 1 || port > 65535) {
                    showError(errorLabel, "端口号必须在 1-65535 之间。", portField);
                    return;
                }
            }
            boolean keyAuth = authCombo.getSelectedIndex() == 1;
            AuthType authType = AUTH_TYPES[authCombo.getSelectedIndex()];
            HostKeyPolicy policy = POLICIES[policyCombo.getSelectedIndex()];
            String typedPassword = new String(passwordField.getPassword());
            String typedPassphrase = new String(passphraseField.getPassword());

            String passwordValue;
            if (clearPassword.isVisible() && clearPassword.isSelected() && !keyAuth) {
                passwordValue = "";
            } else if (!typedPassword.isEmpty()) {
                passwordValue = typedPassword;
            } else {
                passwordValue = null; // preserve existing (or unset on create)
            }
            String passphraseValue;
            if (clearPassphrase.isVisible() && clearPassphrase.isSelected()) {
                passphraseValue = "";
            } else if (!typedPassphrase.isEmpty()) {
                passphraseValue = typedPassphrase;
            } else {
                passphraseValue = null;
            }
            String keyPath = keyPathField.getText() == null ? "" : keyPathField.getText().trim();
            String aiRules = aiRulesArea.getText();
            if (aiRules.strip().length() > 4000) {
                showError(errorLabel, "AI 连接级补充规则不能超过 4000 个字符。", aiRulesArea);
                return;
            }
            ConnectionRequest request = new ConnectionRequest(
                    nameField.getText(),
                    hostField.getText(),
                    port,
                    userField.getText(),
                    authType,
                    passwordValue,
                    keyAuth ? keyPath : (editing && existing.privateKeyPath() != null ? keyPath : null),
                    keyAuth ? passphraseValue : null,
                    policy,
                    comboText(groupCombo),
                    descArea.getText(),
                    aiRules
            );
            busy[0] = true;
            save.setEnabled(false);
            connectAfter[0] = connectNow.isSelected();
            SwingWorker<ConnectionDto, Void> worker = new SwingWorker<>() {
                @Override
                protected ConnectionDto doInBackground() {
                    return editing ? context.connections.update(existing.id(), request)
                            : context.connections.create(request);
                }

                @Override
                protected void done() {
                    busy[0] = false;
                    save.setEnabled(true);
                    try {
                        ConnectionDto saved = get();
                        result[0] = new Result(saved, connectAfter[0]);
                        dialog.dispose();
                    } catch (Exception ex) {
                        String message = friendlyError(ex);
                        errorLabel.setText(message);
                        dialog.getContentPane().revalidate();
                    }
                }
            };
            worker.execute();
        });

        dialog.getRootPane().setDefaultButton(save);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setContentPane(root);
        dialog.pack();
        dialog.setMinimumSize(new Dimension(620, 420));

        java.awt.Rectangle screenBounds = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        int targetWidth = Math.max(620, Math.min(760, dialog.getWidth() + 24));
        int targetHeight = Math.min(dialog.getHeight(), screenBounds.height - 24);
        targetHeight = Math.max(420, targetHeight);
        dialog.setSize(targetWidth, targetHeight);
        dialog.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(nameField::requestFocusInWindow);
        dialog.setVisible(true);
        return result[0];
    }

    private static void appendTemplate(JTextArea area, String template) {
        String existing = area.getText().strip();
        if (existing.contains(template)) {
            return;
        }
        area.setText(existing.isEmpty() ? template : existing + "\n" + template);
        area.setCaretPosition(area.getText().length());
        area.requestFocusInWindow();
    }

    private static void addFormRow(JPanel form, GridBagConstraints gc, JComponent row) {
        addFormRow(form, gc, row, 10);
    }

    private static void addFormRow(JPanel form, GridBagConstraints gc, JComponent row, int bottomGap) {
        gc.gridwidth = GridBagConstraints.REMAINDER;
        gc.insets = new Insets(0, 0, bottomGap, 0);
        form.add(row, gc);
        gc.gridy++;
    }

    private static void addFieldPair(JPanel form, GridBagConstraints gc,
                                     String leftLabel, JComponent leftField,
                                     String rightLabel, JComponent rightField,
                                     int rightWidth) {
        int firstRow = gc.gridy;

        JLabel leftTitle = Widgets.boldLabel(leftLabel, 12, Theme.TEXT_SOFT);
        JLabel rightTitle = Widgets.boldLabel(rightLabel, 12, Theme.TEXT_SOFT);
        Dimension titlePref = rightTitle.getPreferredSize();
        rightTitle.setPreferredSize(new Dimension(rightWidth, titlePref.height));

        GridBagConstraints labelGc = (GridBagConstraints) gc.clone();
        labelGc.gridy = firstRow;
        labelGc.gridx = 0;
        labelGc.gridwidth = 1;
        labelGc.weightx = 1;
        labelGc.fill = GridBagConstraints.HORIZONTAL;
        labelGc.insets = new Insets(0, 0, 5, 10);
        form.add(leftTitle, labelGc);

        labelGc.gridx = 1;
        labelGc.weightx = 0;
        labelGc.insets = new Insets(0, 0, 5, 0);
        form.add(rightTitle, labelGc);

        if (leftField instanceof JTextField tf) {
            tf.setFont(Theme.ui(13));
        }
        Dimension rightPref = rightField.getPreferredSize();
        rightField.setMinimumSize(new Dimension(rightWidth, rightPref.height));
        rightField.setPreferredSize(new Dimension(rightWidth, rightPref.height));

        GridBagConstraints fieldGc = (GridBagConstraints) gc.clone();
        fieldGc.gridy = firstRow + 1;
        fieldGc.gridx = 0;
        fieldGc.gridwidth = 1;
        fieldGc.weightx = 1;
        fieldGc.fill = GridBagConstraints.HORIZONTAL;
        fieldGc.insets = new Insets(0, 0, 10, 10);
        form.add(leftField, fieldGc);

        fieldGc.gridx = 1;
        fieldGc.weightx = 0;
        fieldGc.insets = new Insets(0, 0, 10, 0);
        form.add(rightField, fieldGc);

        gc.gridy = firstRow + 2;
    }

    private static JPanel fieldGroup(String label, JComponent field) {
        JPanel group = new JPanel(new BorderLayout(0, 5));
        group.setOpaque(false);
        JLabel l = Widgets.boldLabel(label, 12, Theme.TEXT_SOFT);
        group.add(l, BorderLayout.NORTH);
        if (field instanceof JTextField tf) {
            tf.setFont(Theme.ui(13));
        }
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        group.add(field, BorderLayout.CENTER);
        group.setAlignmentX(Component.LEFT_ALIGNMENT);
        Dimension pref = group.getPreferredSize();
        int fieldH = field.getPreferredSize().height;
        group.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height < 10 ? fieldH + 24 : Math.max(pref.height, fieldH + 24)));
        return group;
    }

    /** Form panel tracks the scroll viewport width and never requests horizontal scrolling. */
    private static final class ScrollableFormPanel extends JPanel implements Scrollable {
        private ScrollableFormPanel(LayoutManager layout) {
            super(layout);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(32, visibleRect.height - 24);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    private static String comboText(JComboBox<String> combo) {
        Object item = combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem();
        return item == null ? "" : item.toString();
    }

    private static JCheckBox styledCheck(String text) {
        JCheckBox box = new JCheckBox(text);
        box.setOpaque(false);
        box.setFocusable(false);
        box.setFont(Theme.ui(11.5f));
        box.setForeground(Theme.TEXT_MUTED);
        box.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        box.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        return box;
    }

    private static void chooseKeyFile(JDialog dialog, JTextField target) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择私钥文件");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        String current = target.getText() == null ? "" : target.getText().trim();
        if (!current.isEmpty()) {
            String expanded = current.startsWith("~")
                    ? System.getProperty("user.home") + current.substring(1) : current;
            File candidate = new File(expanded);
            if (candidate.isFile()) {
                chooser.setSelectedFile(candidate);
            } else if (candidate.getParentFile() != null && candidate.getParentFile().isDirectory()) {
                chooser.setCurrentDirectory(candidate.getParentFile());
            }
        }
        if (chooser.getCurrentDirectory() == null || !chooser.getCurrentDirectory().isDirectory()) {
            Path sshDir = Paths.get(System.getProperty("user.home"), ".ssh");
            if (Files.isDirectory(sshDir)) {
                chooser.setCurrentDirectory(sshDir.toFile());
            }
        }
        if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            target.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private static void showError(JLabel errorLabel, String message, JComponent focus) {
        errorLabel.setText(message);
        if (focus != null) {
            focus.requestFocusInWindow();
        }
    }

    static String friendlyError(Throwable ex) {
        Throwable current = ex;
        while (!(current instanceof ApiException) && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null || message.isBlank()) {
            message = current.getClass().getSimpleName();
        }
        return message;
    }
}

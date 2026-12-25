package com.scterm.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.scterm.ai.AiService;
import com.scterm.ai.ChatTranscript;
import com.scterm.audit.AuditRecord;
import com.scterm.common.ApiException;
import com.scterm.common.FileIo;
import com.scterm.dto.AiDtos.ChatContext;
import com.scterm.dto.AiDtos.ChatRequest;
import com.scterm.dto.AiDtos.ChatResponse;
import com.scterm.dto.AiDtos.ChatTurnDto;
import com.scterm.dto.AiDtos.ToolCallDto;
import com.scterm.dto.ProviderDtos.ProviderDto;
import com.scterm.dto.ProviderDtos.RoutingDto;
import com.scterm.dto.SshDtos.ExecResult;
import com.scterm.ssh.ExecListener;
import com.scterm.security.CommandRiskAnalyzer;
import com.scterm.security.CommandRiskAnalyzer.Assessment;
import com.scterm.security.CommandRiskAnalyzer.Level;
import com.scterm.transfer.RemoteScriptUploadPlan;
import com.scterm.transfer.RemoteScriptUploadResult;
import com.scterm.transfer.RemoteScriptUploads;
import com.scterm.ui.TerminalWorkspace.AiTarget;
import com.scterm.ui.Widgets.CardPanel;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

/**
 * Right-hand AI assistant: chat history, Markdown replies, command approval
 * cards (nothing runs without explicit approval) and the chat input.
 */
public class AiChatPanel extends JPanel {

    private final AppContext context;
    private final TerminalWorkspace workspace;
    private final ToastStack toasts;
    private final Runnable onOpenSettings;
    private final int maxToolRounds;
    private ScriptUploadHandler scriptUploadHandler;
    private ScriptDirectoryBrowser scriptDirectoryBrowser;

    /** 由主窗口装配：把上传计划交给持有 SFTP 通道的文件面板执行。 */
    public interface ScriptUploadHandler {
        void upload(AiTarget target, RemoteScriptUploadPlan plan, String content,
                    Consumer<RemoteScriptUploadResult> onSuccess, Consumer<Exception> onError);
    }

    /** 由主窗口装配：浏览目标连接上的远程目录。 */
    public interface ScriptDirectoryBrowser {
        String browse(AiTarget target, String initialPath);
    }

    private final ScrollableColumn messages = new ScrollableColumn();
    private final JScrollPane scroll;
    private final JLabel modelChip;
    private final CardPanel configBanner;
    private final JTextArea input = new JTextArea(2, 10);
    private final JButton sendButton;
    private final JLabel hintLabel;
    private final JButton targetButton;
    private final JPopupMenu targetMenu = new JPopupMenu();
    private MentionPopupWindow mentionPopup;
    private final DefaultListModel<AiTarget> mentionModel = new DefaultListModel<>();
    private final JList<AiTarget> mentionList = new JList<>(mentionModel);
    private final JScrollPane mentionScroll;
    private final JComponent emptyPanel;

    private final List<ChatTurnDto> history = new ArrayList<>();
    private final List<String> systemNotices = new ArrayList<>();
    private final List<PendingTool> batch = new ArrayList<>();

    /** Non-null after an explicit @/menu choice; null means follow the active terminal tab. */
    private String pinnedTargetKey;
    private final Map<String, AiTarget> knownTargets = new HashMap<>();
    private int mentionStart = -1;
    private boolean updatingMention;

    private long generation;
    private boolean requestInFlight;
    private boolean awaitingApproval;
    private boolean executingTool;
    private volatile SwingWorker<ChatResponse, Void> aiWorker;
    private boolean thinkingShown;
    private JComponent thinkingRow;
    private Timer thinkingTimer;

    public AiChatPanel(AppContext context, TerminalWorkspace workspace, ToastStack toasts, Runnable onOpenSettings) {
        super(new BorderLayout());
        this.context = context;
        this.workspace = workspace;
        this.toasts = toasts;
        this.onOpenSettings = onOpenSettings == null ? () -> {
        } : onOpenSettings;
        this.maxToolRounds = context.properties.getAiMaxToolRounds();

        setBackground(Theme.BG_PANEL);
        setOpaque(true);
        setPreferredSize(new Dimension(388, 600));
        setMinimumSize(new Dimension(320, 200));
        setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, Theme.BORDER));

        // ---- Header ----
        JPanel header = Widgets.transparent(new BorderLayout());
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER),
                BorderFactory.createEmptyBorder(11, 14, 11, 10)));

        JPanel titleBox = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 9, 0));
        JComponent tile = Widgets.iconTile(Icons.of("sparkles", 16, Theme.INDIGO),
                Theme.alpha(Theme.INDIGO, 30), 30);
        titleBox.add(tile);
        JPanel titleTexts = Widgets.transparent(new BorderLayout(0, 1));
        titleTexts.add(Widgets.boldLabel("AI 助手", 14, Theme.TEXT), BorderLayout.NORTH);
        modelChip = Widgets.label("未配置模型", 11, Theme.TEXT_MUTED);
        titleTexts.add(modelChip, BorderLayout.SOUTH);
        titleBox.add(titleTexts);
        header.add(titleBox, BorderLayout.WEST);

        JPanel headerActions = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 2, 2));
        JButton newChat = Widgets.iconButton(Icons.of("plus", 16, Theme.TEXT_MUTED), "新对话");
        newChat.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0d1526; hoverBackground: #16243d; pressedBackground: #101b30; margin: 0, 0, 0, 0;");
        newChat.addActionListener(e -> newChat());
        JButton uploadLocalScript = Widgets.iconButton(Icons.of("upload", 16, Theme.TEXT_MUTED), "选择本地脚本并上传到当前目标");
        uploadLocalScript.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0d1526; hoverBackground: #16243d; pressedBackground: #101b30; margin: 0, 0, 0, 0;");
        uploadLocalScript.addActionListener(e -> chooseLocalScriptForUpload());
        JButton exportChat = Widgets.iconButton(Icons.of("download", 16, Theme.TEXT_MUTED), "复制或导出整个对话");
        exportChat.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0d1526; hoverBackground: #16243d; pressedBackground: #101b30; margin: 0, 0, 0, 0;");
        JPopupMenu exportMenu = new JPopupMenu();
        JMenuItem copyConversation = new JMenuItem("复制整个对话（Markdown）");
        copyConversation.addActionListener(e -> copyConversation());
        exportMenu.add(copyConversation);
        JMenuItem exportConversation = new JMenuItem("导出为 Markdown 文件…");
        exportConversation.addActionListener(e -> exportConversation());
        exportMenu.add(exportConversation);
        exportChat.addActionListener(e -> exportMenu.show(exportChat, 0, exportChat.getHeight() + 3));
        JButton settings = Widgets.iconButton(Icons.of("settings", 16, Theme.TEXT_MUTED), "模型与路由设置");
        settings.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0d1526; hoverBackground: #16243d; pressedBackground: #101b30; margin: 0, 0, 0, 0;");
        settings.addActionListener(e -> this.onOpenSettings.run());
        headerActions.add(newChat);
        headerActions.add(uploadLocalScript);
        headerActions.add(exportChat);
        headerActions.add(settings);
        header.add(headerActions, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        // ---- Messages ----
        messages.setBorder(BorderFactory.createEmptyBorder(12, 12, 4, 10));
        scroll = Widgets.scroll(messages);
        emptyPanel = buildEmptyPanel();
        messages.add(emptyPanel);

        // ---- Chat input ----
        JPanel inputArea = Widgets.transparent(new BorderLayout());
        inputArea.setBorder(BorderFactory.createEmptyBorder(8, 12, 6, 12));
        CardPanel inputCard = Widgets.card(Theme.BG_INPUT, Theme.BORDER_STRONG, 12);
        inputCard.setLayout(new BorderLayout(0, 4));
        inputCard.setBorder(BorderFactory.createEmptyBorder(8, 10, 6, 8));

        input.setFont(Theme.ui(13));
        input.setForeground(Theme.TEXT);
        input.setCaretColor(Theme.TEXT);
        input.setOpaque(false);
        input.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        input.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "向 AI 提问，例如：@WS-AI 检查磁盘…");
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                // The caret can still be at its old position during the document event.
                SwingUtilities.invokeLater(AiChatPanel.this::updateMentionPopup);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                SwingUtilities.invokeLater(AiChatPanel.this::updateMentionPopup);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                SwingUtilities.invokeLater(AiChatPanel.this::updateMentionPopup);
            }
        });
        input.addCaretListener(e -> {
            if (!updatingMention) {
                SwingUtilities.invokeLater(AiChatPanel.this::updateMentionPopup);
            }
        });
        installSendBinding(input, this::handleComposerPrimaryAction);
        installMentionBindings(input, this::isMentionPopupVisible, this::handleMentionKey);
        inputCard.add(input, BorderLayout.CENTER);

        JPanel inputBottom = Widgets.transparent(new BorderLayout());
        hintLabel = Widgets.label("Enter 发送 · Shift+Enter 换行", 11, Theme.TEXT_FAINT);
        inputBottom.add(hintLabel, BorderLayout.WEST);
        sendButton = new JButton(Icons.of("send", 13, new Color(0x04121f)));
        sendButton.setToolTipText("发送 (Enter)");
        sendButton.setFocusable(false);
        sendButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        sendButton.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #22d3ee; hoverBackground: #67e8f9; pressedBackground: #0ea5b7;"
                + " disabledBackground: #15263a; margin: 0, 0, 0, 0;");
        Dimension sendSize = new Dimension(30, 28);
        sendButton.setPreferredSize(sendSize);
        sendButton.setMinimumSize(sendSize);
        sendButton.addActionListener(e -> handleComposerPrimaryAction());
        JPanel sendWrap = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        sendWrap.add(sendButton);
        inputBottom.add(sendWrap, BorderLayout.EAST);
        inputCard.add(inputBottom, BorderLayout.SOUTH);

        JPanel targetRow = Widgets.transparent(new BorderLayout(6, 0));
        targetRow.setBorder(BorderFactory.createEmptyBorder(0, 2, 6, 2));
        targetButton = Widgets.linkButton("", Theme.ACCENT);
        targetButton.setToolTipText("选择本条 AI 会话的目标连接；也可以在输入框中使用 @连接名");
        targetButton.addActionListener(e -> showTargetMenu());
        targetRow.add(targetButton, BorderLayout.WEST);
        JLabel targetHint = Widgets.label("可用 @连接名 指定", 10.5f, Theme.TEXT_FAINT);
        targetRow.add(targetHint, BorderLayout.EAST);
        inputArea.add(targetRow, BorderLayout.NORTH);
        inputArea.add(inputCard, BorderLayout.CENTER);
        JLabel footer = Widgets.label("AI 提出的命令必须经你批准后才会在远程服务器执行", 10.5f, Theme.TEXT_FAINT);
        footer.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel footerWrap = Widgets.transparent(new BorderLayout());
        footerWrap.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
        footerWrap.add(footer, BorderLayout.CENTER);
        inputArea.add(footerWrap, BorderLayout.SOUTH);

        // ---- Config banner ----
        JPanel bannerWrap = Widgets.transparent(new BorderLayout());
        bannerWrap.setBorder(BorderFactory.createEmptyBorder(8, 12, 0, 12));
        configBanner = Widgets.card(new Color(0x1d1a0e), new Color(0x4a3a1a), 10);
        configBanner.setLayout(new BorderLayout(8, 0));
        configBanner.setBorder(BorderFactory.createEmptyBorder(7, 10, 7, 8));
        JLabel bannerIcon = new JLabel(Icons.of("alert", 14, Theme.AMBER));
        configBanner.add(bannerIcon, BorderLayout.WEST);
        JLabel bannerText = Widgets.label("尚未配置对话模型", 12, new Color(0xf5d48a));
        configBanner.add(bannerText, BorderLayout.CENTER);
        JButton goConfig = Widgets.linkButton("去配置", Theme.ACCENT);
        goConfig.addActionListener(e -> this.onOpenSettings.run());
        configBanner.add(goConfig, BorderLayout.EAST);
        configBanner.setVisible(false);
        bannerWrap.add(configBanner, BorderLayout.CENTER);

        JPanel center = Widgets.transparent(new BorderLayout());
        center.add(bannerWrap, BorderLayout.NORTH);
        center.add(scroll, BorderLayout.CENTER);
        add(center, BorderLayout.CENTER);
        add(inputArea, BorderLayout.SOUTH);

        mentionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        mentionList.setFocusable(false);
        mentionList.setFont(Theme.ui(12.5f));
        mentionList.setFixedCellHeight(34);
        mentionList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focused) {
                super.getListCellRendererComponent(list, value, index, selected, focused);
                if (value instanceof AiTarget target) {
                    setText(target.label() + "  ·  " + target.description()
                            + (target.savedOnly() ? "  ·  未打开" : ""));
                }
                return this;
            }
        });
        mentionList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                int index = mentionList.locationToIndex(e.getPoint());
                if (index >= 0) {
                    chooseMention(mentionModel.get(index));
                }
            }
        });
        mentionScroll = Widgets.scroll(mentionList);
        mentionScroll.setPreferredSize(new Dimension(330, Math.min(190, 36 * Math.max(1, mentionModel.size()) + 8)));

        refreshModel();
        updateInputState();
    }

    // ---- Public API ------------------------------------------------------------------------

    public void setScriptUploadHandler(ScriptUploadHandler scriptUploadHandler) {
        this.scriptUploadHandler = scriptUploadHandler;
    }

    public void setScriptDirectoryBrowser(ScriptDirectoryBrowser scriptDirectoryBrowser) {
        this.scriptDirectoryBrowser = scriptDirectoryBrowser;
    }

    /** Re-reads routing configuration and updates the model chip / banner. */
    public void refreshModel() {
        boolean configured = false;
        try {
            RoutingDto routing = context.providers.getRouting();
            String pid = routing.chat() == null || routing.chat().providerId() == null ? "" : routing.chat().providerId();
            String model = routing.chat() == null || routing.chat().model() == null ? "" : routing.chat().model();
            if (!pid.isBlank() && !model.isBlank()) {
                configured = true;
                String providerName = context.providers.list().stream()
                        .filter(p -> p.id().equals(pid))
                        .map(ProviderDto::name)
                        .findFirst().orElse("供应商");
                String full = providerName + " · " + model;
                modelChip.setText(Widgets.ellipsis(full, Theme.ui(11), 225));
                modelChip.setToolTipText("当前对话模型：" + full);
                modelChip.setForeground(Theme.TEXT_MUTED);
            }
        } catch (RuntimeException ex) {
            configured = false;
        }
        if (!configured) {
            modelChip.setText("未配置模型");
            modelChip.setToolTipText("点击右上角设置按钮配置模型供应商与路由");
            modelChip.setForeground(Theme.AMBER);
        }
        configBanner.setVisible(!configured);
        revalidate();
        repaint();
    }

    /** Starts a fresh conversation, discarding in-flight responses from the old one. */
    public void newChat() {
        generation++;
        SwingWorker<ChatResponse, Void> activeAiWorker = aiWorker;
        if (activeAiWorker != null && !activeAiWorker.isDone()) {
            activeAiWorker.cancel(true);
            aiWorker = null;
        }
        for (PendingTool pending : batch) {
            if (!pending.done && !pending.running) {
                pending.done = true;
                recordAudit(pending, pending.approval, "CANCELLED", null, false,
                        null, 0, false, "用户开始新对话，审批已取消，命令未执行。");
            }
        }
        requestInFlight = false;
        awaitingApproval = false;
        executingTool = false;
        batch.clear();
        history.clear();
        systemNotices.clear();
        knownTargets.clear();
        pinnedTargetKey = null;
        hideMentionPopup();
        hideThinking();
        messages.removeAll();
        messages.add(emptyPanel);
        messages.revalidate();
        messages.repaint();
        input.setText("");
        updateInputState();
        scrollToBottom();
    }

    public void focusInput() {
        SwingUtilities.invokeLater(input::requestFocusInWindow);
    }

    public void dispose() {
        if (thinkingTimer != null) {
            thinkingTimer.stop();
        }
    }

    // ---- Empty state -----------------------------------------------------------------------

    private JComponent buildEmptyPanel() {
        JPanel panel = Widgets.transparent(null);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(36, 6, 8, 6));
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JComponent tile = Widgets.iconTile(Icons.of("sparkles", 24, Theme.INDIGO),
                Theme.alpha(Theme.INDIGO, 26), 48);
        tile.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(tile);
        panel.add(Box.createVerticalStrut(14));

        JLabel title = Widgets.centered(Widgets.boldLabel("今天想做点什么？", 16, Theme.TEXT));
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(title);
        panel.add(Box.createVerticalStrut(7));

        JLabel desc = new JLabel("<html><div style='text-align:center; width: 250px;'>"
                + "AI 会结合当前终端的最近输出给出建议。涉及执行的命令必须由你批准后才会运行。</div></html>");
        desc.setFont(Theme.ui(12.5f));
        desc.setForeground(Theme.TEXT_MUTED);
        desc.setHorizontalAlignment(SwingConstants.CENTER);
        desc.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(desc);
        panel.add(Box.createVerticalStrut(20));

        addSuggestion(panel, "查看磁盘使用情况和占用最大的目录");
        addSuggestion(panel, "检查系统负载、内存和资源占用最高的进程");
        addSuggestion(panel, "查看最近登录记录和失败的登录尝试");

        panel.add(Box.createVerticalStrut(14));
        JButton configure = Widgets.secondaryButton("配置 AI 模型", Icons.of("settings", 14, Theme.TEXT_SOFT));
        configure.setAlignmentX(Component.CENTER_ALIGNMENT);
        configure.addActionListener(e -> onOpenSettings.run());
        panel.add(configure);
        Dimension pref = panel.getPreferredSize();
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height));
        return panel;
    }

    private void addSuggestion(JPanel parent, String text) {
        CardPanel chip = Widgets.card(new Color(0x101c32), new Color(0x20314d), 11);
        chip.setLayout(new BorderLayout(8, 0));
        chip.setBorder(BorderFactory.createEmptyBorder(9, 10, 9, 10));
        chip.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        chip.add(new JLabel(Icons.of("arrow-right", 13, Theme.ACCENT)), BorderLayout.WEST);
        JLabel label = Widgets.label(text, 12.5f, Theme.TEXT_SOFT);
        chip.add(label, BorderLayout.CENTER);
        chip.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseEntered(java.awt.event.MouseEvent e) {
                chip.setColors(new Color(0x14233d), Theme.BORDER_STRONG);
            }

            @Override
            public void mouseExited(java.awt.event.MouseEvent e) {
                chip.setColors(new Color(0x101c32), new Color(0x20314d));
            }

            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getButton() == java.awt.event.MouseEvent.BUTTON1) {
                    if (isLocked()) {
                        return;
                    }
                    input.setText(text);
                    submitInput();
                }
            }
        });
        JComponent row = fullWidth(chip, 0, 8);
        row.setAlignmentX(Component.CENTER_ALIGNMENT);
        parent.add(row);
    }

    // ---- Connection targeting --------------------------------------------------------------

    private AiTarget currentTarget() {
        if (pinnedTargetKey == null) {
            AiTarget active = workspace.activeAiTarget();
            rememberTarget(active);
            return active;
        }
        AiTarget target = resolvePinnedTarget(pinnedTargetKey);
        rememberTarget(target);
        return target;
    }

    private AiTarget resolvePinnedTarget(String key) {
        if (key == null) {
            return null;
        }
        if (key.startsWith("s:")) {
            String sessionId = key.substring(2);
            AiTarget live = workspace.aiTarget(sessionId);
            return live != null ? live : knownTargets.get(key);
        }
        if (key.startsWith("c:")) {
            String connectionId = key.substring(2);
            for (AiTarget target : workspace.availableAiTargets()) {
                if (connectionId.equals(target.connectionId())) {
                    return target;
                }
            }
            AiTarget saved = workspace.savedAiTarget(connectionId);
            return saved != null ? saved : knownTargets.get(key);
        }
        return workspace.aiTarget(key);
    }

    private void rememberTarget(AiTarget target) {
        if (target == null) {
            return;
        }
        if (target.sessionId() != null) {
            knownTargets.put("s:" + target.sessionId(), target);
        }
        if (target.connectionId() != null) {
            knownTargets.put("c:" + target.connectionId(), target);
        }
    }

    private void showTargetMenu() {
        hideMentionPopup();
        targetMenu.removeAll();
        AiTarget active = workspace.activeAiTarget();
        JMenuItem follow = new JMenuItem("跟随当前终端" + (active == null ? "（无已连接会话）" : "：" + active.label()));
        follow.setEnabled(active != null);
        follow.addActionListener(e -> {
            pinnedTargetKey = null;
            updateInputState();
        });
        targetMenu.add(follow);
        targetMenu.addSeparator();
        List<AiTarget> targets = workspace.aiTargetCandidates();
        if (targets.isEmpty()) {
            JMenuItem empty = new JMenuItem("暂无已保存的服务器连接");
            empty.setEnabled(false);
            targetMenu.add(empty);
        }
        for (AiTarget target : targets) {
            String state = target.savedOnly() ? "（未打开，发送时连接）" : "";
            JMenuItem item = new JMenuItem(target.label() + "  ·  " + target.description() + state);
            item.addActionListener(e -> {
                pinnedTargetKey = target.key();
                rememberTarget(target);
                updateInputState();
            });
            targetMenu.add(item);
        }
        targetMenu.show(targetButton, 0, targetButton.getHeight() + 3);
    }

    private void updateTargetButton(AiTarget target) {
        if (pinnedTargetKey != null) {
            if (target != null) {
                String suffix = target.savedOnly() ? " · 未打开（发送时连接）" : " · 更改";
                targetButton.setText("目标：" + target.fullLabel() + suffix);
                targetButton.setToolTipText(target.savedOnly()
                        ? "已选择保存连接；只有发送消息或批准命令时才会建立 SSH 会话。"
                        : "已固定到该连接；点击可切换目标或恢复跟随当前终端。");
            } else {
                targetButton.setText("目标：原连接已断开或已删除（点击切换）");
                targetButton.setToolTipText("该目标会话已断开或连接已删除，请选择其他连接后再试。");
            }
            targetButton.setForeground(target == null ? Theme.AMBER : Theme.ACCENT_BRIGHT);
        } else if (target != null) {
            targetButton.setText("目标：" + target.label() + " · " + target.description());
            targetButton.setToolTipText("当前跟随活动终端；点击可固定目标，或在输入框使用 @连接名。");
            targetButton.setForeground(Theme.ACCENT);
        } else {
            targetButton.setText("目标：未选择连接");
            targetButton.setToolTipText("请先连接服务器；连接后可用 @连接名 指定目标。");
            targetButton.setForeground(Theme.TEXT_FAINT);
        }
    }

    private void ensureMentionPopup() {
        if (mentionPopup != null) {
            return;
        }
        JPanel container = Widgets.card(Theme.BG_PANEL, Theme.BORDER_STRONG, 10);
        container.setLayout(new BorderLayout());
        container.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        container.add(mentionScroll, BorderLayout.CENTER);
        mentionPopup = new MentionPopupWindow(input, container, this::hideMentionPopup);
    }

    private boolean isMentionPopupVisible() {
        return mentionPopup != null && mentionPopup.isVisible();
    }

    private void updateMentionPopup() {
        if (updatingMention) {
            return;
        }
        String text = input.getText();
        int caret = input.getCaretPosition();
        if (caret <= 0 || caret > text.length()) {
            hideMentionPopup();
            return;
        }
        int at = text.lastIndexOf('@', caret - 1);
        if (at < 0 || (at > 0 && !AiTargetMention.isBoundary(text.charAt(at - 1)))
                || AiTargetMention.isEscaped(text, at)) {
            hideMentionPopup();
            return;
        }
        for (int i = at + 1; i < caret; i++) {
            if (text.charAt(i) == '\n' || text.charAt(i) == '\r') {
                hideMentionPopup();
                return;
            }
        }
        String rawQuery = text.substring(at + 1, caret);
        List<AiTarget> available = workspace.aiTargetCandidates();
        String query = rawQuery.trim().toLowerCase(java.util.Locale.ROOT);
        if (!rawQuery.isEmpty() && AiTargetMention.resolveQuietly(text.substring(at, caret), available) != null) {
            hideMentionPopup();
            return;
        }
        String[] words = query.split("\\s+");
        List<AiTarget> matches = available.stream()
                .filter(t -> {
                    if (query.isBlank()) {
                        return true;
                    }
                    String haystack = (t.name() + " " + t.description() + " "
                            + (t.group() == null ? "" : t.group()) + " "
                            + (t.connectionId() == null ? "" : t.connectionId()))
                            .toLowerCase(java.util.Locale.ROOT);
                    for (String word : words) {
                        if (!word.isBlank() && !haystack.contains(word)) {
                            return false;
                        }
                    }
                    return true;
                })
                .toList();
        if (matches.isEmpty()) {
            hideMentionPopup();
            return;
        }
        mentionStart = at;
        mentionModel.clear();
        for (AiTarget target : matches) {
            mentionModel.addElement(target);
        }
        mentionList.setSelectedIndex(0);
        mentionList.ensureIndexIsVisible(0);
        mentionScroll.setPreferredSize(new Dimension(350, Math.min(190, 36 * matches.size() + 10)));
        boolean wasVisible = isMentionPopupVisible();
        if (!wasVisible) {
            input.setFocusTraversalKeys(java.awt.KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,
                    java.util.Collections.emptySet());
            hintLabel.setText("↑↓ 选择 · Enter/Tab 确认 · Esc 取消");
        }
        ensureMentionPopup();
        mentionPopup.showBelowAnchor();
    }

    private boolean handleMentionKey(int keyCode, int modifiersEx) {
        if (keyCode == KeyEvent.VK_ENTER && isShiftEnter(modifiersEx)) {
            return false;
        }
        if (mentionModel.isEmpty()) {
            return false;
        }
        int selected = mentionList.getSelectedIndex();
        switch (keyCode) {
            case KeyEvent.VK_DOWN -> {
                mentionList.setSelectedIndex(Math.min(mentionModel.size() - 1, selected + 1));
                mentionList.ensureIndexIsVisible(mentionList.getSelectedIndex());
                return true;
            }
            case KeyEvent.VK_UP -> {
                mentionList.setSelectedIndex(Math.max(0, selected - 1));
                mentionList.ensureIndexIsVisible(mentionList.getSelectedIndex());
                return true;
            }
            case KeyEvent.VK_ENTER, KeyEvent.VK_TAB -> {
                int index = mentionList.getSelectedIndex();
                if (index >= 0) {
                    chooseMention(mentionModel.get(index));
                }
                return true;
            }
            case KeyEvent.VK_ESCAPE -> {
                hideMentionPopup();
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private void chooseMention(AiTarget target) {
        if (target == null || mentionStart < 0) {
            return;
        }
        int caret = input.getCaretPosition();
        String text = input.getText();
        int end = Math.max(mentionStart, Math.min(caret, text.length()));
        String replacement = AiTargetMention.format(target, workspace.aiTargetCandidates()) + " ";
        updatingMention = true;
        try {
            input.replaceRange(replacement, mentionStart, end);
            input.setCaretPosition(mentionStart + replacement.length());
        } finally {
            updatingMention = false;
        }
        pinnedTargetKey = target.key();
        rememberTarget(target);
        hideMentionPopup();
        updateInputState();
        input.requestFocusInWindow();
    }

    private void hideMentionPopup() {
        mentionStart = -1;
        if (isMentionPopupVisible()) {
            mentionPopup.setVisible(false);
            input.setFocusTraversalKeys(java.awt.KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
            if (hintLabel != null) {
                hintLabel.setText("Enter 发送 · Shift+Enter 换行");
            }
        }
    }

    /** Parses explicit @连接名 mentions anywhere in the message. */
    private AiTarget resolveSubmittedTarget(String text) {
        return AiTargetMention.resolve(text, workspace.aiTargetCandidates(), currentTarget());
    }

    // ---- Sending & AI calls ----------------------------------------------------------------

    static boolean composerCanCancel(boolean requestInFlight, boolean awaitingApproval, boolean executingTool) {
        return requestInFlight || (awaitingApproval && !executingTool);
    }

    static String composerStatusHint(boolean targetDisconnected, boolean targetSavedOnly, boolean hasSession,
                                     boolean requestInFlight, boolean awaitingApproval, boolean executingTool) {
        if (targetDisconnected) {
            return "原目标已断开，请点击上方目标按钮切换";
        }
        if (targetSavedOnly) {
            return "目标尚未打开；发送消息或批准命令时才会连接";
        }
        if (!hasSession) {
            return "连接服务器后即可与 AI 助手对话";
        }
        if (executingTool) {
            return "正在执行命令；远程执行结束前不能从输入框取消";
        }
        if (awaitingApproval) {
            return "请批准、拒绝，或点击右侧 × 取消等待";
        }
        if (requestInFlight) {
            return "AI 正在思考；点击右侧 × 可取消等待";
        }
        return "Enter 发送 · Shift+Enter 换行";
    }

    private boolean canCancelComposer() {
        return composerCanCancel(requestInFlight, awaitingApproval, executingTool);
    }

    private void handleComposerPrimaryAction() {
        if (canCancelComposer()) {
            cancelCurrentWait();
        } else {
            submitInput();
        }
    }

    private void cancelCurrentWait() {
        if (requestInFlight) {
            SwingWorker<ChatResponse, Void> worker = aiWorker;
            if (worker != null && !worker.isDone()) {
                worker.cancel(true);
            }
            return;
        }
        if (awaitingApproval && !executingTool) {
            List<PendingTool> pending = new ArrayList<>();
            for (PendingTool tool : batch) {
                if (!tool.done && !tool.running) {
                    pending.add(tool);
                }
            }
            for (PendingTool tool : pending) {
                cancelPending(tool, false);
            }
            finishCancelledBatch();
        }
    }

    private void finishCancelledBatch() {
        List<PendingTool> finished = new ArrayList<>(batch);
        for (PendingTool pending : finished) {
            if (pending.done) {
                history.add(ChatTurnDto.tool(pending.call.id(), pending.call.name(),
                        pending.resultContent, pending.resultError,
                        pending.targetName, pending.sessionId, pending.connectionId));
            }
        }
        batch.clear();
        awaitingApproval = false;
        updateInputState();
    }

    private boolean isLocked() {
        return requestInFlight || awaitingApproval || executingTool;
    }

    private void updateInputState() {
        AiTarget target = currentTarget();
        boolean targetSavedOnly = target != null && target.savedOnly();
        boolean canComposeTarget = target != null;
        boolean targetDisconnected = pinnedTargetKey != null && target == null;
        boolean locked = isLocked();
        updateTargetButton(target);
        input.setEnabled(canComposeTarget);
        input.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, canComposeTarget
                ? (targetSavedOnly ? "发送后将按需连接 " + target.label() + "；也可先编辑消息…"
                : "向 AI 提问，例如：检查磁盘使用情况…")
                : (targetDisconnected ? "原目标连接已断开，请在上方切换连接"
                : "请先连接一台服务器，或在 @ 列表选择已保存连接"));
        boolean canCancelComposer = canCancelComposer();
        sendButton.setEnabled(canCancelComposer || (canComposeTarget && !locked));
        if (canCancelComposer) {
            sendButton.setIcon(Icons.of("x", 13, Color.WHITE));
            sendButton.setToolTipText(requestInFlight ? "取消等待 AI 响应（不会执行命令）" : "取消全部等待批准的命令");
            sendButton.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                    + " background: #dc2626; hoverBackground: #ef4444; pressedBackground: #b91c1c;"
                    + " disabledBackground: #15263a; margin: 0, 0, 0, 0;");
        } else {
            sendButton.setIcon(Icons.of("send", 13, new Color(0x04121f)));
            sendButton.setToolTipText(executingTool ? "命令正在远程执行，暂不能从输入框取消" : "发送 (Enter)");
            sendButton.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                    + " background: #22d3ee; hoverBackground: #67e8f9; pressedBackground: #0ea5b7;"
                    + " disabledBackground: #15263a; margin: 0, 0, 0, 0;");
        }
        String hint = composerStatusHint(targetDisconnected, targetSavedOnly, canComposeTarget,
                requestInFlight, awaitingApproval, executingTool);
        hintLabel.setText(hint);
        if (targetDisconnected || targetSavedOnly) {
            hintLabel.setForeground(Theme.AMBER);
        } else if (awaitingApproval || executingTool) {
            hintLabel.setForeground(Theme.AMBER);
        } else if (requestInFlight) {
            hintLabel.setForeground(Theme.ACCENT);
        } else {
            hintLabel.setForeground(Theme.TEXT_FAINT);
        }
    }

    /** Called when the active terminal tab or its connection state changes. */
    public void refreshSessionState() {
        updateInputState();
    }

    private void submitInput() {
        if (isLocked()) {
            return;
        }
        String text = input.getText();
        if (text == null || text.isBlank()) {
            return;
        }
        String trimmed = text.trim();
        final AiTarget target;
        try {
            target = resolveSubmittedTarget(trimmed);
        } catch (IllegalArgumentException ex) {
            toasts.error(ex.getMessage());
            return;
        }
        if (target == null) {
            toasts.error("请先连接服务器，或使用 @ 选择已保存连接。");
            return;
        }
        boolean explicitMention = AiTargetMention.containsExplicit(trimmed,
                workspace.aiTargetCandidates());
        if (explicitMention || pinnedTargetKey != null || target.savedOnly()) {
            pinnedTargetKey = target.key();
            rememberTarget(target);
        }
        input.setText("");
        hideMentionPopup();
        hideEmptyPanel();
        addUserMessage(trimmed, target);
        history.add(ChatTurnDto.user(trimmed, target.fullLabel(),
                target.sessionId(), target.connectionId()));
        beginAiRequest(target, generation);
    }

    private void openScriptUpload(AiTarget target, String code, String language) {
        prepareScriptUpload(target, code, RemoteScriptUploads.defaultFileName(language), language);
    }

    private void chooseLocalScriptForUpload() {
        AiTarget selected = currentTarget();
        if (selected == null) {
            addSystemNotice("未选择目标连接；请先连接服务器，或使用 @ 选择目标后再上传本地脚本。", null);
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择要上传到 " + selected.label() + " 的本地脚本");
        chooser.setMultiSelectionEnabled(false);
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        if (file == null || !file.isFile()) {
            return;
        }
        if (file.length() > 2L * 1024 * 1024) {
            addSystemNotice("脚本文件超过 2 MB；为避免把大型文件读入 AI 上传预览，本次未上传。请使用文件面板上传。", null);
            return;
        }
        try {
            String code = FileIo.readString(file.toPath(), StandardCharsets.UTF_8);
            prepareScriptUpload(selected, code, file.getName(), file.getName());
        } catch (Exception ex) {
            addSystemNotice("读取本地脚本失败：" + friendlyError(ex), null);
        }
    }

    private void prepareScriptUpload(AiTarget target, String code, String initialFileName, String language) {
        if (target == null || scriptUploadHandler == null) {
            addSystemNotice("当前窗口尚未装配脚本上传能力；代码未上传。", null);
            return;
        }
        if (target.sessionId() != null && workspace.hasSession(target.sessionId())) {
            showScriptUploadDialog(target, target.sessionId(), code, initialFileName, language);
            return;
        }
        if (target.connectionId() == null) {
            addSystemNotice("目标 SSH 会话已断开，且缺少保存的连接信息；代码未上传。", null);
            return;
        }
        AiTarget saved = workspace.savedAiTarget(target.connectionId());
        if (saved == null) {
            addSystemNotice("保存的目标连接已被删除；代码未上传，也不会改发到其他连接。", null);
            return;
        }
        addSystemNotice("正在连接 " + saved.fullLabel() + "，连接成功后再确认上传目录。", null);
        workspace.openConnection(context.connections.get(saved.connectionId()), false,
                (sessionId, error) -> SwingUtilities.invokeLater(() -> {
                    if (error != null || sessionId == null || !workspace.hasSession(sessionId)) {
                        addSystemNotice("无法按需连接到 " + saved.fullLabel() + "："
                                + friendlyError(error == null ? new IllegalStateException("连接未建立") : error)
                                + "。代码未上传，也没有改发到其他连接。", null);
                        return;
                    }
                    AiTarget connected = workspace.aiTarget(sessionId);
                    showScriptUploadDialog(connected == null ? target : connected, sessionId,
                            code, initialFileName, language);
                }));
    }

    private void showScriptUploadDialog(AiTarget target, String sessionId, String code,
                                        String initialFileName, String language) {
        String initialDir = workspace.workingDirectoryForSession(sessionId);
        String suggestedName = initialFileName == null || initialFileName.isBlank()
                ? RemoteScriptUploads.defaultFileName(language) : initialFileName;
        ScriptUploadDialog.DirectoryBrowser browser = scriptDirectoryBrowser == null ? null
                : initialPath -> scriptDirectoryBrowser.browse(target, initialPath);
        ScriptUploadDialog.Result dialogResult = ScriptUploadDialog.show(this, target.fullLabel(),
                initialDir, suggestedName, language, code, browser);
        if (dialogResult == null) {
            return;
        }
        RemoteScriptUploadPlan dialogPlan = dialogResult.plan();
        RemoteScriptUploadPlan plan = new RemoteScriptUploadPlan(
                target.connectionId(), target.label(), sessionId,
                dialogPlan.remoteDirectory(), dialogPlan.fileName(), dialogPlan.remotePath(),
                dialogPlan.sizeBytes(), dialogPlan.sha256(), dialogPlan.conflictPolicy(),
                dialogPlan.addExecutePermission(), dialogPlan.chmodCommand());
        AiTarget effectiveTarget = new AiTarget(sessionId, target.connectionId(), target.name(),
                target.description(), target.group(), false);
        String correlationId = "upload_" + UUID.randomUUID().toString().replace("-", "");
        scriptUploadHandler.upload(effectiveTarget, plan, code,
                result -> SwingUtilities.invokeLater(() -> {
                    recordUploadAudit(correlationId, plan, result, "SUCCESS", null);
                    if (dialogResult.runAfterUpload()) {
                        prepareUploadedScriptExecution(correlationId, effectiveTarget, plan, result);
                    } else {
                        toasts.success("脚本已上传：" + result.remotePath());
                        addSystemNotice("脚本已上传到 " + result.remotePath()
                                + "。上传动作不会自动执行；你可以在终端检查后手动运行，或在 AI 中另行请求批准执行。", null);
                    }
                }),
                error -> SwingUtilities.invokeLater(() -> {
                    recordUploadAudit(correlationId, plan, null, "FAILED", friendlyError(error));
                    toasts.error("脚本上传失败：" + friendlyError(error));
                }));
    }

    private void prepareUploadedScriptExecution(String correlationId, AiTarget target,
                                                RemoteScriptUploadPlan plan,
                                                RemoteScriptUploadResult result) {
        String command = plan.addExecutePermission()
                ? plan.chmodCommand() + " && " + RemoteScriptUploads.shellQuote(result.remotePath())
                : RemoteScriptUploads.shellQuote(result.remotePath());
        boolean confirmed = ConfirmDialog.show(this, "确认执行刚上传的脚本",
                "文件已上传到：\n" + result.remotePath()
                        + "\n\n即将在目标连接执行以下命令：\n" + command
                        + "\n\n该命令仍需经过风险确认；取消后脚本仍保留在远端，但不会运行。",
                "我已核对，继续风险确认", false);
        if (!confirmed) {
            addSystemNotice("已取消上传后的执行；脚本保留在 " + result.remotePath() + "，本次未运行。", null);
            return;
        }
        ToolCallDto call = new ToolCallDto(correlationId,
                "run_command", command, "执行刚上传的脚本");
        PendingTool pending = new PendingTool(call, target.sessionId(), target.connectionId(), target.label());
        JPanel host = new JPanel();
        host.setOpaque(false);
        host.setLayout(new BoxLayout(host, BoxLayout.Y_AXIS));
        pending.card = new ToolCardView(pending);
        host.add(fullWidth(pending.card, 8, 0));
        messages.add(fullWidth(host, 0, 12));
        messages.revalidate();
        messages.repaint();
        scrollToBottom();
        recordAudit(pending, "PENDING", "WAITING_APPROVAL", null, null, null, null, null, null);
        batch.add(pending);
        awaitingApproval = true;
        updateInputState();
    }

    private void recordUploadAudit(String correlationId, RemoteScriptUploadPlan plan,
                                   RemoteScriptUploadResult result,
                                   String status, String errorMessage) {
        try {
            String detail = "correlation=" + correlationId
                    + (result == null ? "" : "; path=" + result.remotePath()
                    + "; sha256=" + result.sha256()
                    + "; bytes=" + result.sizeBytes()
                    + "; policy=" + result.conflictPolicy()
                    + (result.backupPath() == null ? "" : "; backup=" + result.backupPath())
                    + "; chmod=" + result.executePermissionAdded());
            AuditRecord record = new AuditRecord(
                    "audit_" + UUID.randomUUID().toString().replace("-", ""),
                    System.currentTimeMillis(),
                    plan.connectionId(),
                    plan.connectionName(),
                    plan.sessionId(),
                    correlationId,
                    "上传脚本：" + plan.remotePath(),
                    "FILE_TRANSFER",
                    "脚本上传",
                    List.of(),
                    false,
                    "UPLOAD_CONFIRMED",
                    status,
                    null,
                    null,
                    false,
                    null,
                    (int) Math.min(Integer.MAX_VALUE, plan.sizeBytes()),
                    false,
                    errorMessage,
                    "FILE_UPLOAD",
                    detail);
            context.audit.recordAsync(record);
        } catch (RuntimeException ignored) {
            // 审计失败不改变上传结果。
        }
    }

    private void beginAiRequest(AiTarget requestedTarget, long requestGeneration) {
        if (requestedTarget == null) {
            addSystemNotice("未选择目标连接；请先连接服务器，或使用 @ 选择已保存连接。", null);
            updateInputState();
            return;
        }
        if (requestedTarget.sessionId() != null && workspace.hasSession(requestedTarget.sessionId())) {
            requestAi(requestedTarget.sessionId(), requestGeneration);
            return;
        }
        if (requestedTarget.connectionId() == null) {
            addSystemNotice("目标 SSH 会话已断开或不存在；命令未执行。请重新连接或切换目标后重试。", null);
            updateInputState();
            return;
        }
        AiTarget saved = workspace.savedAiTarget(requestedTarget.connectionId());
        if (saved == null) {
            addSystemNotice("保存的目标连接已被删除；请重新选择连接。", null);
            updateInputState();
            return;
        }
        rememberTarget(saved);
        updateInputState();
        workspace.openConnection(context.connections.get(saved.connectionId()), false,
                (sessionId, error) -> SwingUtilities.invokeLater(() -> {
                    if (requestGeneration != generation) {
                        return;
                    }
                    if (error != null || sessionId == null) {
                        String message = error == null ? "连接失败。" : friendlyError(error);
                        addSystemNotice("无法按需连接到 " + saved.fullLabel() + "：" + message
                                + "。消息未发送，也没有改发到其他连接；请补全密码、确认主机密钥或检查网络后重试。",
                                () -> {
                                    if (requestGeneration == generation && !isLocked()) {
                                        beginAiRequest(saved, requestGeneration);
                                    }
                                });
                        updateInputState();
                        scrollToBottom();
                        return;
                    }
                    AiTarget connected = workspace.aiTarget(sessionId);
                    if (connected == null) {
                        connected = new AiTarget(sessionId, saved.connectionId(), saved.name(),
                                saved.description(), saved.group(), false);
                    }
                    rememberTarget(connected);
                    if (pinnedTargetKey != null && saved.connectionId().equals(connected.connectionId())) {
                        pinnedTargetKey = connected.key();
                    }
                    requestAi(sessionId, requestGeneration);
                }));
    }

    private void requestAi(String preferredSessionId) {
        requestAi(preferredSessionId, generation);
    }

    private void requestAi(String preferredSessionId, long requestGeneration) {
        AiTarget target = preferredSessionId == null ? currentTarget() : workspace.aiTarget(preferredSessionId);
        if (target == null && preferredSessionId != null) {
            target = knownTargets.get("s:" + preferredSessionId);
            if (target == null) {
                target = knownTargets.values().stream()
                        .filter(t -> preferredSessionId.equals(t.sessionId())).findFirst().orElse(null);
            }
            if (target != null && target.connectionId() != null) {
                target = new AiTarget(null, target.connectionId(), target.name(), target.description(),
                        target.group(), true);
            }
        }
        if (target == null) {
            addSystemNotice("目标 SSH 会话已断开或不存在；命令未执行。请重新连接或切换目标后重试。", null);
            updateInputState();
            return;
        }
        if (target.sessionId() == null || !workspace.hasSession(target.sessionId())) {
            beginAiRequest(target, requestGeneration);
            return;
        }
        rememberTarget(target);
        final AiTarget effectiveTarget = target;
        String sessionId = target.sessionId();
        int usedToolRounds = AiService.countToolRounds(history, sessionId);
        if (usedToolRounds >= maxToolRounds) {
            addSystemNotice("本次对话已达到 " + maxToolRounds
                    + " 轮命令执行上限（可配置范围 10–100）；为避免模型循环调用，已暂停自动续聊。"
                    + "请检查已有结果，或开始新的对话后继续。", null);
            updateInputState();
            scrollToBottom();
            return;
        }
        ChatRequest request = new ChatRequest(sessionId, target.connectionId(), target.label(),
                List.copyOf(history),
                new ChatContext(workspace.excerptForSession(sessionId), workspace.recentCommands(sessionId),
                        workspace.workingDirectoryForSession(sessionId)));
        requestInFlight = true;
        showThinking();
        updateInputState();
        scrollToBottom();
        SwingWorker<ChatResponse, Void> worker = new SwingWorker<>() {
            @Override
            protected ChatResponse doInBackground() {
                return context.ai.chat(request);
            }

            @Override
            protected void done() {
                if (aiWorker == this) {
                    aiWorker = null;
                }
                if (requestGeneration != generation) {
                    return;
                }
                requestInFlight = false;
                hideThinking();
                if (isCancelled()) {
                    addSystemNotice("已取消等待 AI 响应；没有命令被批准或执行。", null);
                    updateInputState();
                    scrollToBottom();
                    return;
                }
                try {
                    ChatResponse response = get();
                    handleResponse(response, effectiveTarget);
                } catch (CancellationException ex) {
                    addSystemNotice("已取消等待 AI 响应；没有命令被批准或执行。", null);
                    updateInputState();
                    scrollToBottom();
                } catch (Exception ex) {
                    String message = friendlyError(ex);
                    addSystemNotice(message, () -> {
                        if (requestGeneration == generation && !isLocked()) {
                            requestAi(sessionId, requestGeneration);
                        }
                    });
                    updateInputState();
                    scrollToBottom();
                }
            }
        };
        aiWorker = worker;
        worker.execute();
    }

    private void handleResponse(ChatResponse response, AiTarget target) {
        String sessionId = target.sessionId();
        String content = response == null || response.content() == null ? "" : response.content();
        List<ToolCallDto> calls = normalizeToolCalls(response == null ? null : response.toolCalls());
        List<ToolCallDto> targetedCalls = calls.stream()
                .map(call -> call.withTarget(sessionId, target.connectionId(), target.label()))
                .toList();
        history.add(ChatTurnDto.assistant(content, targetedCalls.isEmpty() ? null : targetedCalls,
                target.fullLabel(), sessionId, target.connectionId()));

        JPanel toolHost = new JPanel() {
            @Override
            public Dimension getMaximumSize() {
                Dimension pref = getPreferredSize();
                return new Dimension(Integer.MAX_VALUE, pref.height);
            }
        };
        toolHost.setOpaque(false);
        toolHost.setLayout(new BoxLayout(toolHost, BoxLayout.Y_AXIS));
        toolHost.setAlignmentX(Component.LEFT_ALIGNMENT);

        addAssistantMessage(content, calls.isEmpty(), response == null ? null : response.model(), toolHost, target);

        if (!targetedCalls.isEmpty()) {
            awaitingApproval = true;
            for (ToolCallDto call : targetedCalls) {
                PendingTool pending = new PendingTool(call, sessionId, target.connectionId(), target.fullLabel());
                pending.card = new ToolCardView(pending);
                batch.add(pending);
                toolHost.add(fullWidth(pending.card, 8, 0));
                recordAudit(pending, "PENDING", "WAITING_APPROVAL", null,
                        null, null, null, null, null);
            }
            toolHost.revalidate();
            toolHost.repaint();
            revalidate();
        }
        updateInputState();
        scrollToBottom();
    }

    private List<ToolCallDto> normalizeToolCalls(List<ToolCallDto> rawCalls) {
        List<ToolCallDto> result = new ArrayList<>();
        if (rawCalls == null) {
            return result;
        }
        for (ToolCallDto raw : rawCalls) {
            if (raw == null || raw.command() == null || raw.command().isBlank()) {
                continue;
            }
            String id = raw.id() == null || raw.id().isBlank()
                    ? "call_" + UUID.randomUUID().toString().substring(0, 8) : raw.id();
            String name = raw.name() == null || raw.name().isBlank() ? "run_command" : raw.name();
            String explanation = raw.explanation() == null ? "" : raw.explanation();
            result.add(new ToolCallDto(id, name, raw.command(), explanation));
        }
        return result;
    }

    private void executePending(PendingTool pending) {
        if (pending.done || executingTool || requestInFlight) {
            return;
        }
        pending.timeoutSeconds = pending.card.readTimeoutSeconds();
        if (pending.risk.requiresExtraConfirmation()) {
            boolean confirmed = ConfirmDialog.show(this,
                    "确认执行高风险命令", riskConfirmationMessage(pending),
                    "我已核对，仍要执行", true);
            if (!confirmed) {
                return;
            }
            pending.extraConfirmation = true;
        }
        pending.approval = pending.extraConfirmation ? "APPROVED_EXTRA_CONFIRM" : "APPROVED_ONCE";
        long gen = generation;
        int timeoutSeconds = pending.timeoutSeconds;
        if (!workspace.hasSession(pending.sessionId)) {
            ensurePendingSessionThenExecute(pending, gen, timeoutSeconds);
            return;
        }
        startApprovedExecution(pending, gen, pending.sessionId, timeoutSeconds);
    }

    private void ensurePendingSessionThenExecute(PendingTool pending, long gen, int timeoutSeconds) {
        if (pending.connectionId == null) {
            failPendingBeforeExecution(pending, "发起该命令的 SSH 会话已断开，且缺少保存的连接信息；命令未执行。",
                    "SESSION_DISCONNECTED", "会话已断开");
            return;
        }
        AiTarget saved = workspace.savedAiTarget(pending.connectionId);
        if (saved == null) {
            failPendingBeforeExecution(pending, "保存的目标连接已被删除，命令未执行；不会改发到其他连接。",
                    "CONNECTION_DELETED", "连接已删除");
            return;
        }
        pending.card.setExecuting();
        updateInputState();
        workspace.openConnection(context.connections.get(pending.connectionId), false,
                (sessionId, error) -> SwingUtilities.invokeLater(() -> {
                    if (gen != generation || pending.done) {
                        if (sessionId != null && error == null) {
                            workspace.revealSession(sessionId);
                        }
                        return;
                    }
                    if (error != null || sessionId == null || !workspace.hasSession(sessionId)) {
                        String detail = error == null ? "连接未建立。" : friendlyError(error);
                        failPendingBeforeExecution(pending,
                                "无法按需连接到目标，命令未执行，也没有改发到其他连接：" + detail,
                                "SESSION_CONNECT_FAILED", "连接失败");
                        return;
                    }
                    pending.sessionId = sessionId;
                    rememberTarget(workspace.aiTarget(sessionId));
                    startApprovedExecution(pending, gen, sessionId, timeoutSeconds);
                }));
    }

    private void failPendingBeforeExecution(PendingTool pending, String msg, String auditStatus, String cardBadge) {
        pending.done = true;
        pending.resultContent = "执行失败：" + msg;
        pending.rawOutput = msg;
        pending.resultError = true;
        pending.card.setResult(false, "执行失败", msg, true, cardBadge, msg);
        recordAudit(pending, pending.approval, auditStatus, null,
                false, null, 0, false, msg);
        updateInputState();
        checkBatchComplete();
    }

    private void startApprovedExecution(PendingTool pending, long gen, String sessionId, int timeoutSeconds) {
        executingTool = true;
        pending.running = true;
        workspace.recordCommand(sessionId, pending.call.command());
        pending.card.setExecuting();
        recordAudit(pending, pending.approval, "RUNNING", null, null, null, null, null, null);
        // Keep the target terminal visible; command output is shown in the AI card.
        workspace.revealSession(sessionId);
        updateInputState();
        String command = pending.call.command();
        ExecListener consoleMirror = new ExecListener() {
            @Override
            public void onStart(String executedCommand) {
                workspace.appendAiOutput(sessionId,
                        "\r\n──── AI 执行 · " + singleLine(executedCommand) + " ────\r\n");
            }

            @Override
            public void onOutput(String chunk, boolean stderr) {
                workspace.appendAiOutput(sessionId, normalizeConsoleNewlines(chunk));
            }

            @Override
            public void onFinish(ExecResult result) {
                String status = result.timedOut()
                        ? "超时"
                        : (result.exitCodeKnown() ? "exit " + result.exitCode() : "退出码未知");
                workspace.appendAiOutput(sessionId,
                        "\r\n──── AI 执行结束 · " + status + " · " + result.durationMs() + " ms ────\r\n");
            }
        };
        SwingWorker<ExecResult, Void> worker = new SwingWorker<>() {
            @Override
            protected ExecResult doInBackground() {
                return context.sessions.exec(sessionId, command, timeoutSeconds, consoleMirror);
            }

            @Override
            protected void done() {
                if (gen != generation) {
                    try {
                        ExecResult staleResult = get();
                        recordAudit(pending, pending.approval,
                                staleResult.timedOut() ? "TIMEOUT"
                                        : ((staleResult.exitCodeKnown() && staleResult.exitCode() != 0)
                                                ? "FAILED" : "SUCCESS"),
                                staleResult.exitCodeKnown() ? staleResult.exitCode() : null,
                                staleResult.exitCodeKnown(), staleResult.durationMs(),
                                staleResult.output() == null ? 0 : staleResult.output().length(),
                                staleResult.truncated(), null);
                    } catch (Exception ignored) {
                        recordAudit(pending, pending.approval, "EXECUTION_ERROR", null,
                                false, null, 0, false, "旧对话中的执行结束，但结果已不再显示。");
                    } finally {
                        pending.done = true;
                        pending.running = false;
                    }
                    return;
                }
                executingTool = false;
                pending.done = true;
                pending.running = false;
                try {
                    ExecResult result = get();
                    boolean failed = (result.exitCodeKnown() && result.exitCode() != 0) || result.timedOut();
                    String badge;
                    if (result.timedOut()) {
                        badge = "执行超时 · " + result.durationMs() + " ms";
                    } else if (failed) {
                        badge = "执行失败 · exit " + result.exitCode() + " · " + result.durationMs() + " ms";
                    } else if (!result.exitCodeKnown()) {
                        badge = "已结束 · 退出码未知 · " + result.durationMs() + " ms";
                    } else {
                        badge = "已执行 · exit 0 · " + result.durationMs() + " ms";
                    }
                    pending.resultContent = historyText(result);
                    pending.resultError = failed;
                    String output = result.output() == null ? "" : result.output();
                    pending.rawOutput = pending.resultContent;
                    String displayOutput = output.isBlank() ? "（无输出）" : output;
                    String note = result.timedOut() ? "命令执行超时，已终止。"
                            : (result.truncated() ? "输出过长，接收结果已截断；复制和导出仅包含实际收到的内容。" : null);
                    pending.card.setResult(!failed, badge, displayOutput, failed, note, pending.rawOutput);
                    recordAudit(pending, pending.approval,
                            result.timedOut() ? "TIMEOUT" : (failed ? "FAILED" : "SUCCESS"),
                            result.exitCodeKnown() ? result.exitCode() : null,
                            result.exitCodeKnown(), result.durationMs(), output.length(),
                            result.truncated(), null);
                } catch (Exception ex) {
                    String msg = friendlyError(ex);
                    workspace.appendAiOutput(sessionId,
                            "\r\n──── AI 执行失败：" + singleLine(msg) + " ────\r\n");
                    pending.resultContent = "执行失败：" + msg;
                    pending.rawOutput = msg;
                    pending.resultError = true;
                    pending.card.setResult(false, "执行失败", msg, true, null, msg);
                    recordAudit(pending, pending.approval, "EXECUTION_ERROR", null,
                            false, null, msg.length(), false, msg);
                }
                updateInputState();
                checkBatchComplete();
            }
        };
        worker.execute();
    }

    private void recordAudit(PendingTool pending, String approval, String status,
                              Integer exitCode, Boolean exitCodeKnown, Long durationMs,
                              Integer outputLength, Boolean outputTruncated, String errorMessage) {
        try {
            AuditRecord record = new AuditRecord(
                    "audit_" + UUID.randomUUID().toString().replace("-", ""),
                    System.currentTimeMillis(),
                    pending.connectionId,
                    pending.targetName,
                    pending.sessionId,
                    pending.call.id(),
                    pending.call.command(),
                    pending.risk.level().name(),
                    pending.risk.level().label(),
                    pending.risk.reasons(),
                    pending.risk.compound(),
                    approval,
                    status,
                    exitCode,
                    exitCodeKnown,
                    "TIMEOUT".equals(status),
                    durationMs,
                    outputLength,
                    outputTruncated,
                    errorMessage);
            context.audit.recordAsync(record);
        } catch (RuntimeException ex) {
            // Audit is a side channel and must never interrupt approval or command execution.
        }
    }

    private void rejectPending(PendingTool pending) {
        if (pending.done) {
            return;
        }
        pending.done = true;
        pending.resultContent = "用户拒绝了该命令，命令没有执行。";
        pending.rawOutput = pending.resultContent;
        pending.resultError = true;
        pending.card.setRejected(pending.resultContent);
        recordAudit(pending, "REJECTED", "REJECTED", null, false,
                null, pending.resultContent.length(), false, null);
        checkBatchComplete();
    }

    private void cancelPending(PendingTool pending, boolean updateBatch) {
        if (pending.done || pending.running) {
            return;
        }
        pending.done = true;
        pending.resultContent = "用户取消了该等待审批任务，命令没有执行。";
        pending.rawOutput = pending.resultContent;
        pending.resultError = true;
        if (pending.card != null) {
            pending.card.setCancelled(pending.resultContent);
        }
        recordAudit(pending, "CANCELLED", "CANCELLED", null, false,
                null, pending.resultContent.length(), false, pending.resultContent);
        if (updateBatch) {
            checkBatchComplete(false);
        }
    }

    private void checkBatchComplete() {
        checkBatchComplete(true);
    }

    private void checkBatchComplete(boolean continueWithAi) {
        if (batch.isEmpty()) {
            updateInputState();
            return;
        }
        for (PendingTool p : batch) {
            if (!p.done) {
                updateInputState();
                return;
            }
        }
        List<PendingTool> finished = new ArrayList<>(batch);
        batch.clear();
        awaitingApproval = false;
        String preferredSession = finished.get(0).sessionId;
        for (PendingTool p : finished) {
            String content = p.resultContent == null ? "" : p.resultContent;
            history.add(ChatTurnDto.tool(p.call.id(), p.call.name(), content, p.resultError,
                    p.targetName, p.sessionId, p.connectionId));
        }
        updateInputState();
        if (continueWithAi) {
            requestAi(preferredSession);
        }
    }

    private static String normalizeConsoleNewlines(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\r\n");
    }

    private static String singleLine(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("[\\r\\n\\u001B]+", " ").trim();
    }

    private String historyText(ExecResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append(result.exitCodeKnown() ? "exit code: " + result.exitCode() : "exit code: unknown")
                .append('\n');
        if (result.timedOut()) {
            sb.append("timed out: true\n");
        }
        if (result.truncated()) {
            sb.append("output truncated: true\n");
        }
        String output = result.output();
        sb.append(output == null || output.isEmpty() ? "(no output)" : output);
        return sb.toString();
    }

    static boolean isShiftEnter(KeyEvent event) {
        return event != null && isShiftEnter(event.getModifiersEx());
    }

    private static boolean isShiftEnter(int modifiersEx) {
        return (modifiersEx & InputEvent.SHIFT_DOWN_MASK) != 0;
    }

    interface MentionKeyHandler {
        boolean handle(int keyCode, int modifiersEx);
    }

    static void installMentionBindings(JTextArea input, java.util.function.BooleanSupplier popupVisible,
                                       MentionKeyHandler handler) {
        bindMentionKey(input, popupVisible, handler, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0),
                "scterm.chat-send");
        bindMentionKey(input, popupVisible, handler, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0),
                "move-up");
        bindMentionKey(input, popupVisible, handler, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0),
                "move-down");
        bindMentionKey(input, popupVisible, handler, KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0),
                "focus-traversal-forward");
        bindMentionKey(input, popupVisible, handler, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                "cancel");
    }

    private static void bindMentionKey(JTextArea input, java.util.function.BooleanSupplier popupVisible,
                                       MentionKeyHandler handler, KeyStroke stroke, String fallbackActionKey) {
        Object existingKey = input.getInputMap().get(stroke);
        String actionKey = existingKey instanceof String existing ? existing : "scterm.mention-fallback." + fallbackActionKey;
        javax.swing.Action resolvedFallback = input.getActionMap().get(actionKey);
        if (resolvedFallback == null) {
            resolvedFallback = input.getActionMap().get(fallbackActionKey);
        }
        final javax.swing.Action fallback = resolvedFallback;
        input.getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                int modifiers = event == null ? 0 : event.getModifiers();
                if (popupVisible.getAsBoolean() && handler.handle(stroke.getKeyCode(), modifiers)) {
                    return;
                }
                if (fallback != null) {
                    fallback.actionPerformed(event);
                } else if (stroke.getKeyCode() == KeyEvent.VK_TAB) {
                    input.transferFocus();
                }
            }
        });
        input.getInputMap().put(stroke, actionKey);
    }

    static void installSendBinding(JTextArea input, Runnable send) {
        input.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "scterm.chat-send");
        // Shift+Enter must remain a normal newline; the base text area handles it.
        input.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK),
                "insert-break");
        input.getActionMap().put("scterm.chat-send", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                send.run();
            }
        });
    }

    // ---- Copy & export ---------------------------------------------------------------------

    private void copyConversation() {
        if (history.isEmpty() && systemNotices.isEmpty()) {
            toasts.info("当前对话还没有可复制的内容");
            return;
        }
        List<ChatTurnDto> historySnapshot = List.copyOf(history);
        List<String> noticesSnapshot = List.copyOf(systemNotices);
        SwingWorker<String, Void> worker = new SwingWorker<>() {
            @Override
            protected String doInBackground() {
                return ChatTranscript.toMarkdown(historySnapshot, noticesSnapshot);
            }

            @Override
            protected void done() {
                try {
                    copyRaw(get(), "整个对话");
                } catch (Exception ex) {
                    toasts.error("复制对话失败：" + friendlyError(ex));
                }
            }
        };
        worker.execute();
    }

    private void exportConversation() {
        if (history.isEmpty() && systemNotices.isEmpty()) {
            toasts.info("当前对话还没有可导出的内容");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("导出 AI 对话");
        chooser.setFileFilter(new FileNameExtensionFilter("Markdown 文件 (*.md)", "md"));
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        chooser.setSelectedFile(new File(System.getProperty("user.home"), "scterm-ai-chat-" + stamp + ".md"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File selected = chooser.getSelectedFile();
        if (!selected.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".md")) {
            selected = new File(selected.getParentFile(), selected.getName() + ".md");
        }
        if (selected.exists()) {
            int overwrite = javax.swing.JOptionPane.showConfirmDialog(this,
                    "文件已存在，是否覆盖？\n" + selected.getName(), "确认覆盖",
                    javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE);
            if (overwrite != javax.swing.JOptionPane.YES_OPTION) {
                return;
            }
        }
        File target = selected;
        List<ChatTurnDto> historySnapshot = List.copyOf(history);
        List<String> noticesSnapshot = List.copyOf(systemNotices);
        SwingWorker<Void, Void> worker = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                String markdown = ChatTranscript.toMarkdown(historySnapshot, noticesSnapshot);
                FileIo.writeString(target.toPath(), markdown, StandardCharsets.UTF_8);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    toasts.success("对话已导出到 " + target.getName());
                } catch (Exception ex) {
                    toasts.error("导出失败：" + friendlyError(ex));
                }
            }
        };
        worker.execute();
    }

    private void copyRaw(String text, String label) {
        String value = text == null ? "" : text;
        try {
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(value), null);
            String size = value.length() > 100_000 ? "（" + value.length() + " 个字符）" : "";
            toasts.success("已复制" + label + size);
        } catch (IllegalStateException ex) {
            toasts.error("复制失败：系统剪贴板正被其他程序占用，请稍后重试");
        }
    }

    private JButton copyButton(String text, String content, String label) {
        JButton button = new JButton(text);
        button.setFont(Theme.ui(11));
        button.setForeground(Theme.TEXT_MUTED);
        button.setFocusable(false);
        button.setBorder(BorderFactory.createEmptyBorder(1, 5, 1, 5));
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setToolTipText("复制" + label + "原文，不包含界面按钮文字");
        button.addActionListener(e -> copyRaw(content, label));
        return button;
    }

    // ---- Rendering helpers -----------------------------------------------------------------

    private void hideEmptyPanel() {
        if (emptyPanel.getParent() == messages) {
            messages.remove(emptyPanel);
        }
    }

    private void addUserMessage(String text, AiTarget target) {
        JPanel column = Widgets.transparent(new BorderLayout(0, 4));
        JPanel meta = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        meta.add(Widgets.badge("目标：" + target.fullLabel(), Theme.ACCENT_BRIGHT, Theme.alpha(Theme.ACCENT, 24)));
        meta.add(copyButton("复制消息", text, "消息"));
        column.add(meta, BorderLayout.NORTH);
        CardPanel bubble = Widgets.card(new Color(0x12233e), new Color(0x21395c), 14);
        bubble.setLayout(new BorderLayout());
        bubble.setBorder(BorderFactory.createEmptyBorder(9, 12, 9, 12));
        MarkdownView view = new MarkdownView(text);
        view.setAlignmentX(Component.LEFT_ALIGNMENT);
        bubble.add(view, BorderLayout.CENTER);
        column.add(bubble, BorderLayout.CENTER);
        messages.add(fullWidth(column, 0, 12));
        messages.revalidate();
        messages.repaint();
        scrollToBottom();
    }

    private void addAssistantMessage(String content, boolean noTools, String model, JPanel toolHost, AiTarget target) {
        JPanel row = Widgets.transparent(new BorderLayout(9, 0));

        JPanel avatarWrap = Widgets.transparent(new BorderLayout());
        JComponent avatar = Widgets.iconTile(Icons.of("sparkles", 14, Theme.INDIGO),
                Theme.alpha(Theme.INDIGO, 28), 26);
        avatarWrap.add(avatar, BorderLayout.NORTH);
        row.add(avatarWrap, BorderLayout.WEST);

        JPanel column = Widgets.transparent(null);
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        column.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel targetMeta = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 0, 0));
        targetMeta.add(Widgets.badge("目标：" + target.fullLabel(), Theme.TEXT_MUTED, new Color(0x172238)));
        if (content != null && !content.isBlank()) {
            targetMeta.add(copyButton("复制回复", content, "回复"));
        }
        column.add(fullWidth(targetMeta, 0, 5));

        if (content != null && !content.isBlank()) {
            MarkdownView view = new MarkdownView(content);
            view.setAlignmentX(Component.LEFT_ALIGNMENT);
            final AiTarget messageTarget = target;
            view.setCodeBlockAction((code, language) -> openScriptUpload(messageTarget, code, language));
            column.add(fullWidth(view, 1, noTools ? 0 : 4));
        } else if (noTools) {
            JLabel empty = Widgets.label("（AI 未返回内容）", 12.5f, Theme.TEXT_MUTED);
            column.add(fullWidth(empty, 2, 0));
        } else {
            JLabel lead = Widgets.label("请求执行以下命令：", 12.5f, Theme.TEXT_SOFT);
            column.add(fullWidth(lead, 1, 2));
        }
        column.add(toolHost);
        row.add(column, BorderLayout.CENTER);

        messages.add(fullWidth(row, 0, 12));
        messages.revalidate();
        messages.repaint();
    }

    private void addSystemNotice(String message, Runnable retry) {
        CardPanel notice = Widgets.card(new Color(0x2a141a), new Color(0x5b2730), 12);
        notice.setLayout(new BorderLayout(8, 0));
        notice.setBorder(BorderFactory.createEmptyBorder(9, 10, 9, 10));
        JPanel iconWrap = Widgets.transparent(new BorderLayout());
        iconWrap.add(new JLabel(Icons.of("alert", 15, Theme.RED)), BorderLayout.NORTH);
        notice.add(iconWrap, BorderLayout.WEST);
        systemNotices.add(message);
        JTextArea text = Widgets.wrapped(message, Theme.ui(12.5f), new Color(0xf6c9c9), 34, 6);
        notice.add(text, BorderLayout.CENTER);
        if (retry != null) {
            JButton retryBtn = Widgets.linkButton("重试", Theme.ACCENT);
            retryBtn.addActionListener(e -> {
                notice.setVisible(false);
                retry.run();
            });
            JPanel wrap = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            wrap.add(retryBtn);
            notice.add(wrap, BorderLayout.EAST);
        }
        messages.add(fullWidth(notice, 0, 12));
        messages.revalidate();
        messages.repaint();
    }

    private void showThinking() {
        if (thinkingShown) {
            return;
        }
        thinkingShown = true;
        JPanel row = Widgets.transparent(new BorderLayout(9, 0));
        JPanel avatarWrap = Widgets.transparent(new BorderLayout());
        avatarWrap.add(Widgets.iconTile(Icons.of("sparkles", 14, Theme.INDIGO),
                Theme.alpha(Theme.INDIGO, 28), 26), BorderLayout.NORTH);
        row.add(avatarWrap, BorderLayout.WEST);
        JLabel label = Widgets.label("AI 正在思考", 12.5f, Theme.TEXT_MUTED);
        row.add(label, BorderLayout.CENTER);
        int[] dots = {0};
        thinkingTimer = new Timer(380, e -> {
            dots[0] = (dots[0] + 1) % 4;
            label.setText("AI 正在思考" + ".".repeat(dots[0]));
        });
        thinkingTimer.start();
        thinkingRow = fullWidth(row, 4, 12);
        messages.add(thinkingRow);
        messages.revalidate();
        messages.repaint();
    }

    private void hideThinking() {
        if (thinkingTimer != null) {
            thinkingTimer.stop();
            thinkingTimer = null;
        }
        if (thinkingRow != null) {
            messages.remove(thinkingRow);
            thinkingRow = null;
        }
        thinkingShown = false;
        messages.revalidate();
        messages.repaint();
    }

    private void scrollToBottom() {
        SwingUtilities.invokeLater(() -> {
            JScrollBar bar = scroll.getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
        });
        Timer later = new Timer(70, e -> {
            JScrollBar bar = scroll.getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
        });
        later.setRepeats(false);
        later.start();
    }

    private static Color riskColor(Level level) {
        return switch (level) {
            case L0, L1 -> Theme.AMBER;
            case L2 -> Theme.ORANGE;
            case L3, L4 -> Theme.RED;
        };
    }

    private static String riskConfirmationMessage(PendingTool pending) {
        return "该命令被判定为 " + pending.risk.level().name() + "「"
                + pending.risk.level().label() + "」。\n\n"
                + pending.risk.summary()
                + "\n\n目标：" + pending.targetName
                + "\n\n这是额外确认，不是执行授权。请核对上方完整命令；只有继续确认后才会执行。";
    }

    private static String friendlyError(Throwable ex) {
        Throwable current = ex;
        if (current instanceof ExecutionException && current.getCause() != null) {
            current = current.getCause();
        }
        while (!(current instanceof ApiException) && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String msg = current.getMessage();
        if (msg == null || msg.isBlank()) {
            msg = current.getClass().getSimpleName();
        }
        return msg;
    }

    /** Wraps a component with a bottom gap and makes it stretch horizontally in a BoxLayout. */
    private static JComponent fullWidth(JComponent component, int top, int bottom) {
        JPanel wrap = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getMaximumSize() {
                Dimension pref = getPreferredSize();
                return new Dimension(Integer.MAX_VALUE, pref.height);
            }
        };
        wrap.setOpaque(false);
        wrap.setBorder(BorderFactory.createEmptyBorder(top, 0, bottom, 0));
        wrap.add(component, BorderLayout.CENTER);
        wrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        return wrap;
    }

    private static int estimateLines(String text, int charsPerLine) {
        if (text == null || text.isEmpty()) {
            return 1;
        }
        int lines = 0;
        int perLine = Math.max(8, charsPerLine);
        for (String raw : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            lines += Math.max(1, (int) Math.ceil(Widgets.displayWidth(raw) / (double) perLine));
        }
        return Math.max(1, lines);
    }

    /** Monospace output/command area that becomes scrollable when taller than maxRows. */
    private static JComponent scrollableText(String text, Font font, Color color, int charsPerLine, int maxRows) {
        String value = text == null ? "" : text;
        int lines = estimateLines(value, charsPerLine);
        int visible = Math.min(lines, maxRows);
        JTextArea area = Widgets.wrapped(value, font, color, charsPerLine, visible);
        if (lines <= maxRows) {
            return area;
        }
        JScrollPane sp = new JScrollPane(area);
        sp.setBorder(null);
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        sp.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        Widgets.styleScrollBar(sp.getVerticalScrollBar());
        int rowH = area.getFontMetrics(font).getHeight();
        int height = rowH * maxRows + 6;
        sp.setPreferredSize(new Dimension(120, height));
        sp.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
        sp.setAlignmentX(Component.LEFT_ALIGNMENT);
        return sp;
    }

    // ---- Pending tool state & approval card ------------------------------------------------

    private final class PendingTool {
        final ToolCallDto call;
        String sessionId;
        final String connectionId;
        final String targetName;
        final Assessment risk;
        final long createdAt = System.currentTimeMillis();
        ToolCardView card;
        boolean done;
        boolean running;
        String approval = "PENDING";
        boolean extraConfirmation;
        int timeoutSeconds;
        String resultContent = "";
        String rawOutput = "";
        boolean resultError;

        PendingTool(ToolCallDto call, String sessionId, String connectionId, String targetName) {
            this.call = call;
            this.sessionId = sessionId;
            this.connectionId = connectionId;
            this.targetName = targetName;
            this.risk = CommandRiskAnalyzer.assess(call.command());
            this.timeoutSeconds = Math.max(1, Math.min(300,
                    context.properties.getExecDefaultTimeoutSeconds()));
        }
    }

    private final class ToolCardView extends CardPanel {
        private final PendingTool pending;
        private final JPanel badgeWrap = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        private final JPanel actionsRow = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        private final JPanel inner = Widgets.transparent(null);
        private final JButton executeBtn;
        private final JButton rejectBtn;
        private final JButton cancelBtn;
        private final JSpinner timeoutSpinner;

        ToolCardView(PendingTool pending) {
            super(new BorderLayout(), new Color(0x0c1628), new Color(0x22344f), 12);
            this.pending = pending;
            setBorder(BorderFactory.createEmptyBorder(8, 10, 10, 10));
            inner.setLayout(new BoxLayout(inner, BoxLayout.Y_AXIS));
            add(inner, BorderLayout.CENTER);

            JPanel header = Widgets.transparent(new BorderLayout());
            JPanel titleBox = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 5, 0));
            titleBox.add(new JLabel(Icons.of("terminal", 13, Theme.INDIGO)));
            titleBox.add(Widgets.boldLabel("请求执行命令", 11.5f, new Color(0xa5b4fc)));
            header.add(titleBox, BorderLayout.WEST);
            header.add(badgeWrap, BorderLayout.EAST);
            setStatus("等待批准", Theme.AMBER, Theme.alpha(Theme.AMBER, 30));
            inner.add(fullWidth(header, 0, 4));

            JPanel targetRow = Widgets.transparent(new BorderLayout(6, 0));
            JTextArea targetLabel = Widgets.wrapped("目标：" + pending.targetName,
                    Theme.ui(11.5f), Theme.TEXT_MUTED, 20, 0);
            targetRow.add(targetLabel, BorderLayout.CENTER);
            targetRow.add(copyButton("复制命令", pending.call.command(), "命令"), BorderLayout.EAST);
            inner.add(fullWidth(targetRow, 0, 6));

            // Command block
            CardPanel cmdCard = Widgets.card(new Color(0x080e1a), new Color(0x1a2b44), 9);
            cmdCard.setLayout(new BorderLayout());
            cmdCard.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
            String cmd = "$ " + pending.call.command();
            JComponent cmdText = scrollableText(cmd, Theme.mono(12.5f), Theme.TEXT, 36, 8);
            cmdCard.add(cmdText, BorderLayout.CENTER);
            inner.add(fullWidth(cmdCard, 0, 7));

            Color riskColor = riskColor(pending.risk.level());
            String riskText = "风险 " + pending.risk.level().name() + " · "
                    + pending.risk.level().label() + "\n"
                    + String.join("\n", pending.risk.reasons().stream().limit(3)
                    .map(reason -> "• " + reason).toList())
                    + "\n仅作本地辅助判断；每条命令仍需你明确批准，不会自动执行。";
            JTextArea riskArea = Widgets.wrapped(riskText, Theme.ui(11.5f), riskColor, 42, 7);
            riskArea.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Theme.alpha(riskColor, 65), 1, true),
                    BorderFactory.createEmptyBorder(6, 8, 6, 8)));
            inner.add(fullWidth(riskArea, 0, 7));

            // Explanation
            String explanation = pending.call.explanation();
            if (explanation != null && !explanation.isBlank()) {
                JTextArea exp = Widgets.wrapped(explanation, Theme.ui(12.5f), Theme.TEXT_SOFT, 33, 7);
                inner.add(fullWidth(exp, 0, 7));
            }

            JPanel timeoutRow = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 8, 0));
            timeoutRow.add(Widgets.label("本次超时", 11.5f, Theme.TEXT_MUTED));
            timeoutSpinner = new JSpinner(new SpinnerNumberModel(
                    pending.timeoutSeconds, 1, 300, 10));
            timeoutSpinner.setToolTipText("仅对本次命令生效，范围 1–300 秒；默认值来自全局命令超时配置");
            JComponent timeoutEditor = timeoutSpinner.getEditor();
            if (timeoutEditor instanceof JSpinner.DefaultEditor defaultEditor) {
                defaultEditor.getTextField().setColumns(4);
                defaultEditor.getTextField().setHorizontalAlignment(JTextField.RIGHT);
            }
            timeoutRow.add(timeoutSpinner);
            timeoutRow.add(Widgets.label("秒（1–300）", 11f, Theme.TEXT_FAINT));
            inner.add(fullWidth(timeoutRow, 0, 7));

            // Actions
            rejectBtn = Widgets.dangerButton("拒绝", Icons.of("x", 11, Theme.RED));
            rejectBtn.setToolTipText("拒绝执行该命令，并把拒绝结果反馈给 AI 继续分析");
            cancelBtn = Widgets.secondaryButton("取消", Icons.of("minus-circle", 11, Theme.TEXT_MUTED));
            cancelBtn.setToolTipText("取消该等待审批任务，不向 AI 反馈拒绝结果");
            executeBtn = Widgets.successButton("执行", Icons.of("play", 11, new Color(0x03170f)));
            executeBtn.setToolTipText("批准并在该卡片绑定的 SSH 会话中执行命令");
            rejectBtn.addActionListener(e -> rejectPending(pending));
            cancelBtn.addActionListener(e -> cancelPending(pending, true));
            executeBtn.addActionListener(e -> executePending(pending));
            actionsRow.add(rejectBtn);
            actionsRow.add(cancelBtn);
            actionsRow.add(executeBtn);
            inner.add(fullWidth(actionsRow, 0, 0));
        }

        void setStatus(String text, Color fg, Color bg) {
            badgeWrap.removeAll();
            badgeWrap.add(Widgets.badge(text, fg, bg));
            badgeWrap.revalidate();
            badgeWrap.repaint();
        }

        int readTimeoutSeconds() {
            try {
                timeoutSpinner.commitEdit();
            } catch (java.text.ParseException ignored) {
                // SpinnerNumberModel keeps the previous valid value when text is invalid.
            }
            Object value = timeoutSpinner.getValue();
            int seconds = value instanceof Number number ? number.intValue() : pending.timeoutSeconds;
            return Math.max(1, Math.min(300, seconds));
        }

        void setExecuting() {
            setStatus("正在执行…", Theme.AMBER, Theme.alpha(Theme.AMBER, 30));
            executeBtn.setEnabled(false);
            rejectBtn.setEnabled(false);
            cancelBtn.setEnabled(false);
            timeoutSpinner.setEnabled(false);
        }

        void setRejected(String resultText) {
            setStatus("已拒绝", Theme.TEXT_MUTED, new Color(0x1a2438));
            actionsRow.setVisible(false);
            addClosedResultRow(resultText);
        }

        void setCancelled(String resultText) {
            setStatus("已取消", Theme.TEXT_MUTED, new Color(0x1a2438));
            actionsRow.setVisible(false);
            addClosedResultRow(resultText);
        }

        private void addClosedResultRow(String resultText) {
            JPanel resultRow = Widgets.transparent(new BorderLayout(6, 0));
            resultRow.add(Widgets.label(resultText, 11.5f, Theme.TEXT_MUTED), BorderLayout.CENTER);
            resultRow.add(copyButton("复制结果", resultText, "审批结果"), BorderLayout.EAST);
            inner.add(fullWidth(resultRow, 2, 0));
            inner.revalidate();
            inner.repaint();
            revalidate();
        }

        void setResult(boolean ok, String badge, String output, boolean error, String note, String rawOutput) {
            Color accent = ok ? Theme.GREEN : Theme.RED;
            setStatus(badge, accent, Theme.alpha(accent, 30));
            actionsRow.setVisible(false);

            CardPanel outCard = Widgets.card(new Color(0x080e1a), error ? new Color(0x3a2028) : new Color(0x1a2b44), 9);
            outCard.setLayout(new BorderLayout(0, 4));
            outCard.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
            JPanel outputHeader = Widgets.transparent(new BorderLayout(6, 2));
            if (note != null && !note.isBlank()) {
                outputHeader.add(Widgets.label(note, 11.5f, error ? new Color(0xfca5a5) : Theme.TEXT_MUTED),
                        BorderLayout.CENTER);
            }
            outputHeader.add(copyButton("复制结果", rawOutput, "复制实际接收的执行结果；如远端输出被截断会保留标记"), BorderLayout.EAST);
            outCard.add(outputHeader, BorderLayout.NORTH);
            String display = output == null ? "" : output;
            if (display.length() > 3000) {
                display = display.substring(0, 3000) + "\n…[界面仅显示前 3000 个字符，完整结果已提供给 AI]";
            }
            if (display.isBlank()) {
                display = "（无输出）";
            }
            Color outColor = error ? new Color(0xfca5a5) : new Color(0xc6d4e6);
            outCard.add(scrollableText(display, Theme.mono(11.5f), outColor, 38, 12), BorderLayout.CENTER);
            inner.add(fullWidth(outCard, 2, 0));
            inner.revalidate();
            inner.repaint();
            revalidate();
            repaint();
        }
    }
}

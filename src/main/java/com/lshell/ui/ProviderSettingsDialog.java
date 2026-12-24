package com.lshell.ui;

import com.lshell.common.ApiException;
import com.lshell.dto.ProviderDtos.ProviderDto;
import com.lshell.dto.ProviderDtos.RouteDto;
import com.lshell.dto.ProviderDtos.RoutingDto;
import com.lshell.dto.ProviderDtos.RoutingRequest;
import com.lshell.dto.ProviderDtos.TestResult;
import com.lshell.model.AiProtocol;
import com.lshell.ui.Widgets.CardPanel;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * Modal settings window with two sections: model providers (add / edit /
 * delete / test) and routing (chat model + command-completion model).
 */
public final class ProviderSettingsDialog {

    private final JDialog dialog;
    private final AppContext context;
    private final CardLayout contentCards = new CardLayout();
    private final JPanel content = new JPanel(contentCards);
    private final JButton navProviders;
    private final JButton navRouting;
    private final JButton navAudit;

    // Providers tab
    private final ScrollableColumn providerList = new ScrollableColumn();
    private final JLabel providerCount = Widgets.label("0 个供应商", 11.5f, Theme.TEXT_FAINT);
    private List<ProviderDto> providers = new ArrayList<>();
    private boolean providersLoaded;

    // Routing tab
    private final JLabel routingSummary;
    private final JComboBox<String> chatProviderCombo = new JComboBox<>();
    private final JComboBox<String> chatModelCombo = new JComboBox<>();
    private final JComboBox<String> completionProviderCombo = new JComboBox<>();
    private final JComboBox<String> completionModelCombo = new JComboBox<>();
    private final JTextArea globalPromptArea = new JTextArea(5, 20);
    private final JLabel globalPromptCount = Widgets.label("0 / 8000", 11, Theme.TEXT_FAINT);
    private final JLabel routingStatus = Widgets.label("", 12, Theme.TEXT_MUTED);
    private final JButton[] saveRoutingBtn = new JButton[1];
    private final List<String> chatProviderIds = new ArrayList<>();
    private final List<String> completionProviderIds = new ArrayList<>();
    private boolean loadingRouting;
    private boolean routingLoaded;

    private ProviderSettingsDialog(Window owner, AppContext context) {
        super();
        this.context = context;
        this.dialog = new JDialog(owner, "模型与路由设置", JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);

        // ---- Top header ----
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));
        header.add(Widgets.iconTile(Icons.of("settings", 19, Theme.ACCENT), Theme.alpha(Theme.ACCENT, 28), 38),
                BorderLayout.WEST);
        JPanel headerTexts = new JPanel(new BorderLayout(0, 2));
        headerTexts.setOpaque(false);
        headerTexts.add(Widgets.boldLabel("模型与路由设置", 16, Theme.TEXT), BorderLayout.NORTH);
        headerTexts.add(Widgets.label("配置 AI 供应商与对话 / 命令补全使用的大模型", 12, Theme.TEXT_MUTED),
                BorderLayout.SOUTH);
        header.add(headerTexts, BorderLayout.CENTER);
        root.add(header, BorderLayout.NORTH);

        // ---- Left navigation ----
        JPanel nav = new JPanel();
        nav.setOpaque(true);
        nav.setBackground(Theme.BG_SIDEBAR);
        nav.setLayout(new BoxLayout(nav, BoxLayout.Y_AXIS));
        nav.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.BORDER),
                BorderFactory.createEmptyBorder(14, 10, 10, 10)));
        nav.setPreferredSize(new Dimension(188, 480));

        navProviders = navButton("模型供应商", "server", true);
        navRouting = navButton("路由设置", "link", false);
        navAudit = navButton("命令审计", "shield", false);
        navProviders.addActionListener(e -> showSection("providers"));
        navRouting.addActionListener(e -> {
            showSection("routing");
            loadRouting();
        });
        navAudit.addActionListener(e -> AuditDialog.open(dialog, context));
        nav.add(navProviders);
        nav.add(Box.createVerticalStrut(4));
        nav.add(navRouting);
        nav.add(Box.createVerticalStrut(4));
        nav.add(navAudit);
        nav.add(Box.createVerticalGlue());
        JLabel navHint = new JLabel("<html><div style='width: 148px;'>API Key 与连接密码均使用 AES-256-GCM 加密保存在本机。</div></html>");
        navHint.setFont(Theme.ui(11));
        navHint.setForeground(Theme.TEXT_FAINT);
        navHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        navHint.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 4));
        nav.add(navHint);
        root.add(nav, BorderLayout.WEST);

        // ---- Content deck ----
        content.setOpaque(false);
        content.add(buildProvidersTab(), "providers");
        routingSummary = Widgets.label("", 12, Theme.TEXT_MUTED);
        content.add(buildRoutingTab(), "routing");
        root.add(content, BorderLayout.CENTER);

        // ---- Footer ----
        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER),
                BorderFactory.createEmptyBorder(10, 20, 12, 20)));
        footer.add(Widgets.label("配置文件位于本机 ~/.lshell/lshell.json（或 LShell 数据目录）", 11.5f, Theme.TEXT_FAINT),
                BorderLayout.WEST);
        JButton close = Widgets.secondaryButton("关闭", null);
        close.addActionListener(e -> dialog.dispose());
        JPanel closeWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        closeWrap.setOpaque(false);
        closeWrap.add(close);
        footer.add(closeWrap, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        dialog.setContentPane(root);
        dialog.setSize(900, 620);
        dialog.setMinimumSize(new Dimension(820, 560));
        dialog.setLocationRelativeTo(owner);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        showSection("providers");
        reloadProviders(false);
        loadRouting();
    }

    /** Opens the modal settings window and blocks until it is closed. */
    public static void open(Component parent, AppContext context) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        ProviderSettingsDialog settings = new ProviderSettingsDialog(owner, context);
        settings.dialog.setVisible(true);
    }

    // ---- Navigation ------------------------------------------------------------------------

    private JButton navButton(String text, String iconName, boolean active) {
        JButton b = new JButton(text, Icons.of(iconName, 16, active ? Theme.ACCENT : Theme.TEXT_MUTED));
        b.setFont(active ? Theme.uiBold(13) : Theme.ui(13));
        b.setForeground(active ? Theme.TEXT : Theme.TEXT_SOFT);
        b.setFocusPainted(false);
        b.setIconTextGap(9);
        b.setHorizontalAlignment(JButton.LEFT);
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        b.setPreferredSize(new Dimension(160, 38));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0a101d; foreground: #b9c6da; hoverBackground: #15223a;"
                + " pressedBackground: #101b30; margin: 8, 10, 8, 10;");
        return b;
    }

    private void showSection(String key) {
        contentCards.show(content, key);
        boolean providersActive = "providers".equals(key);
        styleNav(navProviders, providersActive, "server");
        styleNav(navRouting, !providersActive, "link");
        if (providersActive) {
            reloadProviders(true);
        } else {
            loadRouting();
        }
    }

    private void styleNav(JButton button, boolean active, String iconName) {
        button.setFont(active ? Theme.uiBold(13) : Theme.ui(13));
        button.setForeground(active ? Theme.TEXT : Theme.TEXT_SOFT);
        button.setIcon(Icons.of(iconName, 16, active ? Theme.ACCENT : Theme.TEXT_MUTED));
        button.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: " + (active ? "#15223a" : "#0a101d") + "; foreground: #b9c6da;"
                + " hoverBackground: #1a2a47; pressedBackground: #101b30; margin: 8, 10, 8, 10;");
        button.repaint();
    }

    // ---- Providers tab ---------------------------------------------------------------------

    private JComponent buildProvidersTab() {
        JPanel tab = new JPanel(new BorderLayout());
        tab.setOpaque(false);

        JPanel top = new JPanel(new BorderLayout(12, 0));
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(14, 18, 10, 18));
        JPanel titles = new JPanel(new BorderLayout(0, 2));
        titles.setOpaque(false);
        titles.add(Widgets.boldLabel("模型供应商", 14, Theme.TEXT), BorderLayout.NORTH);
        titles.add(Widgets.label("添加 OpenAI 兼容或 Anthropic 协议的服务，并设置可用模型。", 12, Theme.TEXT_MUTED),
                BorderLayout.SOUTH);
        top.add(titles, BorderLayout.WEST);
        JButton add = Widgets.primaryButton("添加供应商", Icons.of("plus", 14, new Color(0x04121f)));
        add.addActionListener(e -> addProvider());
        JPanel addWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        addWrap.setOpaque(false);
        addWrap.add(add);
        top.add(addWrap, BorderLayout.EAST);
        tab.add(top, BorderLayout.NORTH);

        providerList.setBorder(BorderFactory.createEmptyBorder(2, 18, 12, 18));
        JScrollPane scroll = Widgets.scroll(providerList);
        tab.add(scroll, BorderLayout.CENTER);

        return tab;
    }

    private void reloadProviders(boolean silent) {
        try {
            providers = new ArrayList<>(context.providers.list());
            providersLoaded = true;
        } catch (RuntimeException ex) {
            providers = new ArrayList<>();
            if (!silent) {
                // Store may not be readable yet; list will stay empty with an error state.
            }
        }
        rebuildProviderList();
    }

    private void rebuildProviderList() {
        providerList.removeAll();
        providerCount.setText(providers.size() + " 个供应商");
        if (providers.isEmpty()) {
            providerList.add(buildProvidersEmpty());
        } else {
            for (int i = 0; i < providers.size(); i++) {
                ProviderDto p = providers.get(i);
                providerList.add(buildProviderCard(p));
                if (i < providers.size() - 1) {
                    providerList.add(Box.createVerticalStrut(10));
                }
            }
        }
        providerList.add(Box.createVerticalGlue());
        providerList.revalidate();
        providerList.repaint();
    }

    private JComponent buildProvidersEmpty() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(38, 12, 12, 12));

        JComponent tile = Widgets.iconTile(Icons.of("sparkles", 22, Theme.INDIGO),
                Theme.alpha(Theme.INDIGO, 26), 46);
        tile.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(tile);
        panel.add(Box.createVerticalStrut(14));
        JLabel title = Widgets.boldLabel("还没有配置模型供应商", 14, Theme.TEXT_SOFT);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(title);
        panel.add(Box.createVerticalStrut(6));
        JLabel desc = new JLabel("<html><div style='text-align:center; width: 470px;'>"
                + "添加 DeepSeek、OpenAI、Anthropic、Ollama 或其他兼容接口的服务后，<br>"
                + "即可在右侧 AI 助手中对话，并在底部输入框获得命令补全。</div></html>");
        desc.setFont(Theme.ui(12.5f));
        desc.setForeground(Theme.TEXT_MUTED);
        desc.setHorizontalAlignment(JLabel.CENTER);
        desc.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(desc);
        panel.add(Box.createVerticalStrut(18));
        JButton add = Widgets.primaryButton("添加第一个供应商", Icons.of("plus", 14, new Color(0x04121f)));
        add.setAlignmentX(Component.CENTER_ALIGNMENT);
        add.addActionListener(e -> addProvider());
        panel.add(add);
        Dimension pref = panel.getPreferredSize();
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height + 30));
        return panel;
    }

    private JComponent buildProviderCard(ProviderDto p) {
        CardPanel card = Widgets.card(Theme.BG_CARD, Theme.BORDER, 14);
        card.setLayout(new BorderLayout(12, 0));
        card.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 10));

        boolean anthropic = p.protocol() == AiProtocol.ANTHROPIC;
        Color accent = anthropic ? Theme.ORANGE : Theme.ACCENT;
        card.add(Widgets.iconTile(Icons.of("sparkles", 17, accent), Theme.alpha(accent, 28), 38),
                BorderLayout.WEST);

        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

        JPanel nameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        nameRow.setOpaque(false);
        nameRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        nameRow.add(Widgets.boldLabel(p.name(), 13.5f, Theme.TEXT));
        String protocolText = anthropic ? "Anthropic" : "OpenAI 兼容";
        nameRow.add(Widgets.badge(protocolText, anthropic ? new Color(0xfed7aa) : new Color(0xa5f3fc),
                anthropic ? new Color(0x3a2412) : new Color(0x0e3440)));
        if (p.hasApiKey()) {
            nameRow.add(Widgets.badge("已保存 Key", new Color(0x86efac), new Color(0x0f3324)));
        } else {
            nameRow.add(Widgets.badge("未设置 Key", new Color(0xfcd34d), new Color(0x3a2f0c)));
        }
        nameRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, nameRow.getPreferredSize().height));
        center.add(nameRow);
        center.add(Box.createVerticalStrut(5));

        JLabel url = Widgets.monoLabel(Widgets.ellipsis(p.baseUrl(), Theme.mono(11.5f), 410), 11.5f, Theme.TEXT_MUTED);
        url.setToolTipText(p.baseUrl());
        url.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(url);
        center.add(Box.createVerticalStrut(4));

        String modelText = "默认模型：" + (p.defaultModel() == null || p.defaultModel().isBlank()
                ? "未设置" : p.defaultModel()) + " · 共 " + p.models().size() + " 个模型";
        JLabel models = Widgets.label(Widgets.ellipsis(modelText, Theme.ui(11.5f), 410), 11.5f,
                p.defaultModel() == null || p.defaultModel().isBlank() ? Theme.AMBER : Theme.TEXT_SOFT);
        models.setToolTipText(modelText);
        models.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(models);

        card.add(center, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        actions.setOpaque(false);

        JButton test = smallButton("测试", Icons.of("shield", 13, Theme.TEXT_SOFT), Theme.TEXT_SOFT);
        test.setToolTipText("测试该供应商的连接与 API Key");
        test.addActionListener(e -> testProvider(p, test));
        JButton edit = smallButton("编辑", Icons.of("edit", 13, Theme.TEXT_SOFT), Theme.TEXT_SOFT);
        edit.addActionListener(e -> editProvider(p));
        JButton delete = smallButton("删除", Icons.of("trash", 13, Theme.RED), Theme.RED);
        delete.addActionListener(e -> deleteProvider(p));
        actions.add(test);
        actions.add(edit);
        actions.add(delete);
        card.add(actions, BorderLayout.EAST);
        return card;
    }

    private JButton smallButton(String text, javax.swing.Icon icon, Color fg) {
        JButton b = new JButton(text, icon);
        b.setFont(Theme.ui(11.5f));
        b.setForeground(fg);
        b.setFocusPainted(false);
        b.setIconTextGap(5);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.putClientProperty(Widgets.STYLE, "arc: 8; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #101a2e; foreground: #b9c6da; borderColor: #22324c; hoverBackground: #1a2c4c;"
                + " pressedBackground: #0f1a2f; margin: 5, 9, 5, 9;");
        return b;
    }

    private void addProvider() {
        ProviderDto saved = ProviderDialog.open(dialog, context, null);
        if (saved != null) {
            reloadProviders(false);
            loadRouting();
        }
    }

    private void editProvider(ProviderDto existing) {
        ProviderDto saved = ProviderDialog.open(dialog, context, existing);
        if (saved != null) {
            reloadProviders(false);
            loadRouting();
        }
    }

    private void deleteProvider(ProviderDto p) {
        boolean ok = ConfirmDialog.show(dialog, "删除模型供应商",
                "确定要删除「" + p.name() + "」吗？\n如果对话或补全路由正在使用它，对应路由会被清空，需要重新选择模型。",
                "删除", true);
        if (!ok) {
            return;
        }
        try {
            context.providers.delete(p.id());
            reloadProviders(false);
            loadRouting();
        } catch (RuntimeException ex) {
            ConfirmDialog.show(dialog, "删除失败", ProviderDialog.errorMessage(ex), "知道了", false);
        }
    }

    private void testProvider(ProviderDto p, JButton trigger) {
        trigger.setEnabled(false);
        trigger.setText("测试中…");
        SwingWorker<TestResult, Void> worker = new SwingWorker<>() {
            @Override
            protected TestResult doInBackground() {
                return context.providers.test(p.id());
            }

            @Override
            protected void done() {
                trigger.setEnabled(true);
                trigger.setText("测试");
                try {
                    TestResult result = get();
                    ConfirmDialog.show(dialog, "连接成功",
                            result.message() + "\n响应耗时：" + result.latencyMs() + " ms", "好的", false);
                } catch (Exception ex) {
                    ConfirmDialog.show(dialog, "连接测试失败", ProviderDialog.errorMessage(ex), "知道了", true);
                }
            }
        };
        worker.execute();
    }

    // ---- Routing tab -----------------------------------------------------------------------

    private JComponent buildRoutingTab() {
        JPanel tab = new JPanel(new BorderLayout());
        tab.setOpaque(false);

        JPanel form = new JPanel();
        form.setOpaque(false);
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setBorder(BorderFactory.createEmptyBorder(14, 20, 10, 20));

        routingSummary.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(routingSummary);
        form.add(Box.createVerticalStrut(14));

        // Chat route card
        CardPanel chatCard = Widgets.card(Theme.BG_CARD, Theme.BORDER, 14);
        chatCard.setLayout(new BorderLayout(0, 10));
        chatCard.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        chatCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel chatHead = new JPanel(new BorderLayout(0, 3));
        chatHead.setOpaque(false);
        chatHead.add(Widgets.boldLabel("对话模型", 13.5f, Theme.TEXT), BorderLayout.NORTH);
        chatHead.add(Widgets.label("右侧 AI 助手使用该模型理解问题、规划步骤并解释命令输出。", 12, Theme.TEXT_MUTED),
                BorderLayout.SOUTH);
        chatCard.add(chatHead, BorderLayout.NORTH);

        configureCombo(chatProviderCombo);
        configureCombo(chatModelCombo);
        chatModelCombo.setEditable(true);
        chatModelCombo.setToolTipText("可从列表选择，也可以直接输入服务端支持的模型名称");

        JPanel chatFields = new JPanel(new java.awt.GridBagLayout());
        chatFields.setOpaque(false);
        java.awt.GridBagConstraints gc = new java.awt.GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = 0;
        gc.weightx = 1;
        gc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gc.insets = new java.awt.Insets(0, 0, 0, 8);
        chatFields.add(labelled("供应商", chatProviderCombo), gc);
        gc.gridx = 1;
        gc.weightx = 1.6;
        gc.insets = new java.awt.Insets(0, 8, 0, 0);
        chatFields.add(labelled("模型", chatModelCombo), gc);
        chatCard.add(chatFields, BorderLayout.CENTER);
        form.add(chatCard);
        form.add(Box.createVerticalStrut(12));

        // Completion route card
        CardPanel compCard = Widgets.card(Theme.BG_CARD, Theme.BORDER, 14);
        compCard.setLayout(new BorderLayout(0, 10));
        compCard.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        compCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel compHead = new JPanel(new BorderLayout(0, 3));
        compHead.setOpaque(false);
        compHead.add(Widgets.boldLabel("命令补全模型", 13.5f, Theme.TEXT), BorderLayout.NORTH);
        compHead.add(Widgets.label("底部命令输入框在停顿后请求行尾补全建议，按 Tab 接受。可选择更快的轻量模型。",
                12, Theme.TEXT_MUTED), BorderLayout.SOUTH);
        compCard.add(compHead, BorderLayout.NORTH);

        configureCombo(completionProviderCombo);
        configureCombo(completionModelCombo);
        completionModelCombo.setEditable(true);
        completionModelCombo.setToolTipText("可输入自定义模型名称；仅当补全模型不使用「跟随对话模型」时生效");

        JPanel compFields = new JPanel(new java.awt.GridBagLayout());
        compFields.setOpaque(false);
        java.awt.GridBagConstraints gc2 = new java.awt.GridBagConstraints();
        gc2.gridx = 0;
        gc2.gridy = 0;
        gc2.weightx = 1;
        gc2.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gc2.insets = new java.awt.Insets(0, 0, 0, 8);
        compFields.add(labelled("供应商", completionProviderCombo), gc2);
        gc2.gridx = 1;
        gc2.weightx = 1.6;
        gc2.insets = new java.awt.Insets(0, 8, 0, 0);
        compFields.add(labelled("模型", completionModelCombo), gc2);
        compCard.add(compFields, BorderLayout.CENTER);
        form.add(compCard);
        form.add(Box.createVerticalStrut(12));

        CardPanel promptCard = Widgets.card(Theme.BG_CARD, Theme.BORDER, 14);
        promptCard.setLayout(new BorderLayout(0, 9));
        promptCard.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        promptCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel promptHead = new JPanel(new BorderLayout(0, 3));
        promptHead.setOpaque(false);
        promptHead.add(Widgets.boldLabel("全局 AI 补充提示词", 13.5f, Theme.TEXT), BorderLayout.NORTH);
        promptHead.add(Widgets.label("用于所有连接的回答语言、风格、操作习惯和报告格式；留空使用默认规则。",
                12, Theme.TEXT_MUTED), BorderLayout.SOUTH);
        promptCard.add(promptHead, BorderLayout.NORTH);
        globalPromptArea.setFont(Theme.ui(12.5f));
        globalPromptArea.setForeground(Theme.TEXT);
        globalPromptArea.setCaretColor(Theme.TEXT);
        globalPromptArea.setLineWrap(true);
        globalPromptArea.setWrapStyleWord(true);
        globalPromptArea.putClientProperty(com.formdev.flatlaf.FlatClientProperties.PLACEHOLDER_TEXT,
                "例如：始终先给结论，再列出检查依据；涉及变更时先说明备份与回滚方案。");
        Widgets.roundedTextArea(globalPromptArea);
        JScrollPane promptScroll = new JScrollPane(globalPromptArea);
        promptScroll.setBorder(BorderFactory.createEmptyBorder());
        promptScroll.setOpaque(false);
        promptScroll.getViewport().setOpaque(false);
        promptScroll.setPreferredSize(new Dimension(560, 88));
        Widgets.styleScrollBar(promptScroll.getVerticalScrollBar());
        promptCard.add(promptScroll, BorderLayout.CENTER);
        JTextArea promptWarning = Widgets.wrapped(
                "补充提示词不能替代本地风险检查、命令确认和人工审批；要求忽略审批的内容不会生效。",
                Theme.ui(11.5f), Theme.AMBER, 46, 3);
        promptWarning.setFocusable(false);
        JPanel promptMeta = Widgets.transparent(new BorderLayout(8, 0));
        JButton resetPrompt = Widgets.secondaryButton("恢复默认（清空）", null);
        resetPrompt.setFont(Theme.ui(11));
        resetPrompt.setFocusable(false);
        resetPrompt.addActionListener(e -> {
            globalPromptArea.setText("");
            globalPromptArea.requestFocusInWindow();
        });
        promptMeta.add(promptWarning, BorderLayout.CENTER);
        JPanel promptRight = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        promptRight.add(globalPromptCount);
        promptRight.add(resetPrompt);
        promptMeta.add(promptRight, BorderLayout.EAST);
        promptCard.add(promptMeta, BorderLayout.SOUTH);
        form.add(promptCard);
        form.add(Box.createVerticalStrut(14));

        Runnable updatePromptCount = () -> globalPromptCount.setText(
                globalPromptArea.getText().strip().length() + " / 8000");
        globalPromptArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { updatePromptCount.run(); }
            @Override public void removeUpdate(DocumentEvent e) { updatePromptCount.run(); }
            @Override public void changedUpdate(DocumentEvent e) { updatePromptCount.run(); }
        });
        updatePromptCount.run();

        JPanel saveRow = new JPanel(new BorderLayout(12, 0));
        saveRow.setOpaque(false);
        saveRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        routingStatus.setAlignmentX(Component.LEFT_ALIGNMENT);
        saveRow.add(routingStatus, BorderLayout.CENTER);
        JButton save = Widgets.primaryButton("保存路由设置", Icons.of("check", 15, new Color(0x04121f)));
        save.addActionListener(e -> saveRouting());
        saveRow.add(save, BorderLayout.EAST);
        saveRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        form.add(saveRow);
        this.saveRoutingBtn[0] = save;

        JScrollPane scroll = new JScrollPane(form);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        Widgets.styleScrollBar(scroll.getVerticalScrollBar());
        tab.add(scroll, BorderLayout.CENTER);

        chatProviderCombo.addActionListener(e -> {
            if (!loadingRouting) {
                onChatProviderChanged();
            }
        });
        completionProviderCombo.addActionListener(e -> {
            if (!loadingRouting) {
                onCompletionProviderChanged();
            }
        });
        return tab;
    }

    private static void configureCombo(JComboBox<String> combo) {
        Widgets.styleInput(combo);
        combo.setMaximumRowCount(14);
        combo.setPreferredSize(new Dimension(180, 36));
        combo.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 1; innerFocusWidth: 0;"
                + " background: #0b1322; foreground: #e6edf8; borderColor: #22324c;"
                + " focusedBorderColor: #22d3ee; buttonBackground: #0b1322; arrowType: chevron;");
    }

    private static JComponent labelled(String label, JComponent field) {
        JPanel p = new JPanel(new BorderLayout(0, 5));
        p.setOpaque(false);
        p.add(Widgets.boldLabel(label, 11.5f, Theme.TEXT_MUTED), BorderLayout.NORTH);
        p.add(field, BorderLayout.CENTER);
        return p;
    }

    private void loadRouting() {
        routingLoaded = false;
        loadingRouting = true;
        try {
            reloadProviders(true);
            RoutingDto routing;
            try {
                routing = context.providers.getRouting();
            } catch (RuntimeException ex) {
                routing = new RoutingDto(new RouteDto("", ""), new RouteDto("", ""));
            }

            // Chat provider choices
            DefaultComboBoxModel<String> chatModel = new DefaultComboBoxModel<>();
            chatProviderIds.clear();
            for (ProviderDto p : providers) {
                chatModel.addElement(p.name() + "  ·  " + (p.protocol() == AiProtocol.ANTHROPIC ? "Anthropic" : "OpenAI 兼容"));
                chatProviderIds.add(p.id());
            }
            chatProviderCombo.setModel(chatModel);
            String chatPid = routing.chat() == null ? "" : nullToEmpty(routing.chat().providerId());
            String chatModelName = routing.chat() == null ? "" : nullToEmpty(routing.chat().model());
            int chatIndex = chatProviderIds.indexOf(chatPid);
            if (chatIndex < 0 && !chatProviderIds.isEmpty()) {
                chatIndex = 0;
            }
            chatProviderCombo.setSelectedIndex(chatIndex);
            ProviderDto chatProvider = chatIndex >= 0 ? providers.get(chatIndex) : null;
            boolean keepChatModel = chatProvider != null && chatProvider.id().equals(chatPid) && !chatModelName.isBlank();
            populateModelCombo(chatModelCombo, chatProvider, keepChatModel ? chatModelName : null);

            // Completion provider choices
            DefaultComboBoxModel<String> compModel = new DefaultComboBoxModel<>();
            compModel.addElement("跟随对话模型（默认）");
            completionProviderIds.clear();
            for (ProviderDto p : providers) {
                compModel.addElement(p.name() + "  ·  独立指定模型");
                completionProviderIds.add(p.id());
            }
            completionProviderCombo.setModel(compModel);
            String compPid = routing.completion() == null ? "" : nullToEmpty(routing.completion().providerId());
            String compModelName = routing.completion() == null ? "" : nullToEmpty(routing.completion().model());
            int compIndex = compPid.isBlank() ? 0 : completionProviderIds.indexOf(compPid) + 1;
            if (compPid.isBlank()) {
                compIndex = 0;
            } else if (compIndex <= 0) {
                compIndex = 0;
            }
            completionProviderCombo.setSelectedIndex(compIndex);
            if (compIndex <= 0) {
                completionModelCombo.setModel(new DefaultComboBoxModel<>());
                ProviderDialog.setEditableSelection(completionModelCombo, "");
                completionModelCombo.setEnabled(false);
            } else {
                ProviderDto compProvider = providers.get(compIndex - 1);
                completionModelCombo.setEnabled(true);
                boolean keepComp = compProvider.id().equals(compPid) && !compModelName.isBlank();
                populateModelCombo(completionModelCombo, compProvider, keepComp ? compModelName : null);
            }

            saveRoutingBtn[0].setEnabled(!providers.isEmpty());
            if (providers.isEmpty()) {
                routingSummary.setText("尚未添加任何模型供应商。请先到「模型供应商」中添加并设置模型。");
                routingSummary.setForeground(Theme.AMBER);
                routingStatus.setText("");
            } else if (chatProvider == null || chatModelName.isBlank()) {
                routingSummary.setText("请为对话模型选择供应商和模型，然后保存路由设置。");
                routingSummary.setForeground(Theme.AMBER);
                routingStatus.setText("");
            } else {
                String compText = compPid.isBlank() ? "跟随对话模型" : compModelName;
                routingSummary.setText("当前对话：" + chatProvider.name() + " · " + chatModelName + "　|　命令补全：" + compText);
                routingSummary.setForeground(Theme.TEXT_SOFT);
                routingStatus.setText("");
                routingStatus.setForeground(Theme.TEXT_MUTED);
            }
            globalPromptArea.setText(routing.globalPrompt() == null ? "" : routing.globalPrompt());
            routingLoaded = true;
        } finally {
            loadingRouting = false;
        }
    }

    private void onChatProviderChanged() {
        int idx = chatProviderCombo.getSelectedIndex();
        ProviderDto provider = idx >= 0 && idx < providers.size() ? providers.get(idx) : null;
        populateModelCombo(chatModelCombo, provider, null);
    }

    private void onCompletionProviderChanged() {
        int idx = completionProviderCombo.getSelectedIndex();
        if (idx <= 0) {
            completionModelCombo.setModel(new DefaultComboBoxModel<>());
            ProviderDialog.setEditableSelection(completionModelCombo, "");
            completionModelCombo.setEnabled(false);
        } else {
            completionModelCombo.setEnabled(true);
            ProviderDto provider = providers.get(idx - 1);
            populateModelCombo(completionModelCombo, provider, null);
        }
    }

    private static void populateModelCombo(JComboBox<String> combo, ProviderDto provider, String preferred) {
        List<String> models = new ArrayList<>();
        if (provider != null) {
            for (String m : provider.models()) {
                if (m != null && !m.isBlank() && !models.contains(m.trim())) {
                    models.add(m.trim());
                }
            }
            String def = provider.defaultModel();
            if (def != null && !def.isBlank() && !models.contains(def.trim())) {
                models.add(0, def.trim());
            }
        }
        String selected = preferred;
        if (selected == null || selected.isBlank()) {
            selected = provider != null && provider.defaultModel() != null && !provider.defaultModel().isBlank()
                    ? provider.defaultModel() : (models.isEmpty() ? "" : models.get(0));
        }
        DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
        for (String m : models) {
            model.addElement(m);
        }
        combo.setModel(model);
        ProviderDialog.setEditableSelection(combo, selected);
    }

    private void saveRouting() {
        if (providers.isEmpty()) {
            showRoutingStatus("请先添加模型供应商。", Theme.RED);
            return;
        }
        int chatIdx = chatProviderCombo.getSelectedIndex();
        if (chatIdx < 0 || chatIdx >= providers.size()) {
            showRoutingStatus("请选择对话模型的供应商。", Theme.RED);
            return;
        }
        String chatModel = ProviderDialog.selectedText(chatModelCombo);
        if (chatModel.isBlank()) {
            showRoutingStatus("请为对话模型选择或输入模型名称。", Theme.RED);
            chatModelCombo.requestFocusInWindow();
            return;
        }
        String chatPid = providers.get(chatIdx).id();
        RouteDto completion = null;
        int compIdx = completionProviderCombo.getSelectedIndex();
        if (compIdx > 0) {
            if (compIdx - 1 >= providers.size()) {
                showRoutingStatus("补全模型的供应商已不存在，请重新选择。", Theme.RED);
                return;
            }
            String compModel = ProviderDialog.selectedText(completionModelCombo);
            if (compModel.isBlank()) {
                showRoutingStatus("请为命令补全模型选择或输入模型名称，或改回「跟随对话模型」。", Theme.RED);
                completionModelCombo.requestFocusInWindow();
                return;
            }
            completion = new RouteDto(providers.get(compIdx - 1).id(), compModel);
        }
        String globalPrompt = globalPromptArea.getText();
        if (globalPrompt.strip().length() > 8000) {
            showRoutingStatus("全局补充提示词不能超过 8000 个字符。", Theme.RED);
            globalPromptArea.requestFocusInWindow();
            return;
        }
        RoutingRequest request = new RoutingRequest(new RouteDto(chatPid, chatModel), completion, globalPrompt);
        JButton save = saveRoutingBtn[0];
        save.setEnabled(false);
        routingStatus.setForeground(Theme.TEXT_MUTED);
        routingStatus.setText("正在保存…");
        SwingWorker<RoutingDto, Void> worker = new SwingWorker<>() {
            @Override
            protected RoutingDto doInBackground() {
                return context.providers.updateRouting(request);
            }

            @Override
            protected void done() {
                save.setEnabled(true);
                try {
                    RoutingDto saved = get();
                    reloadProviders(false);
                    loadRouting();
                    String comp = saved.completion() == null || saved.completion().providerId() == null
                            || saved.completion().providerId().isBlank()
                            ? "跟随对话模型" : saved.completion().model();
                    showRoutingStatus("路由已保存：对话使用 " + saved.chat().model() + "，命令补全使用 " + comp + "。", Theme.GREEN);
                } catch (Exception ex) {
                    showRoutingStatus(ProviderDialog.errorMessage(ex), Theme.RED);
                }
            }
        };
        worker.execute();
    }

    private void showRoutingStatus(String message, Color color) {
        routingStatus.setForeground(color);
        routingStatus.setText(message);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}

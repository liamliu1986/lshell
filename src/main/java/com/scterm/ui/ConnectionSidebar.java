package com.scterm.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.scterm.dto.ConnectionDtos.ConnectionDto;
import com.scterm.dto.ProviderDtos.ProviderDto;
import com.scterm.dto.ProviderDtos.RoutingDto;
import com.scterm.service.ConnectionService;
import com.scterm.ui.Widgets.CardPanel;
import com.scterm.update.UpdateSupport;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Left sidebar: brand, search, connection profiles and the AI status card.
 */
public class ConnectionSidebar extends JPanel {

    private static final Color SIDEBAR_BG = Theme.BG_SIDEBAR;

    private final AppContext context;
    private final JTextField searchField;
    private final ScrollableColumn listColumn = new ScrollableColumn();
    private final JLabel countLabel;
    private final JLabel aiStatusLabel;
    private final JLabel aiDot = new JLabel("●");

    private final List<ConnectionDto> all = new ArrayList<>();
    private final List<String> folders = new ArrayList<>();
    private final FolderExpansion folderExpansion = new FolderExpansion();
    private String activeConnectionId;

    private Runnable onNewConnection = () -> {
    };
    private Runnable onImport = () -> {
    };
    private Runnable onExport = () -> {
    };
    private Runnable onOpenSettings = () -> {
    };
    private Runnable onOpenAudit = () -> {
    };
    private Runnable onOpenLicense = () -> {
    };
    private Runnable onCheckUpdates = () -> {
    };
    private Consumer<String> onCreateFolder = parent -> {
    };
    private BiConsumer<String, String> onRenameFolder = (path, name) -> {
    };
    private Consumer<String> onDeleteFolder = path -> {
    };
    private Consumer<ConnectionDto> onConnect = c -> {
    };
    private Consumer<ConnectionDto> onEdit = c -> {
    };
    private Consumer<ConnectionDto> onDelete = c -> {
    };

    public ConnectionSidebar(AppContext context) {
        super(new BorderLayout());
        this.context = context;
        setBackground(SIDEBAR_BG);
        setOpaque(true);
        setPreferredSize(new Dimension(278, 600));
        setMinimumSize(new Dimension(278, 200));
        setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.BORDER));

        // ---- Header: brand + settings ----
        JPanel header = Widgets.transparent(new BorderLayout());
        header.setBorder(BorderFactory.createEmptyBorder(14, 14, 10, 10));
        JPanel brand = new JPanel();
        brand.setOpaque(false);
        brand.setLayout(new BoxLayout(brand, BoxLayout.X_AXIS));
        Widgets.BrandMark mark = new Widgets.BrandMark(34);
        mark.setAlignmentY(Component.CENTER_ALIGNMENT);
        brand.add(mark);
        brand.add(Box.createHorizontalStrut(10));
        JPanel brandText = Widgets.transparent(new BorderLayout(0, 1));
        JLabel name = Widgets.boldLabel("SCterm", 16, Theme.TEXT);
        JLabel tag = Widgets.label("SSH 智能工作台", 10.5f, Theme.TEXT_FAINT);
        brandText.add(name, BorderLayout.NORTH);
        brandText.add(tag, BorderLayout.SOUTH);
        brandText.setAlignmentY(Component.CENTER_ALIGNMENT);
        brand.add(brandText);
        header.add(brand, BorderLayout.WEST);

        JButton audit = sidebarIconButton("shield", "命令审计日志");
        audit.addActionListener(e -> onOpenAudit.run());
        JButton checkUpdates = sidebarIconButton("refresh", "检查更新");
        checkUpdates.addActionListener(e -> onCheckUpdates.run());
        JButton settings = sidebarIconButton("settings", "模型与路由设置");
        settings.addActionListener(e -> onOpenSettings.run());
        JPanel settingsWrap = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 2, 2));
        settingsWrap.add(audit);
        settingsWrap.add(checkUpdates);
        settingsWrap.add(settings);
        header.add(settingsWrap, BorderLayout.EAST);
        JPanel north = Widgets.transparent(new BorderLayout());
        north.add(header, BorderLayout.NORTH);
        add(north, BorderLayout.NORTH);

        // ---- Top section: search + actions + list title ----
        JPanel top = Widgets.transparent(new BorderLayout());

        JPanel searchWrap = Widgets.transparent(new BorderLayout());
        searchWrap.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
        searchField = Widgets.textField("搜索连接…");
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON,
                Icons.of("search", 15, Theme.TEXT_FAINT));
        searchField.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 1; innerFocusWidth: 0;"
                + " background: #0d1729; foreground: #e6edf8; borderColor: #1c2c45;"
                + " focusedBorderColor: #22d3ee; margin: 7, 10, 7, 10;");
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                rebuild();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                rebuild();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                rebuild();
            }
        });
        searchWrap.add(searchField, BorderLayout.CENTER);
        top.add(searchWrap, BorderLayout.NORTH);

        JPanel actionsWrap = Widgets.transparent(new BorderLayout(8, 0));
        actionsWrap.setBorder(BorderFactory.createEmptyBorder(10, 12, 0, 12));
        JButton newBtn = Widgets.primaryButton("新建连接", Icons.of("plus", 14, new Color(0x04121f)));
        newBtn.setPreferredSize(new Dimension(100, 36));
        newBtn.addActionListener(e -> onNewConnection.run());
        actionsWrap.add(newBtn, BorderLayout.CENTER);

        JButton folderBtn = new JButton(Icons.of("folder", 16, Theme.TEXT_SOFT));
        folderBtn.setToolTipText("新建目录（支持多级，如：生产环境/电商）");
        folderBtn.setFocusable(false);
        folderBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        folderBtn.setPreferredSize(new Dimension(36, 36));
        folderBtn.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #13203a; borderColor: #2b3d5a; hoverBackground: #1a2c4c; pressedBackground: #0f1a2f;"
                + " margin: 0, 0, 0, 0;");
        folderBtn.addActionListener(e -> onCreateFolder.accept(""));

        JButton importBtn = new JButton(Icons.of("download", 16, Theme.TEXT_SOFT));
        importBtn.setToolTipText("从 Smartchat Term 导出文件导入连接");
        importBtn.setFocusable(false);
        importBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        importBtn.setPreferredSize(new Dimension(36, 36));
        importBtn.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #13203a; borderColor: #2b3d5a; hoverBackground: #1a2c4c; pressedBackground: #0f1a2f;"
                + " margin: 0, 0, 0, 0;");
        importBtn.addActionListener(e -> onImport.run());

        JButton exportBtn = new JButton(Icons.of("upload", 16, Theme.TEXT_SOFT));
        exportBtn.setToolTipText("导出连接（生成 Smartchat Term 导出文件）");
        exportBtn.setFocusable(false);
        exportBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        exportBtn.setPreferredSize(new Dimension(36, 36));
        exportBtn.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #13203a; borderColor: #2b3d5a; hoverBackground: #1a2c4c; pressedBackground: #0f1a2f;"
                + " margin: 0, 0, 0, 0;");
        exportBtn.addActionListener(e -> onExport.run());

        JPanel eastActions = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        eastActions.add(folderBtn);
        eastActions.add(importBtn);
        eastActions.add(exportBtn);
        actionsWrap.add(eastActions, BorderLayout.EAST);
        top.add(actionsWrap, BorderLayout.CENTER);

        JPanel sectionRow = Widgets.transparent(new BorderLayout());
        sectionRow.setBorder(BorderFactory.createEmptyBorder(16, 16, 6, 14));
        JLabel section = Widgets.boldLabel("我的连接", 11.5f, Theme.TEXT_MUTED);
        sectionRow.add(section, BorderLayout.WEST);
        countLabel = new JLabel("0", SwingConstants.CENTER);
        countLabel.setFont(Theme.uiBold(11));
        countLabel.setForeground(new Color(0x9db0ca));
        countLabel.setBorder(BorderFactory.createEmptyBorder(1, 8, 1, 8));
        JPanel countWrap = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        countWrap.add(countLabel);
        sectionRow.add(countWrap, BorderLayout.EAST);
        top.add(sectionRow, BorderLayout.SOUTH);

        north.add(top, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        // ---- Center: scrollable list ----
        listColumn.setBorder(BorderFactory.createEmptyBorder(2, 12, 8, 12));
        JScrollPane scroll = Widgets.scroll(listColumn);
        scroll.setOpaque(false);
        add(scroll, BorderLayout.CENTER);

        // ---- Footer: AI status card ----
        JPanel footerWrap = Widgets.transparent(new BorderLayout());
        footerWrap.setBorder(BorderFactory.createEmptyBorder(8, 12, 12, 12));

        CardPanel aiCard = Widgets.card(new Color(0x0c1628), new Color(0x1d2f4b), 14);
        aiCard.setLayout(new BorderLayout(9, 0));
        aiCard.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        Widgets.onClick(aiCard, () -> onOpenSettings.run());
        aiCard.setToolTipText("打开模型与路由设置");

        JComponent sparkTile = Widgets.iconTile(Icons.of("sparkles", 17, Theme.INDIGO),
                Theme.alpha(Theme.INDIGO, 28), 32);
        aiCard.add(sparkTile, BorderLayout.WEST);

        JPanel aiTexts = Widgets.transparent(new BorderLayout(0, 2));
        JPanel aiTitleRow = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 4, 0));
        aiDot.setFont(Theme.ui(9));
        aiDot.setForeground(Theme.AMBER);
        aiTitleRow.add(aiDot);
        aiTitleRow.add(Widgets.boldLabel("AI 智能助手", 12, Theme.TEXT));
        aiTexts.add(aiTitleRow, BorderLayout.NORTH);
        aiStatusLabel = Widgets.label("尚未配置模型", 11, Theme.TEXT_MUTED);
        aiTexts.add(aiStatusLabel, BorderLayout.CENTER);
        aiCard.add(aiTexts, BorderLayout.CENTER);

        JButton configure = Widgets.linkButton("配置", Theme.ACCENT);
        configure.addActionListener(e -> onOpenSettings.run());
        aiCard.add(configure, BorderLayout.EAST);

        footerWrap.add(aiCard, BorderLayout.CENTER);

        JPanel metaRow = Widgets.transparent(new BorderLayout());
        JButton licenseLink = Widgets.linkButton("开源许可", Theme.TEXT_MUTED);
        licenseLink.setToolTipText("查看 MITNC-1.0 开源许可与第三方组件声明");
        licenseLink.addActionListener(e -> onOpenLicense.run());
        metaRow.add(licenseLink, BorderLayout.WEST);
        JLabel versionLabel = Widgets.label("v" + UpdateSupport.CURRENT_VERSION, 11, Theme.TEXT_FAINT);
        metaRow.add(versionLabel, BorderLayout.EAST);
        footerWrap.add(metaRow, BorderLayout.SOUTH);
        add(footerWrap, BorderLayout.SOUTH);

        refresh();
    }

    private JButton sidebarIconButton(String iconName, String tooltip) {
        JButton b = Widgets.iconButton(Icons.of(iconName, 17, Theme.TEXT_MUTED), tooltip);
        b.putClientProperty(Widgets.STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0a101d; hoverBackground: #15223a; pressedBackground: #101b30; margin: 0, 0, 0, 0;");
        return b;
    }

    public void setOnNewConnection(Runnable callback) {
        this.onNewConnection = callback == null ? () -> {
        } : callback;
    }

    public void setOnImport(Runnable callback) {
        this.onImport = callback == null ? () -> {
        } : callback;
    }

    public void setOnExport(Runnable callback) {
        this.onExport = callback == null ? () -> {
        } : callback;
    }

    public void setOnOpenLicense(Runnable callback) {
        this.onOpenLicense = callback == null ? () -> {
        } : callback;
    }

    public void setOnOpenSettings(Runnable callback) {
        this.onOpenSettings = callback == null ? () -> {
        } : callback;
    }

    public void setOnOpenAudit(Runnable callback) {
        this.onOpenAudit = callback == null ? () -> {
        } : callback;
    }

    public void setOnCheckUpdates(Runnable callback) {
        this.onCheckUpdates = callback == null ? () -> {
        } : callback;
    }

    public void setOnCreateFolder(Consumer<String> callback) {
        this.onCreateFolder = callback == null ? parent -> {
        } : callback;
    }

    public void setOnRenameFolder(BiConsumer<String, String> callback) {
        this.onRenameFolder = callback == null ? (path, name) -> {
        } : callback;
    }

    public void setOnDeleteFolder(Consumer<String> callback) {
        this.onDeleteFolder = callback == null ? path -> {
        } : callback;
    }

    public void setOnConnect(Consumer<ConnectionDto> callback) {
        this.onConnect = callback == null ? c -> {
        } : callback;
    }

    public void setOnEdit(Consumer<ConnectionDto> callback) {
        this.onEdit = callback == null ? c -> {
        } : callback;
    }

    public void setOnDelete(Consumer<ConnectionDto> callback) {
        this.onDelete = callback == null ? c -> {
        } : callback;
    }

    /** Reloads connections and AI status from the workspace store. */
    public void refresh() {
        all.clear();
        folders.clear();
        try {
            all.addAll(context.connections.list());
            folders.addAll(context.connections.listFolders());
        } catch (RuntimeException ex) {
            all.clear();
            folders.clear();
        }
        // Drop an active highlight if that connection no longer exists.
        if (activeConnectionId != null && all.stream().noneMatch(c -> c.id().equals(activeConnectionId))) {
            activeConnectionId = null;
        }
        rebuild();
        refreshAiStatus();
    }

    /** Makes a saved connection or newly created folder visible on the next refresh. */
    public void revealFolder(String path) {
        folderExpansion.reveal(path);
    }

    public void refreshAiStatus() {
        try {
            RoutingDto routing = context.providers.getRouting();
            String providerId = routing.chat() == null ? "" : routing.chat().providerId();
            String model = routing.chat() == null ? "" : routing.chat().model();
            if (providerId == null || providerId.isBlank() || model == null || model.isBlank()) {
                aiStatusLabel.setText("尚未配置对话模型");
                aiStatusLabel.setForeground(Theme.TEXT_MUTED);
                aiStatusLabel.setToolTipText("打开设置，添加供应商并选择对话模型");
                aiDot.setForeground(Theme.AMBER);
                return;
            }
            String providerName = context.providers.list().stream()
                    .filter(p -> p.id().equals(providerId))
                    .map(ProviderDto::name)
                    .findFirst()
                    .orElse("未知供应商");
            String text = providerName + " · " + model;
            aiStatusLabel.setText(Widgets.ellipsis(text, Theme.ui(11), 125));
            aiStatusLabel.setToolTipText(text);
            aiStatusLabel.setForeground(Theme.TEXT_SOFT);
            aiDot.setForeground(Theme.GREEN);
        } catch (RuntimeException ex) {
            aiStatusLabel.setText("读取模型配置失败");
            aiStatusLabel.setForeground(Theme.RED);
            aiDot.setForeground(Theme.RED);
        }
    }

    public void setActiveConnectionId(String connectionId) {
        if (connectionId == null ? activeConnectionId == null : connectionId.equals(activeConnectionId)) {
            return;
        }
        activeConnectionId = connectionId;
        rebuild();
    }

    private void rebuild() {
        String query = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        Map<String, List<String>> childFolders = new HashMap<>();
        for (String path : folders) {
            childFolders.computeIfAbsent(parentOf(path), k -> new ArrayList<>()).add(path);
        }
        for (List<String> children : childFolders.values()) {
            children.sort(String.CASE_INSENSITIVE_ORDER);
        }
        Map<String, List<ConnectionDto>> directConnections = new HashMap<>();
        for (ConnectionDto c : all) {
            directConnections.computeIfAbsent(folderPathOf(c), k -> new ArrayList<>()).add(c);
        }
        int matchedCount = 0;
        if (query.isEmpty()) {
            matchedCount = all.size();
        } else {
            for (ConnectionDto c : all) {
                if (matches(c, query) || folderAncestorMatches(folderPathOf(c), query)) {
                    matchedCount++;
                }
            }
        }
        countLabel.setText(String.valueOf(matchedCount));
        listColumn.removeAll();
        int[] rendered = {0};
        if (all.isEmpty() && folders.isEmpty()) {
            listColumn.add(buildEmptyState("server", Theme.ACCENT, "还没有连接",
                    "点击「新建连接」添加服务器，或从 Smartchat Term 导出文件一键导入。"));
        } else {
            renderTree("", 0, query, childFolders, directConnections, rendered);
            if (!query.isEmpty() && rendered[0] == 0) {
                listColumn.add(buildEmptyState("search", Theme.TEXT_MUTED, "未找到匹配的连接",
                        "换个关键词试试，支持按名称、主机、用户名和目录搜索。"));
            }
        }
        listColumn.add(Box.createVerticalGlue());
        listColumn.revalidate();
        listColumn.repaint();
    }

    private void renderTree(String parentPath, int depth, String query, Map<String, List<String>> childFolders,
                            Map<String, List<ConnectionDto>> directConnections, int[] rendered) {
        for (String child : childFolders.getOrDefault(parentPath, List.of())) {
            if (!query.isEmpty() && !subtreeHasMatch(child, query, childFolders, directConnections)) {
                continue;
            }
            boolean expanded = folderExpansion.isExpanded(child, !query.isEmpty());
            listColumn.add(buildFolderRow(child, depth, expanded,
                    countConnections(child, childFolders, directConnections), query.isEmpty()));
            rendered[0]++;
            listColumn.add(Box.createVerticalStrut(5));
            if (expanded) {
                renderTree(child, depth + 1, query, childFolders, directConnections, rendered);
            }
        }
        boolean includeAll = query.isEmpty() || (!parentPath.isEmpty() && folderAncestorMatches(parentPath, query));
        for (ConnectionDto c : directConnections.getOrDefault(parentPath, List.of())) {
            if (!includeAll && !matches(c, query)) {
                continue;
            }
            listColumn.add(buildItem(c, depth));
            rendered[0]++;
            listColumn.add(Box.createVerticalStrut(6));
        }
    }

    private boolean subtreeHasMatch(String folderPath, String query, Map<String, List<String>> childFolders,
                                    Map<String, List<ConnectionDto>> directConnections) {
        if (folderAncestorMatches(folderPath, query)) {
            return true;
        }
        for (ConnectionDto c : directConnections.getOrDefault(folderPath, List.of())) {
            if (matches(c, query)) {
                return true;
            }
        }
        for (String child : childFolders.getOrDefault(folderPath, List.of())) {
            if (subtreeHasMatch(child, query, childFolders, directConnections)) {
                return true;
            }
        }
        return false;
    }

    private int countConnections(String folderPath, Map<String, List<String>> childFolders,
                                 Map<String, List<ConnectionDto>> directConnections) {
        int count = directConnections.getOrDefault(folderPath, List.of()).size();
        for (String child : childFolders.getOrDefault(folderPath, List.of())) {
            count += countConnections(child, childFolders, directConnections);
        }
        return count;
    }

    private static boolean folderAncestorMatches(String path, String query) {
        if (path == null || path.isEmpty() || query == null || query.isEmpty()) {
            return false;
        }
        for (String segment : path.split("/")) {
            if (segment.toLowerCase(Locale.ROOT).contains(query)) {
                return true;
            }
        }
        return false;
    }

    private static String leafName(String path) {
        int idx = path.lastIndexOf('/');
        return idx >= 0 ? path.substring(idx + 1) : path;
    }

    private static String parentOf(String path) {
        int idx = path.lastIndexOf('/');
        return idx >= 0 ? path.substring(0, idx) : "";
    }

    private static String folderPathOf(ConnectionDto c) {
        String group = c.group();
        if (group == null || group.isBlank() || ConnectionService.ROOT_GROUP.equals(group.trim())) {
            return "";
        }
        try {
            return ConnectionService.normalizeFolderPath(group);
        } catch (RuntimeException ex) {
            return "";
        }
    }
    private boolean matches(ConnectionDto c, String query) {
        return contains(c.name(), query) || contains(c.host(), query) || contains(c.username(), query)
                || contains(c.group(), query) || contains(c.description(), query);
    }

    private static boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }

    private JComponent buildEmptyState(String iconName, Color accent, String title, String desc) {
        JPanel panel = Widgets.transparent(null);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(32, 14, 0, 14));

        JComponent tile = Widgets.iconTile(Icons.of(iconName, 20, accent), Theme.alpha(accent, 24), 42);
        tile.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(tile);
        panel.add(Box.createVerticalStrut(12));
        JLabel t = Widgets.boldLabel(title, 13, Theme.TEXT_SOFT);
        t.setAlignmentX(Component.CENTER_ALIGNMENT);
        panel.add(t);
        panel.add(Box.createVerticalStrut(6));
        JLabel d = new JLabel("<html><div style='text-align:center; width:190px;'>" + escapeHtml(desc) + "</div></html>");
        d.setFont(Theme.ui(12));
        d.setForeground(Theme.TEXT_FAINT);
        d.setAlignmentX(Component.CENTER_ALIGNMENT);
        d.setHorizontalAlignment(SwingConstants.CENTER);
        panel.add(d);
        Dimension pref = panel.getPreferredSize();
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height + 40));
        return panel;
    }

    private JComponent buildFolderRow(String path, int depth, boolean expanded, int count, boolean canToggle) {
        String leaf = leafName(path);
        Color baseBg = new Color(0x0c1628);
        Color baseBorder = new Color(0x1a2a44);
        CardPanel row = Widgets.card(baseBg, baseBorder, 11);
        row.setLayout(new BorderLayout(6, 0));
        row.setBorder(BorderFactory.createEmptyBorder(6, 8 + depth * 14, 6, 4));
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        JPanel left = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 3, 0));
        left.add(new JLabel(Icons.of(expanded ? "chevron-down" : "chevron-right", 12, Theme.TEXT_MUTED)));
        left.add(new JLabel(Icons.of("folder", 14, new Color(0x7dd3fc))));
        int nameWidth = Math.max(64, 112 - depth * 12);
        JLabel nameLabel = Widgets.boldLabel(Widgets.ellipsis(leaf, Theme.uiBold(12.5f), nameWidth), 12.5f, Theme.TEXT_SOFT);
        nameLabel.setToolTipText(path);
        left.add(nameLabel);
        row.add(left, BorderLayout.CENTER);

        JPanel actions = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        JLabel folderCount = Widgets.label(String.valueOf(count), 10.5f, Theme.TEXT_FAINT);
        folderCount.setPreferredSize(new Dimension(18, 20));
        folderCount.setHorizontalAlignment(SwingConstants.CENTER);
        actions.add(folderCount);
        JButton rename = miniIconButton("edit", "重命名目录", Theme.TEXT_MUTED);
        rename.addActionListener(e -> onRenameFolder.accept(path, leaf));
        JButton delete = miniIconButton("trash", "删除目录", new Color(0xc0848c));
        delete.addActionListener(e -> onDeleteFolder.accept(path));
        actions.add(rename);
        actions.add(delete);
        row.add(actions, BorderLayout.EAST);
        row.setToolTipText(canToggle
                ? "点击展开/折叠目录 " + path
                : "搜索时自动展开匹配目录；清空搜索后可手动折叠");
        // Match CardPanel's default alignment so BoxLayout stretches folder rows to the sidebar width.
        row.setAlignmentX(Component.CENTER_ALIGNMENT);

        MouseAdapter folderMouse = new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                row.setColors(Theme.BG_CARD_HOVER, Theme.BORDER_STRONG);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (!row.contains(SwingUtilities.convertPoint((Component) e.getSource(), e.getPoint(), row))) {
                    row.setColors(baseBg, baseBorder);
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && canToggle) {
                    folderExpansion.toggle(path);
                    rebuild();
                }
            }
        };
        row.addMouseListener(folderMouse);
        installCardMouseHandler(left, folderMouse);
        return row;
    }

    private JComponent buildItem(ConnectionDto c, int depth) {
        boolean active = c.id().equals(activeConnectionId);
        CardPanel card = Widgets.card(active ? Theme.BG_CARD_HOVER : Theme.BG_CARD,
                active ? Theme.BORDER_STRONG : Theme.BORDER, 13);
        card.setLayout(new BorderLayout(9, 0));
        card.setBorder(BorderFactory.createEmptyBorder(9, 9 + depth * 14, 9, 6));
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        JComponent tile = Widgets.iconTile(Icons.of("server", 16, active ? Theme.ACCENT_BRIGHT : Theme.ACCENT),
                Theme.alpha(Theme.ACCENT, active ? 34 : 22), 34);
        card.add(tile, BorderLayout.WEST);

        JPanel texts = Widgets.transparent(new BorderLayout(0, 3));
        JPanel nameRow = Widgets.transparent(new BorderLayout(5, 0));
        String name = c.name() == null ? "" : c.name();
        int nameWidth = Math.max(64, 108 - depth * 12);
        JLabel nameLabel = Widgets.boldLabel(Widgets.ellipsis(name, Theme.uiBold(13), nameWidth), 13, Theme.TEXT);
        nameLabel.setToolTipText(name);
        nameRow.add(nameLabel, BorderLayout.CENTER);
        String group = c.group();
        if (depth == 0 && group != null && !group.isBlank() && !ConnectionService.ROOT_GROUP.equals(group)) {
            String shortGroup = group.length() > 7 ? group.substring(0, 6) + "…" : group;
            JLabel badge = Widgets.badge(shortGroup, new Color(0xa5b4fc), new Color(0x1c2450));
            nameRow.add(badge, BorderLayout.EAST);
        }
        texts.add(nameRow, BorderLayout.NORTH);

        String target = c.username() + "@" + c.host() + ":" + c.port();
        int hostWidth = Math.max(84, 126 - depth * 12);
        JLabel hostLabel = Widgets.monoLabel(Widgets.ellipsis(target, Theme.mono(11), hostWidth), 11, Theme.TEXT_MUTED);
        hostLabel.setToolTipText(target);
        texts.add(hostLabel, BorderLayout.CENTER);
        card.add(texts, BorderLayout.CENTER);

        JPanel actions = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        JButton edit = miniIconButton("edit", "编辑连接", Theme.TEXT_MUTED);
        edit.addActionListener(e -> onEdit.accept(c));
        JButton delete = miniIconButton("trash", "删除连接", new Color(0xc0848c));
        delete.addActionListener(e -> onDelete.accept(c));
        actions.add(edit);
        actions.add(delete);
        card.add(actions, BorderLayout.EAST);

        String folderPath = folderPathOf(c);
        card.setToolTipText("点击连接 " + target + (folderPath.isEmpty() ? "" : " · 目录：" + folderPath));
        MouseAdapter cardMouse = new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                if (!active) {
                    card.setColors(Theme.BG_CARD_HOVER, Theme.BORDER_STRONG);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (!active && !card.contains(SwingUtilities.convertPoint((Component) e.getSource(), e.getPoint(), card))) {
                    card.setColors(Theme.BG_CARD, Theme.BORDER);
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1) {
                    onConnect.accept(c);
                }
            }
        };
        card.addMouseListener(cardMouse);
        // Labels / icon tiles would otherwise swallow mouse events, making clicks
        // on the connection name or address do nothing. Forward them to the card.
        installCardMouseHandler(tile, cardMouse);
        installCardMouseHandler(texts, cardMouse);
        return card;
    }
    private static void installCardMouseHandler(Component component, MouseAdapter handler) {
        if (component == null || component instanceof JButton) {
            return;
        }
        component.addMouseListener(handler);
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                installCardMouseHandler(child, handler);
            }
        }
    }

    private JButton miniIconButton(String iconName, String tooltip, Color color) {
        JButton b = new JButton(Icons.of(iconName, 13, color));
        b.setToolTipText(tooltip);
        b.setFocusable(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setPreferredSize(new Dimension(25, 25));
        b.setMinimumSize(new Dimension(25, 25));
        b.setMaximumSize(new Dimension(25, 25));
        b.putClientProperty(Widgets.STYLE, "arc: 8; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #101a2e; hoverBackground: #1c2c47; pressedBackground: #142139; margin: 0, 0, 0, 0;");
        return b;
    }

    private static String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

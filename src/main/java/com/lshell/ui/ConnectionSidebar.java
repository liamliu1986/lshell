package com.lshell.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.dto.ProviderDtos.ProviderDto;
import com.lshell.dto.ProviderDtos.RoutingDto;
import com.lshell.ui.Widgets.CardPanel;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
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
import java.util.List;
import java.util.Locale;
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
    private String activeConnectionId;

    private Runnable onNewConnection = () -> {
    };
    private Runnable onImport = () -> {
    };
    private Runnable onOpenSettings = () -> {
    };
    private Runnable onCheckUpdates = () -> {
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
        JPanel brand = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 0, 0));
        Widgets.BrandMark mark = new Widgets.BrandMark(34);
        brand.add(mark);
        brand.add(Box.createHorizontalStrut(10));
        JPanel brandText = Widgets.transparent(new BorderLayout(0, 1));
        JLabel name = Widgets.boldLabel("Lshell", 16, Theme.TEXT);
        JLabel tag = Widgets.label("SSH 智能工作台", 10.5f, Theme.TEXT_FAINT);
        brandText.add(name, BorderLayout.NORTH);
        brandText.add(tag, BorderLayout.SOUTH);
        brand.add(brandText);
        header.add(brand, BorderLayout.WEST);

        JButton checkUpdates = sidebarIconButton("refresh", "检查更新");
        checkUpdates.addActionListener(e -> onCheckUpdates.run());
        JButton settings = sidebarIconButton("settings", "模型与路由设置");
        settings.addActionListener(e -> onOpenSettings.run());
        JPanel settingsWrap = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 2, 2));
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

        JButton importBtn = new JButton(Icons.of("download", 16, Theme.TEXT_SOFT));
        importBtn.setToolTipText("从 ~/.ssh/config 导入");
        importBtn.setFocusable(false);
        importBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        importBtn.setPreferredSize(new Dimension(36, 36));
        importBtn.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #13203a; borderColor: #2b3d5a; hoverBackground: #1a2c4c; pressedBackground: #0f1a2f;"
                + " margin: 0, 0, 0, 0;");
        importBtn.addActionListener(e -> onImport.run());
        actionsWrap.add(importBtn, BorderLayout.EAST);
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

    public void setOnOpenSettings(Runnable callback) {
        this.onOpenSettings = callback == null ? () -> {
        } : callback;
    }

    public void setOnCheckUpdates(Runnable callback) {
        this.onCheckUpdates = callback == null ? () -> {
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
        try {
            all.addAll(context.connections.list());
        } catch (RuntimeException ex) {
            all.clear();
        }
        // Drop an active highlight if that connection no longer exists.
        if (activeConnectionId != null && all.stream().noneMatch(c -> c.id().equals(activeConnectionId))) {
            activeConnectionId = null;
        }
        rebuild();
        refreshAiStatus();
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
        List<ConnectionDto> shown = new ArrayList<>();
        for (ConnectionDto c : all) {
            if (query.isEmpty() || matches(c, query)) {
                shown.add(c);
            }
        }
        countLabel.setText(String.valueOf(shown.size()));
        listColumn.removeAll();
        if (all.isEmpty()) {
            listColumn.add(buildEmptyState("server", Theme.ACCENT, "还没有连接",
                    "点击「新建连接」添加服务器，或从 ~/.ssh/config 一键导入。"));
        } else if (shown.isEmpty()) {
            listColumn.add(buildEmptyState("search", Theme.TEXT_MUTED, "未找到匹配的连接",
                    "换个关键词试试，支持按名称、主机、用户名和分组搜索。"));
        } else {
            for (int i = 0; i < shown.size(); i++) {
                ConnectionDto c = shown.get(i);
                listColumn.add(buildItem(c));
                if (i < shown.size() - 1) {
                    listColumn.add(Box.createVerticalStrut(8));
                }
            }
        }
        listColumn.add(Box.createVerticalGlue());
        listColumn.revalidate();
        listColumn.repaint();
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

    private JComponent buildItem(ConnectionDto c) {
        boolean active = c.id().equals(activeConnectionId);
        CardPanel card = Widgets.card(active ? Theme.BG_CARD_HOVER : Theme.BG_CARD,
                active ? Theme.BORDER_STRONG : Theme.BORDER, 13);
        card.setLayout(new BorderLayout(9, 0));
        card.setBorder(BorderFactory.createEmptyBorder(9, 9, 9, 6));
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        JComponent tile = Widgets.iconTile(Icons.of("server", 16, active ? Theme.ACCENT_BRIGHT : Theme.ACCENT),
                Theme.alpha(Theme.ACCENT, active ? 34 : 22), 34);
        card.add(tile, BorderLayout.WEST);

        JPanel texts = Widgets.transparent(new BorderLayout(0, 3));
        JPanel nameRow = Widgets.transparent(new BorderLayout(5, 0));
        String name = c.name() == null ? "" : c.name();
        JLabel nameLabel = Widgets.boldLabel(Widgets.ellipsis(name, Theme.uiBold(13), 108), 13, Theme.TEXT);
        nameLabel.setToolTipText(name);
        nameRow.add(nameLabel, BorderLayout.CENTER);
        String group = c.group();
        if (group != null && !group.isBlank() && !"默认".equals(group)) {
            String shortGroup = group.length() > 7 ? group.substring(0, 6) + "…" : group;
            JLabel badge = Widgets.badge(shortGroup, new Color(0xa5b4fc), new Color(0x1c2450));
            nameRow.add(badge, BorderLayout.EAST);
        }
        texts.add(nameRow, BorderLayout.NORTH);

        String target = c.username() + "@" + c.host() + ":" + c.port();
        JLabel hostLabel = Widgets.monoLabel(Widgets.ellipsis(target, Theme.mono(11), 126), 11, Theme.TEXT_MUTED);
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

        card.setToolTipText("点击连接 " + target);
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

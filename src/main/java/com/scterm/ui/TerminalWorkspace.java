package com.scterm.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.scterm.dto.ConnectionDtos.ConnectionDto;
import com.scterm.ssh.SshTerminalSession;
import com.scterm.ui.Widgets.CardPanel;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Center workspace: a tabbed set of live terminal sessions with a welcome
 * screen when nothing is connected. Opening a connection runs in a background
 * worker so the Swing event thread never blocks on network I/O.
 */
public class TerminalWorkspace extends JPanel {

    private static final String CARD_WELCOME = "welcome";
    private static final String CARD_TABS = "tabs";

    private final AppContext context;
    private final CardLayout cards = new CardLayout();
    private final JPanel deck = new JPanel(cards);
    private final JTabbedPane tabs = new JTabbedPane();
    private final List<TerminalTab> tabList = new ArrayList<>();
    private final Map<String, List<String>> recentCommandsBySession = new LinkedHashMap<>();
    private final Map<String, List<BiConsumer<String, Exception>>> connectionCallbacks = new HashMap<>();
    private Runnable activeChangedListener = () -> {
    };

    public TerminalWorkspace(AppContext context, Runnable onNewConnection, Runnable onImportConnections) {
        super(new BorderLayout());
        this.context = context;
        setOpaque(true);
        setBackground(Theme.BG_ROOT);

        styleTabs();
        deck.setOpaque(false);
        deck.add(buildWelcome(onNewConnection, onImportConnections), CARD_WELCOME);
        deck.add(tabs, CARD_TABS);
        add(deck, BorderLayout.CENTER);

        tabs.addChangeListener(e -> activeChangedListener.run());
        cards.show(deck, CARD_WELCOME);
    }

    public void setActiveChangedListener(Runnable listener) {
        this.activeChangedListener = listener == null ? () -> {
        } : listener;
    }

    private void styleTabs() {
        tabs.setFont(Theme.ui(13));
        tabs.setBackground(Theme.BG_SIDEBAR);
        tabs.setForeground(Theme.TEXT_SOFT);
        tabs.setBorder(BorderFactory.createEmptyBorder());
        tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_TYPE, "card");
        tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_HEIGHT, 38);
        tabs.putClientProperty(FlatClientProperties.TABBED_PANE_SHOW_TAB_SEPARATORS, false);
        tabs.putClientProperty(FlatClientProperties.TABBED_PANE_HAS_FULL_BORDER, false);
        tabs.putClientProperty(FlatClientProperties.TABBED_PANE_SCROLL_BUTTONS_POLICY, "asNeeded");
        tabs.putClientProperty(Widgets.STYLE, "tabArc: 10; tabSelectionHeight: 2; tabSelectionArc: 10;"
                + " tabInsets: 6, 10, 6, 10; underlineColor: #22d3ee;"
                + " selectedBackground: #101c32; hoverColor: #0e1728;"
                + " background: #0a101d;");
    }

    // ---- Welcome screen --------------------------------------------------------------------

    private JComponent buildWelcome(Runnable onNewConnection, Runnable onImportConnections) {
        JPanel outer = new JPanel(new GridBagLayout());
        outer.setBackground(Theme.BG_ROOT);

        JPanel column = new JPanel();
        column.setOpaque(false);
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));

        Widgets.BrandMark mark = new Widgets.BrandMark(68);
        mark.setAlignmentX(Component.CENTER_ALIGNMENT);
        column.add(mark);
        column.add(Box.createVerticalStrut(22));

        JLabel title = new JLabel("欢迎使用 SCterm");
        title.setFont(Theme.uiBold(26));
        title.setForeground(Theme.TEXT);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        column.add(title);
        column.add(Box.createVerticalStrut(8));

        JLabel subtitle = new JLabel("桌面 SSH 工作台 · 连接服务器，在终端里与 AI 助手协作");
        subtitle.setFont(Theme.ui(14));
        subtitle.setForeground(Theme.TEXT_MUTED);
        subtitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        column.add(subtitle);
        column.add(Box.createVerticalStrut(26));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(Component.CENTER_ALIGNMENT);
        JButton newBtn = Widgets.primaryButton("新建连接", Icons.of("plus", 15, new Color(0x04121f)));
        newBtn.addActionListener(e -> onNewConnection.run());
        JButton importBtn = Widgets.secondaryButton("导入连接", Icons.of("download", 15, Theme.TEXT_SOFT));
        importBtn.setToolTipText("从 Smartchat Term 导出文件导入连接");
        importBtn.addActionListener(e -> onImportConnections.run());
        actions.add(newBtn);
        actions.add(importBtn);
        actions.setMaximumSize(new Dimension(620, actions.getPreferredSize().height));
        column.add(actions);
        column.add(Box.createVerticalStrut(34));

        JPanel features = new JPanel(new GridLayout(1, 3, 12, 0));
        features.setOpaque(false);
        features.add(featureCard("terminal", Theme.ACCENT, "交互式终端",
                "完整 xterm 体验，多标签并行会话，直接连接远程 Shell。"));
        features.add(featureCard("sparkles", Theme.INDIGO, "AI 运维助手",
                "AI 提出的每条命令都需要你批准后才会执行，结果自动回传。"));
        features.add(featureCard("send", Theme.GREEN, "终端内 AI 补全",
                "在终端直接输入命令，停顿 3 秒或按 Ctrl+Tab 生成最多 10 个 AI 预测，选中后填入输入行。"));
        features.setAlignmentX(Component.CENTER_ALIGNMENT);
        features.setMaximumSize(new Dimension(820, 132));
        features.setPreferredSize(new Dimension(820, 132));
        column.add(features);
        column.add(Box.createVerticalStrut(28));

        JLabel hint = new JLabel("所有配置与加密凭据仅保存在本机 ~/.scterm 目录，不经过任何中转服务器");
        hint.setFont(Theme.ui(12));
        hint.setForeground(Theme.TEXT_FAINT);
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);
        column.add(hint);

        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = 0;
        gc.anchor = GridBagConstraints.CENTER;
        outer.add(column, gc);
        return outer;
    }

    private JComponent featureCard(String iconName, Color accent, String title, String desc) {
        CardPanel card = Widgets.card(Theme.BG_PANEL, Theme.BORDER, 16);
        card.setLayout(new BorderLayout(0, 10));
        card.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));

        JComponent tile = Widgets.iconTile(Icons.of(iconName, 20, accent), Theme.alpha(accent, 28), 38);
        JPanel top = Widgets.transparent(new BorderLayout());
        top.add(tile, BorderLayout.WEST);
        card.add(top, BorderLayout.NORTH);

        JPanel texts = Widgets.transparent(new BorderLayout(0, 5));
        JLabel titleLabel = Widgets.boldLabel(title, 13.5f, Theme.TEXT);
        texts.add(titleLabel, BorderLayout.NORTH);
        texts.add(Widgets.wrapText(desc, 12, Theme.TEXT_MUTED), BorderLayout.CENTER);
        card.add(texts, BorderLayout.CENTER);
        return card;
    }

    // ---- Opening / closing sessions --------------------------------------------------------

    public void openConnection(ConnectionDto connection) {
        openConnection(connection, true, null);
    }

    /**
     * Opens or reuses a terminal tab. AI on-demand connections can keep the
     * user's current tab selected while the requested tab connects in the
     * background. The callback receives the live session id on success.
     */
    public void openConnection(ConnectionDto connection, boolean reveal,
                               BiConsumer<String, Exception> callback) {
        if (connection == null) {
            if (callback != null) {
                callback.accept(null, new IllegalArgumentException("连接信息不存在。"));
            }
            return;
        }
        for (TerminalTab tab : tabList) {
            if (!tab.connectionId().equals(connection.id()) || tab.closing) {
                continue;
            }
            if (tab.state == TabState.CONNECTED && tab.sessionId() != null) {
                if (reveal) {
                    tabs.setSelectedComponent(tab);
                    tab.focusTerminal();
                }
                if (callback != null) {
                    callback.accept(tab.sessionId(), null);
                }
                return;
            }
            if (tab.state == TabState.CONNECTING) {
                addConnectionCallback(connection.id(), callback);
                if (reveal) {
                    tabs.setSelectedComponent(tab);
                    tab.focusTerminal();
                }
                return;
            }
            // Reuse the failed/disconnected tab instead of accumulating duplicates.
            if (reveal) {
                tabs.setSelectedComponent(tab);
                tab.focusTerminal();
            }
            addConnectionCallback(connection.id(), callback);
            reconnect(tab);
            return;
        }
        TerminalTab tab = new TerminalTab(connection);
        tab.bindActions(() -> closeTab(tab), () -> reconnect(tab));
        tabList.add(tab);
        tabs.addTab("", tab);
        tabs.setTabComponentAt(tabs.indexOfComponent(tab), tab.header);
        cards.show(deck, CARD_TABS);
        if (reveal) {
            tabs.setSelectedComponent(tab);
        }
        addConnectionCallback(connection.id(), callback);
        connect(tab);
        activeChangedListener.run();
    }

    private void addConnectionCallback(String connectionId, BiConsumer<String, Exception> callback) {
        if (callback == null) {
            return;
        }
        connectionCallbacks.computeIfAbsent(connectionId, ignored -> new ArrayList<>()).add(callback);
    }

    private void completeConnectionCallbacks(String connectionId, String sessionId, Exception error) {
        List<BiConsumer<String, Exception>> callbacks = connectionCallbacks.remove(connectionId);
        if (callbacks == null) {
            return;
        }
        for (BiConsumer<String, Exception> callback : callbacks) {
            try {
                callback.accept(sessionId, error);
            } catch (RuntimeException ignored) {
                // UI callback failures must not break the terminal connection.
            }
        }
    }

    private void connect(TerminalTab tab) {
        if (tab.closing) {
            return;
        }
        tab.setConnecting();
        tab.worker = new SwingWorker<SshTerminalSession, Void>() {
            @Override
            protected SshTerminalSession doInBackground() {
                return context.sessions.openSession(tab.connectionId(), 120, 32);
            }

            @Override
            protected void done() {
                if (tab.closing) {
                    // Tab was closed while connecting: clean up the session if it succeeded.
                    try {
                        SshTerminalSession late = get();
                        if (late != null) {
                            context.sessions.closeSession(late.id());
                            late.close();
                        }
                    } catch (Exception ignored) {
                        // connection failed or was cancelled
                    }
                    return;
                }
                try {
                    SshTerminalSession session = get();
                    attach(tab, session);
                } catch (Exception ex) {
                    tab.setFailed(rootMessage(ex));
                    completeConnectionCallbacks(tab.connectionId(), null, ex);
                    activeChangedListener.run();
                }
            }
        };
        tab.worker.execute();
    }

    private void attach(TerminalTab tab, SshTerminalSession session) {
        TerminalPane pane = new TerminalPane(session, context, this);
        tab.attach(pane);
        completeConnectionCallbacks(tab.connectionId(), session.id(), null);
        session.addCloseListener(() -> SwingUtilities.invokeLater(() -> {
            if (tab.closing || tab.pane != pane) {
                return;
            }
            tab.setDisconnected();
            completeConnectionCallbacks(tab.connectionId(), null,
                    new java.io.IOException("SSH 会话已断开。"));
            activeChangedListener.run();
        }));
        activeChangedListener.run();
    }

    public void closeTab(TerminalTab tab) {
        if (tab == null || tab.closing) {
            return;
        }
        tab.closing = true;
        if (tab.worker != null) {
            tab.worker.cancel(true);
        }
        TerminalPane pane = tab.pane;
        tab.pane = null;
        if (pane != null) {
            String sessionId = pane.session().id();
            pane.dispose();
            context.sessions.closeSession(sessionId);
            clearRecentCommands(sessionId);
        }
        tabList.remove(tab);
        tabs.remove(tab);
        if (tabList.isEmpty()) {
            cards.show(deck, CARD_WELCOME);
        }
        completeConnectionCallbacks(tab.connectionId(), null,
                new java.io.IOException("终端标签已关闭，连接已取消。"));
        activeChangedListener.run();
    }

    public void closeAll() {
        for (TerminalTab tab : new ArrayList<>(tabList)) {
            closeTab(tab);
        }
    }

    private void reconnect(TerminalTab tab) {
        if (tab.closing) {
            return;
        }
        TerminalPane old = tab.pane;
        tab.pane = null;
        if (old != null) {
            String sessionId = old.session().id();
            old.dispose();
            context.sessions.closeSession(sessionId);
            clearRecentCommands(sessionId);
        }
        connect(tab);
    }

    // ---- Active tab accessors --------------------------------------------------------------

    public TerminalTab activeTab() {
        Component selected = tabs.getSelectedComponent();
        if (selected instanceof TerminalTab tab && !tabList.isEmpty()) {
            return tab;
        }
        return null;
    }

    public String activeSessionId() {
        TerminalTab tab = activeTab();
        return tab == null ? null : tab.sessionId();
    }

    /** Returns the live SSH shell of the active tab, or {@code null} when none is connected. */
    public SshTerminalSession activeSession() {
        TerminalTab tab = activeTab();
        if (tab == null || tab.pane == null || tab.state != TabState.CONNECTED) {
            return null;
        }
        return tab.sessionId() == null ? null : tab.pane.session();
    }

    public ConnectionDto activeConnection() {
        TerminalTab tab = activeTab();
        return tab == null ? null : tab.connection;
    }

    public String activeExcerpt() {
        return excerptForSession(activeSessionId());
    }

    /** Returns terminal output only for the requested live session. */
    public String excerptForSession(String sessionId) {
        TerminalTab tab = tabForSession(sessionId);
        return tab == null || tab.pane == null ? "" : tab.pane.excerpt();
    }

    /** Connected sessions that can be selected as an AI target. */
    public List<AiTarget> availableAiTargets() {
        List<AiTarget> targets = new ArrayList<>();
        for (TerminalTab tab : tabList) {
            String sessionId = tab.sessionId();
            if (sessionId != null) {
                targets.add(toAiTarget(tab, sessionId));
            }
        }
        return targets;
    }

    public AiTarget activeAiTarget() {
        TerminalTab tab = activeTab();
        String sessionId = tab == null ? null : tab.sessionId();
        return tab == null || sessionId == null ? null : toAiTarget(tab, sessionId);
    }

    public AiTarget aiTarget(String sessionId) {
        TerminalTab tab = tabForSession(sessionId);
        return tab == null ? null : toAiTarget(tab, sessionId);
    }

    /** Returns the live SSH shell for a specific tab, or {@code null} if unavailable. */
    public SshTerminalSession sessionForId(String sessionId) {
        TerminalTab tab = tabForSession(sessionId);
        return tab == null || tab.pane == null ? null : tab.pane.session();
    }

    private TerminalTab tabForSession(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        for (TerminalTab tab : tabList) {
            if (sessionId.equals(tab.sessionId())) {
                return tab;
            }
        }
        return null;
    }

    private static AiTarget toAiTarget(TerminalTab tab, String sessionId) {
        ConnectionDto c = tab.connection;
        return new AiTarget(sessionId, c.id(), c.name(),
                c.username() + "@" + c.host() + ":" + c.port(), c.group(), false);
    }

    private static AiTarget savedAiTarget(ConnectionDto connection) {
        return new AiTarget(null, connection.id(), connection.name(),
                connection.username() + "@" + connection.host() + ":" + connection.port(),
                connection.group(), true);
    }

    /** Connected targets first, then saved connections that are not open in a terminal tab. */
    public List<AiTarget> aiTargetCandidates() {
        List<AiTarget> targets = new ArrayList<>(availableAiTargets());
        java.util.Set<String> openConnectionIds = new java.util.HashSet<>();
        for (AiTarget target : targets) {
            if (target.connectionId() != null) {
                openConnectionIds.add(target.connectionId());
            }
        }
        for (ConnectionDto connection : context.connections.list()) {
            if (!openConnectionIds.contains(connection.id())) {
                targets.add(savedAiTarget(connection));
            }
        }
        return targets;
    }

    public AiTarget savedAiTarget(String connectionId) {
        if (connectionId == null) {
            return null;
        }
        for (ConnectionDto connection : context.connections.list()) {
            if (connectionId.equals(connection.id())) {
                return savedAiTarget(connection);
            }
        }
        return null;
    }

    public record AiTarget(String sessionId, String connectionId, String name,
                           String description, String group, boolean savedOnly) {
        public AiTarget(String sessionId, String connectionId, String name, String description) {
            this(sessionId, connectionId, name, description, null, false);
        }

        public String key() {
            return connectionId != null ? "c:" + connectionId : "s:" + sessionId;
        }

        public String label() {
            return name == null || name.isBlank() ? description : name;
        }

        public String fullLabel() {
            return label() + " · " + description();
        }
    }

    /**
     * Selects the tab owning the given session so the user can watch commands
     * approved from the AI panel run in the shell. Does not steal keyboard focus.
     */
    public boolean revealSession(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        for (TerminalTab tab : tabList) {
            if (sessionId.equals(tab.sessionId())) {
                tabs.setSelectedComponent(tab);
                return true;
            }
        }
        return false;
    }

    /** True when the given session id belongs to a live connected tab. */
    public boolean hasSession(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        for (TerminalTab tab : tabList) {
            if (sessionId.equals(tab.sessionId())) {
                return true;
            }
        }
        return false;
    }

    /** Appends display-only AI exec progress to the terminal bound to the session. */
    public void appendAiOutput(String sessionId, String text) {
        if (sessionId == null || text == null || text.isEmpty()) {
            return;
        }
        TerminalTab tab = tabForSession(sessionId);
        if (tab != null && tab.pane != null) {
            tab.pane.appendMirroredOutput(text);
        }
    }

    public void focusActiveTerminal() {
        TerminalTab tab = activeTab();
        if (tab != null) {
            tab.focusTerminal();
        }
    }

    public void setSessionActiveChanged(Runnable listener) {
        this.activeChangedListener = listener == null ? () -> {
        } : listener;
    }

    public List<String> recentCommands(String sessionId) {
        List<String> commands = recentCommandsBySession.get(sessionId);
        return commands == null ? List.of() : List.copyOf(commands);
    }

    /** Returns the terminal-reported shell directory for a specific session, if known. */
    public String workingDirectoryForSession(String sessionId) {
        TerminalTab tab = tabForSession(sessionId);
        return tab == null || tab.pane == null || tab.pane.session() == null
                ? null
                : tab.pane.session().currentWorkingDirectory();
    }

    public void recordCommand(String sessionId, String command) {
        if (sessionId == null || command == null || command.isBlank()) {
            return;
        }
        String trimmed = command.trim();
        List<String> commands = recentCommandsBySession.computeIfAbsent(sessionId, key -> new ArrayList<>());
        if (!commands.isEmpty() && commands.get(commands.size() - 1).equals(trimmed)) {
            return;
        }
        commands.add(trimmed);
        while (commands.size() > 50) {
            commands.remove(0);
        }
    }

    private void clearRecentCommands(String sessionId) {
        if (sessionId != null) {
            recentCommandsBySession.remove(sessionId);
        }
    }

    private static String rootMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String msg = current.getMessage();
        return msg == null || msg.isBlank() ? current.getClass().getSimpleName() : msg;
    }

    // ---- Tab -------------------------------------------------------------------------------

    public enum TabState {CONNECTING, CONNECTED, DISCONNECTED, FAILED}

    public static final class TerminalTab extends JPanel {
        private final ConnectionDto connection;
        private final JLabel titleLabel;
        private final Widgets.Dot dot;
        private final JPanel header;
        private TabState state = TabState.CONNECTING;
        private TerminalPane pane;
        private SwingWorker<SshTerminalSession, Void> worker;
        private boolean closing;
        private Runnable onClose;
        private Runnable onReconnect;

        private TerminalTab(ConnectionDto connection) {
            super(new BorderLayout());
            this.connection = connection;
            setOpaque(true);
            setBackground(new Color(0x080e1a));

            titleLabel = new JLabel();
            titleLabel.setFont(Theme.ui(13));
            titleLabel.setForeground(Theme.TEXT);
            dot = new Widgets.Dot(Theme.AMBER, 7);

            JButton closeBtn = new JButton(Icons.of("x", 12, Theme.TEXT_MUTED));
            closeBtn.setPreferredSize(new Dimension(22, 22));
            closeBtn.setFocusable(false);
            closeBtn.setContentAreaFilled(false);
            closeBtn.setBorderPainted(false);
            closeBtn.setOpaque(false);
            closeBtn.setToolTipText("关闭标签页");
            closeBtn.setBorder(BorderFactory.createEmptyBorder(3, 3, 3, 3));
            closeBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            closeBtn.addActionListener(e -> {
                if (onClose != null) {
                    onClose.run();
                }
            });

            header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            header.setOpaque(false);
            header.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 2));
            header.add(dot);
            header.add(titleLabel);
            header.add(closeBtn);
            header.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    JTabbedPane parent = (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, header);
                    if (parent != null) {
                        parent.setSelectedComponent(TerminalTab.this);
                    }
                }
            });
            setTitle(connection.name());
        }

        public ConnectionDto connection() {
            return connection;
        }

        public String connectionId() {
            return connection.id();
        }

        public String sessionId() {
            if (pane == null || state != TabState.CONNECTED) {
                return null;
            }
            String id = pane.session().id();
            return pane.session().isConnected() ? id : null;
        }

        /** Sends a command line to the interactive shell of this tab. */
        public void sendToTerminal(String command) {
            if (pane == null || state != TabState.CONNECTED || !pane.session().isConnected()) {
                throw com.scterm.common.ApiException.conflict("SSH_SESSION_CLOSED", "当前标签页的 SSH 会话已断开。");
            }
            pane.sendCommand(command);
        }

        private void setTitle(String text) {
            String clipped = text.length() > 20 ? text.substring(0, 19) + "…" : text;
            titleLabel.setText(clipped);
            header.setToolTipText(connection.name() + " · " + connection.username() + "@" + connection.host()
                    + ":" + connection.port());
            header.revalidate();
        }

        private void setConnecting() {
            state = TabState.CONNECTING;
            dot.setColor(Theme.AMBER);
            setTitle(connection.name() + " · 连接中");
            showStatus(buildStatusPanel("正在连接 " + connection.username() + "@" + connection.host() + ":"
                    + connection.port() + " …", Theme.AMBER, null, null, null));
        }

        private void attach(TerminalPane newPane) {
            state = TabState.CONNECTED;
            pane = newPane;
            removeAll();
            add(newPane, BorderLayout.CENTER);
            dot.setColor(Theme.GREEN);
            setTitle(connection.name());
            revalidate();
            repaint();
            newPane.start();
        }

        private void setFailed(String message) {
            state = TabState.FAILED;
            dot.setColor(Theme.RED);
            setTitle(connection.name() + " · 连接失败");
            showStatus(buildStatusPanel("无法连接到 " + connection.name() + "\n" + message, Theme.RED,
                    "重试", () -> {
                        if (onReconnect != null) {
                            onReconnect.run();
                        }
                    }, "关闭标签页"));
        }

        private void setDisconnected() {
            state = TabState.DISCONNECTED;
            dot.setColor(Theme.RED);
            setTitle(connection.name() + " · 已断开");
            if (pane != null) {
                pane.dispose();
                pane = null;
            }
            showStatus(buildStatusPanel("与 " + connection.username() + "@" + connection.host()
                            + " 的连接已断开。\n可以重新连接，或关闭此标签页。", Theme.RED,
                    "重新连接", () -> {
                        if (onReconnect != null) {
                            onReconnect.run();
                        }
                    }, "关闭标签页"));
        }

        private void showStatus(JComponent content) {
            removeAll();
            add(content, BorderLayout.CENTER);
            revalidate();
            repaint();
        }

        private JComponent buildStatusPanel(String message, Color accent, String primaryText,
                                            Runnable primaryAction, String secondaryText) {
            JPanel wrapper = new JPanel(new java.awt.GridBagLayout());
            wrapper.setBackground(new Color(0x080e1a));

            JPanel box = new JPanel();
            box.setOpaque(false);
            box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));

            JComponent iconTile = Widgets.iconTile(
                    Icons.of("terminal", 22, accent), Theme.alpha(accent, 26), 46);
            iconTile.setAlignmentX(Component.CENTER_ALIGNMENT);
            box.add(iconTile);
            box.add(Box.createVerticalStrut(16));

            JTextBlock text = new JTextBlock(message, accent == Theme.AMBER);
            text.setAlignmentX(Component.CENTER_ALIGNMENT);
            box.add(text);

            if (primaryAction != null || secondaryText != null) {
                box.add(Box.createVerticalStrut(18));
                JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
                buttons.setOpaque(false);
                buttons.setAlignmentX(Component.CENTER_ALIGNMENT);
                if (primaryAction != null) {
                    JButton primary = primaryText.equals("重新连接")
                            ? Widgets.primaryButton(primaryText, Icons.of("refresh", 14, new Color(0x04121f)))
                            : Widgets.primaryButton(primaryText, null);
                    primary.addActionListener(e -> primaryAction.run());
                    buttons.add(primary);
                }
                if (secondaryText != null) {
                    JButton secondary = Widgets.secondaryButton(secondaryText, null);
                    secondary.addActionListener(e -> {
                        if (onClose != null) {
                            onClose.run();
                        }
                    });
                    buttons.add(secondary);
                }
                box.add(buttons);
            }

            GridBagConstraints gc = new GridBagConstraints();
            gc.gridx = 0;
            gc.gridy = 0;
            wrapper.add(box, gc);
            return wrapper;
        }

        private void focusTerminal() {
            if (pane != null) {
                pane.focusTerminal();
            }
        }

        void bindActions(Runnable onClose, Runnable onReconnect) {
            this.onClose = onClose;
            this.onReconnect = onReconnect;
        }
    }

    /** Multi-line centered message used on connecting / disconnected / failed panels. */
    private static final class JTextBlock extends JComponent {
        private final String[] lines;
        private final boolean withSpinner;
        private int angle;
        private Timer timer;

        private JTextBlock(String message, boolean spinner) {
            this.lines = message.split("\n");
            this.withSpinner = spinner;
            setOpaque(false);
            setFont(Theme.ui(13));
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(Theme.ui(13));
            int w = 0;
            for (String line : lines) {
                w = Math.max(w, fm.stringWidth(line));
            }
            return new Dimension(w + 56, lines.length * (fm.getHeight() + 4) + 4);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setFont(Theme.ui(13));
                FontMetrics fm = g2.getFontMetrics();
                int lineH = fm.getHeight() + 4;
                int y = lineH;
                for (String line : lines) {
                    int x = (getWidth() - fm.stringWidth(line)) / 2;
                    g2.setColor(Theme.TEXT_SOFT);
                    g2.drawString(line, Math.max(0, x), y);
                    y += lineH;
                }
            } finally {
                g2.dispose();
            }
        }
    }
}

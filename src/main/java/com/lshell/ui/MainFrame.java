package com.lshell.ui;

import com.lshell.dto.ConnectionDtos.ConnectionDto;
import com.lshell.model.AuthType;
import com.lshell.service.ConnectionTransferService;
import com.lshell.ssh.SshTerminalSession;
import com.lshell.update.DesktopUpdateService;
import com.lshell.update.UpdateSupport;
import com.lshell.update.UpdateSupport.UpdateInfo;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.util.concurrent.ExecutionException;

/**
 * Main desktop window: connection sidebar on the left, tabbed SSH terminal
 * workspace with the smart command composer in the center, and the approval-
 * gated AI assistant on the right. Toasts float above everything.
 */
public class MainFrame extends JFrame {

    private final AppContext context;
    private final ToastStack toasts = new ToastStack();
    private final ConnectionSidebar sidebar;
    private final TerminalWorkspace workspace;
    private final ComposerPanel composer;
    private final AiChatPanel chatPanel;
    private final DesktopUpdateService updateService = new DesktopUpdateService();
    private boolean updateChecking;
    private final CardLayout viewLayout = new CardLayout();
    private final JPanel viewDeck;
    private final JPanel viewBar;
    private final SystemDashboardPanel dashboardPanel;
    private final FileManagerPanel filePanel;
    private final java.util.Map<String, JToggleButton> viewButtons = new java.util.HashMap<>();
    private String currentView = "terminal";

    public MainFrame(AppContext context) {
        super("Lshell · SSH 智能工作台");
        this.context = context;

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(1140, 720));
        setSize(1460, 900);
        setLocationRelativeTo(null);
        setIconImage(buildAppIcon());
        getContentPane().setBackground(Theme.BG_ROOT);

        // ---- Left sidebar ----
        sidebar = new ConnectionSidebar(context);
        sidebar.setPreferredSize(new Dimension(278, 720));
        sidebar.setOnNewConnection(this::newConnection);
        sidebar.setOnImport(this::importConnections);
        sidebar.setOnExport(this::exportConnections);
        sidebar.setOnOpenSettings(this::openSettings);
        sidebar.setOnOpenLicense(() -> LicenseDialog.open(this));
        sidebar.setOnCheckUpdates(() -> checkForUpdates(true));
        sidebar.setOnCreateFolder(this::createFolder);
        sidebar.setOnRenameFolder(this::renameFolder);
        sidebar.setOnDeleteFolder(this::deleteFolder);
        sidebar.setOnConnect(this::connectTo);
        sidebar.setOnEdit(this::editConnection);
        sidebar.setOnDelete(this::deleteConnection);

        // ---- Center workspace + composer + dashboard / file manager ----
        workspace = new TerminalWorkspace(context, this::newConnection, this::importConnections);
        composer = new ComposerPanel(context, workspace, toasts);
        dashboardPanel = new SystemDashboardPanel(context, workspace);
        filePanel = new FileManagerPanel(context, workspace, toasts);
        JPanel terminalCard = new JPanel(new BorderLayout());
        terminalCard.setOpaque(true);
        terminalCard.setBackground(Theme.BG_ROOT);
        terminalCard.add(workspace, BorderLayout.CENTER);
        terminalCard.add(composer, BorderLayout.SOUTH);

        viewDeck = new JPanel(viewLayout);
        viewDeck.setOpaque(true);
        viewDeck.setBackground(Theme.BG_ROOT);
        viewDeck.add(terminalCard, "terminal");
        viewDeck.add(dashboardPanel, "dashboard");
        viewDeck.add(filePanel, "files");

        // ---- Right AI chat ----
        chatPanel = new AiChatPanel(context, workspace, toasts, this::openSettings);

        viewBar = buildViewBar();
        viewBar.setVisible(false);
        JPanel center = new JPanel(new BorderLayout());
        center.setOpaque(true);
        center.setBackground(Theme.BG_ROOT);
        center.add(viewBar, BorderLayout.NORTH);
        center.add(viewDeck, BorderLayout.CENTER);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_ROOT);
        root.add(sidebar, BorderLayout.WEST);
        root.add(center, BorderLayout.CENTER);
        root.add(chatPanel, BorderLayout.EAST);
        setContentPane(root);

        // ---- Toast overlay ----
        toasts.setLayoutCallback(this::layoutToasts);
        JLayeredPane layered = getLayeredPane();
        layered.add(toasts, JLayeredPane.POPUP_LAYER);
        layered.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                layoutToasts();
            }
        });

        // ---- Wiring ----
        workspace.setSessionActiveChanged(this::onActiveSessionChanged);
        sidebar.refresh();

        installShortcuts();
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        onActiveSessionChanged();
    }

    // ---- Connection directory tree actions -------------------------------------------------

    private void createFolder(String parentPath) {
        String initial = parentPath == null || parentPath.isBlank() ? "" : parentPath + "/";
        Object input = JOptionPane.showInputDialog(this,
                "目录名称（使用 / 可创建多级目录，例如：生产环境/电商/Web）",
                "新建目录", JOptionPane.PLAIN_MESSAGE, null, null, initial);
        if (input == null) {
            return;
        }
        String path = input.toString().trim();
        if (path.isEmpty()) {
            return;
        }
        try {
            context.connections.createFolder(path);
            sidebar.refresh();
            toasts.success("已创建目录「" + path + "」");
        } catch (RuntimeException ex) {
            toasts.error(ConnectionDialog.friendlyError(ex));
        }
    }

    private void renameFolder(String path, String currentName) {
        Object input = JOptionPane.showInputDialog(this,
                "新的目录名称（单级名称，不能包含 /）",
                "重命名目录", JOptionPane.PLAIN_MESSAGE, null, null, currentName);
        if (input == null) {
            return;
        }
        String newName = input.toString().trim();
        if (newName.isEmpty() || newName.equals(currentName)) {
            return;
        }
        try {
            context.connections.renameFolder(path, newName);
            sidebar.refresh();
            toasts.success("已重命名目录「" + path + "」");
        } catch (RuntimeException ex) {
            toasts.error(ConnectionDialog.friendlyError(ex));
        }
    }

    private void deleteFolder(String path) {
        boolean confirmed = ConfirmDialog.show(this, "删除目录",
                "确定要删除目录「" + path + "」及其所有子目录吗？\n"
                        + "目录内的连接会移动到上级目录（顶层目录则移动到根目录），连接本身不会被删除。",
                "删除目录", true);
        if (!confirmed) {
            return;
        }
        try {
            context.connections.deleteFolder(path);
            sidebar.refresh();
            toasts.success("已删除目录「" + path + "」，其中的连接已移至上级目录");
        } catch (RuntimeException ex) {
            toasts.error(ConnectionDialog.friendlyError(ex));
        }
    }

    // ---- Toast overlay positioning ---------------------------------------------------------

    private void layoutToasts() {
        JLayeredPane layered = getLayeredPane();
        if (layered == null) {
            return;
        }
        int lw = Math.max(1, layered.getWidth());
        int lh = Math.max(1, layered.getHeight());
        int width = Math.min(700, Math.max(300, lw - 40));
        int prefH = toasts.getPreferredSize().height;
        int height = Math.max(0, Math.min(prefH, lh - 24));
        toasts.setBounds((lw - width) / 2, 12, width, height);
        int childWidth = Math.min(width, 660);
        // Center each toast row inside the overlay width.
        for (java.awt.Component c : toasts.getComponents()) {
            if (c instanceof JComponent jc && !(c instanceof javax.swing.Box.Filler)) {
                Dimension pref = jc.getPreferredSize();
                int w = Math.min(childWidth, pref.width);
                jc.setMaximumSize(new Dimension(w, pref.height));
            }
        }
        toasts.revalidate();
        toasts.repaint();
        layered.repaint();
    }

    // ---- Sidebar / dialog actions ----------------------------------------------------------

    private void newConnection() {
        ConnectionDialog.Result result = ConnectionDialog.open(this, context, null);
        if (result == null) {
            return;
        }
        sidebar.refresh();
        toasts.success("已保存连接「" + result.connection().name() + "」");
        if (result.connectNow()) {
            connectTo(result.connection());
        }
    }

    private void editConnection(ConnectionDto connection) {
        ConnectionDialog.Result result = ConnectionDialog.open(this, context, connection);
        if (result == null) {
            return;
        }
        sidebar.refresh();
        toasts.success("已更新连接「" + result.connection().name() + "」");
        if (result.connectNow()) {
            connectTo(result.connection());
        }
    }

    private void deleteConnection(ConnectionDto connection) {
        boolean confirmed = ConfirmDialog.show(this, "删除连接",
                "确定要删除 SSH 连接「" + connection.name() + "」（" + connection.username() + "@"
                        + connection.host() + ":" + connection.port() + "）吗？\n"
                        + "该连接的配置与加密凭据会被移除，此操作不可撤销。已打开的终端标签页不受影响。",
                "删除连接", true);
        if (!confirmed) {
            return;
        }
        try {
            context.connections.delete(connection.id());
            sidebar.refresh();
            toasts.success("已删除连接「" + connection.name() + "」");
        } catch (RuntimeException ex) {
            toasts.error(ConnectionDialog.friendlyError(ex));
        }
    }

    /** Exports all connections into a Lshell export file (fixed JSON format). */
    private void exportConnections() {
        ConnectionTransferDialog.showExport(this, context, toasts);
    }

    /** Imports connections from a Lshell export file (fixed JSON format). */
    private void importConnections() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择 Lshell 连接导出文件");
        chooser.setFileFilter(new FileNameExtensionFilter("Lshell 连接导出文件 (*.json)", "json"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        java.io.File file = chooser.getSelectedFile();
        toasts.info("正在导入连接…");
        SwingWorker<String, Void> reader = new SwingWorker<>() {
            @Override
            protected String doInBackground() {
                try {
                    return com.lshell.common.FileIo.readString(file.toPath(), java.nio.charset.StandardCharsets.UTF_8);
                } catch (Exception ex) {
                    throw new IllegalStateException("无法读取导入文件：" + ex.getMessage(), ex);
                }
            }

            @Override
            protected void done() {
                String json;
                try {
                    json = get();
                } catch (Exception ex) {
                    toasts.error("导入失败：" + errorMessage(ex));
                    return;
                }
                String passphrase = null;
                if (ConnectionTransferService.requiresPassphrase(json)) {
                    passphrase = ConnectionTransferDialog.askPassphrase(MainFrame.this, file.getName());
                    if (passphrase == null) {
                        toasts.info("已取消导入。");
                        return;
                    }
                }
                importConnectionsFromJson(json, passphrase, file.getName());
            }
        };
        reader.execute();
    }

    private void importConnectionsFromJson(String json, String passphrase, String fileName) {
        SwingWorker<ConnectionTransferService.ImportSummary, Void> worker = new SwingWorker<>() {
            @Override
            protected ConnectionTransferService.ImportSummary doInBackground() {
                return new ConnectionTransferService().importFromJson(context.connections, json, passphrase);
            }

            @Override
            protected void done() {
                try {
                    ConnectionTransferService.ImportSummary summary = get();
                    sidebar.refresh();
                    StringBuilder msg = new StringBuilder();
                    msg.append("已从《").append(fileName).append("》导入 ")
                            .append(summary.importedConnections()).append(" 个连接");
                    if (summary.importedFolders() > 0) {
                        msg.append("、").append(summary.importedFolders()).append(" 个目录");
                    }
                    if (summary.skipped() > 0) {
                        msg.append("，跳过 ").append(summary.skipped()).append(" 项");
                    }
                    msg.append("。");
                    toasts.success(msg.toString());
                    for (String warning : summary.warnings()) {
                        System.out.println("[connection import] " + warning);
                    }
                } catch (Exception ex) {
                    toasts.error("导入失败：" + errorMessage(ex));
                }
            }
        };
        worker.execute();
    }

    private void openSettings() {
        ProviderSettingsDialog.open(this, context);
        sidebar.refreshAiStatus();
        chatPanel.refreshModel();
        chatPanel.refreshSessionState();
    }

    /** Schedules the automatic update check shortly after startup without blocking the UI. */
    public void scheduleStartupUpdateCheck() {
        javax.swing.Timer timer = new javax.swing.Timer(1500, e -> checkForUpdates(false));
        timer.setRepeats(false);
        timer.start();
    }

    /**
     * Checks GitHub Releases for a newer version. Automatic startup checks stay
     * silent on failure; manual checks always report the result via toasts.
     */
    public void checkForUpdates(boolean manual) {
        if (updateChecking) {
            if (manual) {
                toasts.info("正在检查更新，请稍候…");
            }
            return;
        }
        updateChecking = true;
        if (manual) {
            toasts.info("正在检查更新…");
        }
        SwingWorker<UpdateInfo, Void> worker = new SwingWorker<>() {
            @Override
            protected UpdateInfo doInBackground() {
                return updateService.checkForUpdate();
            }

            @Override
            protected void done() {
                updateChecking = false;
                try {
                    UpdateInfo info = get();
                    if (info != null) {
                        UpdateDialog.show(MainFrame.this, updateService, info, MainFrame.this::shutdown);
                    } else if (manual) {
                        toasts.success("当前已是最新版本 v" + UpdateSupport.CURRENT_VERSION);
                    }
                } catch (Exception ex) {
                    if (manual) {
                        toasts.error("检查更新失败：" + errorMessage(ex));
                    }
                }
            }
        };
        worker.execute();
    }

    private void connectTo(ConnectionDto connection) {
        if (connection == null) {
            return;
        }
        workspace.openConnection(connection);
    }

    private JPanel buildViewBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setBackground(Theme.BG_PANEL);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER),
                BorderFactory.createEmptyBorder(6, 12, 6, 12)));
        JPanel buttons = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 6, 0));
        ButtonGroup group = new ButtonGroup();
        addViewButton(buttons, group, "terminal", "终端", "terminal");
        addViewButton(buttons, group, "dashboard", "资源看板", "activity");
        addViewButton(buttons, group, "files", "文件管理", "folder");
        bar.add(buttons, BorderLayout.WEST);
        JLabel hint = Widgets.label("连接已建立 · 可切换查看资源使用情况与管理远程文件", 11.5f, Theme.TEXT_FAINT);
        bar.add(hint, BorderLayout.EAST);
        return bar;
    }

    private void addViewButton(JPanel parent, ButtonGroup group, String key, String text, String icon) {
        JToggleButton button = new JToggleButton(text, Icons.of(icon, 14, Theme.TEXT_MUTED)) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    if (isSelected()) {
                        g2.setColor(Theme.alpha(Theme.ACCENT, 26));
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                    } else if (getModel().isRollover()) {
                        g2.setColor(Theme.BG_ELEVATED);
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                    }
                } finally {
                    g2.dispose();
                }
                super.paintComponent(g);
            }
        };
        button.setFocusable(false);
        button.setContentAreaFilled(false);
        button.setBorderPainted(false);
        button.setOpaque(false);
        button.setFont(Theme.uiBold(12.5f));
        button.setForeground(Theme.TEXT_MUTED);
        button.setIconTextGap(6);
        button.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.addActionListener(e -> {
            showView(key);
            if ("dashboard".equals(key) || "files".equals(key)) {
                button.setSelected(true);
            }
        });
        group.add(button);
        parent.add(button);
        viewButtons.put(key, button);
    }

    private void showView(String view) {
        if (view == null || !viewButtons.containsKey(view)) {
            return;
        }
        currentView = view;
        viewLayout.show(viewDeck, view);
        for (java.util.Map.Entry<String, JToggleButton> entry : viewButtons.entrySet()) {
            boolean selected = entry.getKey().equals(view);
            entry.getValue().setSelected(selected);
            entry.getValue().setForeground(selected ? Theme.ACCENT_BRIGHT : Theme.TEXT_MUTED);
        }
        dashboardPanel.setActive("dashboard".equals(view));
        filePanel.setActive("files".equals(view));
    }

    private void onActiveSessionChanged() {
        ConnectionDto active = workspace.activeConnection();
        sidebar.setActiveConnectionId(active == null ? null : active.id());
        composer.refreshAvailability();
        chatPanel.refreshSessionState();
        SshTerminalSession session = workspace.activeSession();
        boolean hasSession = session != null;
        viewBar.setVisible(hasSession);
        dashboardPanel.setSession(session);
        filePanel.setSession(session);
        if (!hasSession) {
            if (!"terminal".equals(currentView)) {
                showView("terminal");
            }
        } else if ("dashboard".equals(currentView)) {
            dashboardPanel.setActive(true);
        } else if ("files".equals(currentView)) {
            filePanel.setActive(true);
        }
        setTitle(active == null ? "Lshell · SSH 智能工作台"
                : "Lshell · " + active.name() + " — " + active.username() + "@" + active.host());
    }

    // ---- Shortcuts & lifecycle -------------------------------------------------------------

    private void installShortcuts() {
        JComponent rootPane = getRootPane();
        rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_N, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()),
                "lshell.new-connection");
        rootPane.getActionMap().put("lshell.new-connection", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                newConnection();
            }
        });
        rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()),
                "lshell.settings");
        rootPane.getActionMap().put("lshell.settings", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                openSettings();
            }
        });
    }

    private void shutdown() {
        try {
            composer.dispose();
            chatPanel.dispose();
            workspace.closeAll();
            context.shutdown();
        } catch (RuntimeException ex) {
            // Best-effort cleanup before exit.
        } finally {
            dispose();
            System.exit(0);
        }
    }

    private static BufferedImage buildAppIcon() {
        int size = 64;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = image.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            java.awt.geom.RoundRectangle2D shape = new java.awt.geom.RoundRectangle2D.Float(4, 4, 56, 56, 18, 18);
            g2.setPaint(new java.awt.GradientPaint(4, 4, new Color(0x22d3ee), 60, 60, new Color(0x6366f1)));
            g2.fill(shape);
            g2.setColor(new Color(4, 18, 31));
            g2.setStroke(new java.awt.BasicStroke(5f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
            g2.drawLine(18, 20, 30, 31);
            g2.drawLine(30, 31, 18, 42);
            g2.drawLine(36, 43, 47, 43);
        } finally {
            g2.dispose();
        }
        return image;
    }

    private static String errorMessage(Throwable ex) {
        Throwable current = ex;
        if (current instanceof ExecutionException && current.getCause() != null) {
            current = current.getCause();
        }
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }
}

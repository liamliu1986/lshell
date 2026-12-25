package com.scterm.ui;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.SftpProgressMonitor;
import com.scterm.monitor.SystemMetricsCollector;
import com.scterm.ssh.SshTerminalSession;
import com.scterm.transfer.RemoteScriptUploadPlan;
import com.scterm.transfer.RemoteScriptUploadResult;
import com.scterm.transfer.RemoteScriptUploadService;
import com.scterm.transfer.RemoteScriptUploads;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Image;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Vector;
import java.util.function.Consumer;

/**
 * SFTP file browser for the active SSH session: navigate remote directories,
 * preview text/image files, download files and upload local files.
 */
public class FileManagerPanel extends JPanel {

    private static final int PREVIEW_TEXT_LIMIT = 256 * 1024;
    private static final long PREVIEW_IMAGE_LIMIT = 5L * 1024 * 1024;
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final AppContext context;
    private final TerminalWorkspace workspace;
    private final ToastStack toasts;
    private final Object sftpLock = new Object();

    private ChannelSftp sftp;
    private String sftpSessionId;
    private SshTerminalSession session;
    private String currentPath;
    private boolean pathConfirmed;
    private boolean pathPinned;
    private boolean active;
    private boolean busy;

    private final JLabel connectionLabel = Widgets.label("未连接", 12, Theme.TEXT_MUTED);
    private final JTextField pathField = Widgets.textField("远程路径，例如 /var/log");
    private final DefaultTableModel model = new DefaultTableModel(new Object[]{"名称", "大小", "修改时间", "权限"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = new JTable(model);
    private final JButton upBtn;
    private final JButton refreshBtn;
    private final JButton viewBtn;
    private final JButton downloadBtn;
    private final JButton uploadBtn;
    private final JLabel statusLabel = Widgets.label("连接服务器后可浏览远程文件", 11.5f, Theme.TEXT_FAINT);
    private final JProgressBar progress = new JProgressBar(0, 100);
    private final List<RemoteEntry> entries = new ArrayList<>();

    private record RemoteEntry(String name, String path, boolean dir, long size, long modified,
                               String permissions, boolean link) {
    }

    private record DirListing(String path, String home, List<RemoteEntry> entries) {
    }

    private record PreviewData(String kind, String text, byte[] imageBytes, long size, boolean truncated) {
    }

    public FileManagerPanel(AppContext context, TerminalWorkspace workspace, ToastStack toasts) {
        super(new BorderLayout());
        this.context = context;
        this.workspace = workspace;
        this.toasts = toasts;
        setOpaque(true);
        setBackground(Theme.BG_ROOT);

        // ---- Header ----
        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setOpaque(true);
        header.setBackground(Theme.BG_PANEL);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER),
                BorderFactory.createEmptyBorder(9, 14, 9, 12)));
        JPanel headerLeft = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 8, 0));
        headerLeft.add(new JLabel(Icons.of("folder", 17, Theme.ACCENT)));
        headerLeft.add(Widgets.boldLabel("文件管理", 14, Theme.TEXT));
        headerLeft.add(Widgets.label("·", 12, Theme.TEXT_FAINT));
        headerLeft.add(connectionLabel);
        header.add(headerLeft, BorderLayout.WEST);
        JLabel hint = Widgets.label("SFTP · 双击文件夹进入，双击文件预览", 11.5f, Theme.TEXT_FAINT);
        header.add(hint, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        // ---- Toolbar + path row ----
        JPanel north = Widgets.transparent(null);
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.setBorder(BorderFactory.createEmptyBorder(10, 14, 8, 14));

        JPanel toolbar = Widgets.transparent(new BorderLayout(8, 0));
        JPanel pathRow = Widgets.transparent(new BorderLayout(8, 0));
        upBtn = Widgets.secondaryButton("上一级", Icons.of("arrow-left", 13, Theme.TEXT_SOFT));
        upBtn.addActionListener(e -> goUp());
        refreshBtn = Widgets.secondaryButton("刷新", Icons.of("refresh", 13, Theme.TEXT_SOFT));
        refreshBtn.addActionListener(e -> loadDirectory(currentPath, pathConfirmed, pathPinned));
        pathField.setFont(Theme.mono(12.5f));
        pathField.addActionListener(e -> navigateFromField());
        JButton goBtn = Widgets.secondaryButton("转到", Icons.of("arrow-right", 13, Theme.TEXT_SOFT));
        goBtn.addActionListener(e -> navigateFromField());
        JPanel pathLeft = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 6, 0));
        pathLeft.add(upBtn);
        pathLeft.add(refreshBtn);
        pathRow.add(pathLeft, BorderLayout.WEST);
        pathRow.add(pathField, BorderLayout.CENTER);
        pathRow.add(goBtn, BorderLayout.EAST);

        viewBtn = Widgets.secondaryButton("查看", Icons.of("eye", 13, Theme.TEXT_SOFT));
        viewBtn.addActionListener(e -> previewSelected());
        downloadBtn = Widgets.secondaryButton("下载", Icons.of("download", 13, Theme.TEXT_SOFT));
        downloadBtn.addActionListener(e -> downloadSelected());
        uploadBtn = Widgets.primaryButton("上传文件", Icons.of("upload", 13, new Color(0x04121f)));
        uploadBtn.addActionListener(e -> chooseAndUpload());
        JPanel actionsRight = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actionsRight.add(viewBtn);
        actionsRight.add(downloadBtn);
        actionsRight.add(uploadBtn);
        toolbar.add(pathRow, BorderLayout.CENTER);
        toolbar.add(actionsRight, BorderLayout.EAST);

        toolbar.setAlignmentX(Component.LEFT_ALIGNMENT);
        pathRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        pathRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        toolbar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        north.add(toolbar);
        add(north, BorderLayout.NORTH);

        // ---- Table ----
        table.setFont(Theme.ui(12.5f));
        table.setForeground(Theme.TEXT);
        table.setBackground(Theme.BG_CARD);
        table.setSelectionBackground(new Color(0x1d3556));
        table.setSelectionForeground(Color.WHITE);
        table.setRowHeight(28);
        table.setShowVerticalLines(false);
        table.setShowHorizontalLines(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getTableHeader().setFont(Theme.uiBold(11.5f));
        table.getTableHeader().setBackground(Theme.BG_PANEL);
        table.getTableHeader().setForeground(Theme.TEXT_MUTED);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setPreferredSize(new Dimension(100, 30));
        table.setDefaultRenderer(Object.class, new FileTableCellRenderer());
        table.getColumnModel().getColumn(0).setPreferredWidth(420);
        table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(2).setPreferredWidth(140);
        table.getColumnModel().getColumn(3).setPreferredWidth(100);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateActionState();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int row = table.rowAtPoint(e.getPoint());
                    if (row >= 0 && row < entries.size()) {
                        RemoteEntry entry = entries.get(row);
                        if (entry.dir()) {
                            loadDirectory(entry.path(), true, true);
                        } else {
                            previewEntry(entry);
                        }
                    }
                }
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createEmptyBorder(0, 14, 8, 14),
                BorderFactory.createLineBorder(Theme.BORDER)));
        scroll.getViewport().setBackground(Theme.BG_CARD);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        Widgets.styleScrollBar(scroll.getVerticalScrollBar());
        add(scroll, BorderLayout.CENTER);

        // ---- Footer ----
        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setOpaque(true);
        footer.setBackground(Theme.BG_PANEL);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER),
                BorderFactory.createEmptyBorder(7, 14, 7, 14)));
        footer.add(statusLabel, BorderLayout.CENTER);
        progress.setStringPainted(true);
        progress.setVisible(false);
        progress.setForeground(Theme.ACCENT);
        progress.setBackground(Theme.BG_INPUT);
        progress.setFont(Theme.ui(11f));
        progress.setPreferredSize(new Dimension(220, 18));
        footer.add(progress, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);

        updateActionState();
    }

    // ---- Session / lifecycle ----------------------------------------------------------------

    public void setSession(SshTerminalSession session) {
        if (this.session != null && session != null && this.session.id().equals(session.id())) {
            return;
        }
        closeSftp();
        this.session = session;
        this.currentPath = null;
        this.pathConfirmed = false;
        this.pathPinned = false;
        this.busy = false;
        entries.clear();
        model.setRowCount(0);
        if (session == null) {
            connectionLabel.setText("未连接");
            connectionLabel.setForeground(Theme.TEXT_MUTED);
            pathField.setText("");
            statusLabel.setText("连接服务器后可浏览远程文件");
            statusLabel.setForeground(Theme.TEXT_FAINT);
            updateActionState();
        } else {
            connectionLabel.setText(session.getName());
            connectionLabel.setForeground(Theme.TEXT_SOFT);
            statusLabel.setText("准备连接 SFTP…");
            statusLabel.setForeground(Theme.TEXT_FAINT);
            final SshTerminalSession boundSession = session;
            session.addCwdListener(cwd -> onTerminalWorkingDirectoryChanged(boundSession, cwd));
            if (active) {
                String initialCwd = session.currentWorkingDirectory();
                loadDirectory(resolveInitialRemoteDir(initialCwd), isKnownRemoteDir(initialCwd), false);
            }
        }
    }

    public void setActive(boolean active) {
        this.active = active;
        if (active) {
            SshTerminalSession current = workspace.activeSession();
            if (current != null && (session == null || !session.id().equals(current.id()))) {
                setSession(current);
            }
            if (session != null && currentPath == null && !busy) {
                String initialCwd = session.currentWorkingDirectory();
                loadDirectory(resolveInitialRemoteDir(initialCwd), isKnownRemoteDir(initialCwd), false);
            }
        } else {
            hideProgress();
        }
    }

    public void refreshNow() {
        if (session != null) {
            loadDirectory(currentPath, pathConfirmed, pathPinned);
        }
    }

    private void onTerminalWorkingDirectoryChanged(SshTerminalSession source, String cwd) {
        SwingUtilities.invokeLater(() -> {
            if (session != source || session == null || cwd == null || cwd.isBlank() || busy || !active) {
                return;
            }
            if (pathPinned && currentPath != null) {
                // 用户已经手动浏览/固定过目录，不抢导航；只在状态中提示终端目录已变化。
                if (!cwd.equals(currentPath)) {
                    statusLabel.setForeground(Theme.AMBER);
                    statusLabel.setText("终端当前目录已变为 " + cwd + "；文件面板仍停留在 " + currentPath);
                }
                return;
            }
            loadDirectory(cwd, true, false);
        });
    }

    static String resolveInitialRemoteDir(String reportedCwd) {
        return isKnownRemoteDir(reportedCwd) ? reportedCwd : null;
    }

    static boolean isKnownRemoteDir(String reportedCwd) {
        return reportedCwd != null && !reportedCwd.isBlank() && reportedCwd.startsWith("/");
    }

    static boolean requiresUploadConfirmation(boolean pathConfirmed, String currentPath) {
        return !pathConfirmed || !isKnownRemoteDir(currentPath);
    }

    private void closeSftp() {
        synchronized (sftpLock) {
            if (sftp != null) {
                try {
                    sftp.disconnect();
                } catch (Exception ignored) {
                    // ignore
                }
                sftp = null;
            }
            sftpSessionId = null;
        }
    }

    private ChannelSftp ensureSftp(SshTerminalSession target) throws Exception {
        synchronized (sftpLock) {
            if (sftp != null && sftp.isConnected() && target.id().equals(sftpSessionId)) {
                return sftp;
            }
            if (sftp != null) {
                try {
                    sftp.disconnect();
                } catch (Exception ignored) {
                    // ignore
                }
                sftp = null;
            }
            if (target.isTerminated() || !target.sshSession().isConnected()) {
                throw new IllegalStateException("SSH 会话已断开");
            }
            ChannelSftp channel = (ChannelSftp) target.sshSession().openChannel("sftp");
            channel.connect(10_000);
            sftp = channel;
            sftpSessionId = target.id();
            return channel;
        }
    }

    // ---- Directory listing -----------------------------------------------------------------

    private void navigateFromField() {
        String text = pathField.getText() == null ? "" : pathField.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        String base;
        if (text.startsWith("/")) {
            base = "/";
        } else if (text.equals("~") || text.startsWith("~/")) {
            if (currentPath == null) {
                loadDirectory(null, false, false);
                return;
            }
            base = currentPath;
        } else {
            base = currentPath == null ? "/" : currentPath;
        }
        String target;
        if (text.startsWith("/")) {
            target = normalizeRemote(text);
        } else if (text.equals("~") || text.startsWith("~/")) {
            // Resolve against SFTP home in background (handled by passing special marker).
            loadDirectoryByInput(text);
            return;
        } else {
            target = normalizeRemote(base + "/" + text);
        }
        loadDirectory(target, true, true);
    }

    private void loadDirectoryByInput(String input) {
        if (session == null || busy) {
            return;
        }
        final SshTerminalSession target = session;
        busy = true;
        updateActionState();
        statusLabel.setText("正在读取目录…");
        statusLabel.setForeground(Theme.TEXT_MUTED);
        new SwingWorker<DirListing, Void>() {
            @Override
            protected DirListing doInBackground() throws Exception {
                ChannelSftp channel = ensureSftp(target);
                String home = channel.pwd();
                String resolved;
                if (input.equals("~")) {
                    resolved = home;
                } else {
                    resolved = normalizeRemote(home + "/" + input.substring(2));
                }
                return listDirectory(channel, resolved, home);
            }

            @Override
            protected void done() {
                busy = false;
                if (session != target) {
                    return;
                }
                try {
                    applyListing(get(), true, true);
                } catch (Exception ex) {
                    handleError("读取目录失败", ex);
                }
            }
        }.execute();
    }

    private void goUp() {
        if (currentPath == null) {
            return;
        }
        String parent = parentRemote(currentPath);
        loadDirectory(parent, true, true);
    }

    private void loadDirectory(String path, boolean confirmed, boolean pinned) {
        if (session == null || busy) {
            return;
        }
        final SshTerminalSession target = session;
        final String requested = path;
        final boolean requestedConfirmed = confirmed;
        final boolean requestedPinned = pinned;
        busy = true;
        updateActionState();
        statusLabel.setText("正在读取目录…");
        statusLabel.setForeground(Theme.TEXT_MUTED);
        new SwingWorker<DirListing, Void>() {
            @Override
            protected DirListing doInBackground() throws Exception {
                ChannelSftp channel = ensureSftp(target);
                String home = channel.pwd();
                String resolved;
                if (requested == null || requested.isBlank()) {
                    resolved = home;
                } else if (requested.equals("~")) {
                    resolved = home;
                } else if (requested.startsWith("~/")) {
                    resolved = normalizeRemote(home + "/" + requested.substring(2));
                } else {
                    resolved = normalizeRemote(requested);
                    if (!resolved.startsWith("/")) {
                        resolved = normalizeRemote(home + "/" + resolved);
                    }
                }
                return listDirectory(channel, resolved, home);
            }

            @Override
            protected void done() {
                busy = false;
                if (session != target) {
                    return;
                }
                try {
                    applyListing(get(), requestedConfirmed, requestedPinned);
                } catch (Exception ex) {
                    handleError("读取目录失败", ex);
                }
            }
        }.execute();
    }

    @SuppressWarnings("unchecked")
    private DirListing listDirectory(ChannelSftp channel, String path, String home) throws Exception {
        SftpATTRS attrs = channel.stat(path);
        if (!attrs.isDir()) {
            throw new IllegalStateException("不是目录：" + path);
        }
        Vector<ChannelSftp.LsEntry> raw = channel.ls(path);
        List<RemoteEntry> list = new ArrayList<>();
        for (ChannelSftp.LsEntry item : raw) {
            String name = item.getFilename();
            if (".".equals(name) || "..".equals(name)) {
                continue;
            }
            SftpATTRS a = item.getAttrs();
            String childPath = "/".equals(path) ? "/" + name : path + "/" + name;
            boolean isLink = a.isLink();
            boolean isDir = a.isDir();
            if (isLink) {
                try {
                    isDir = channel.stat(childPath).isDir();
                } catch (Exception ignored) {
                    isDir = false;
                }
            }
            list.add(new RemoteEntry(name, childPath, isDir, a.getSize(), a.getMTime(),
                    a.getPermissionsString(), isLink));
        }
        list.sort(Comparator.comparing((RemoteEntry e) -> !e.dir())
                .thenComparing(e -> e.name().toLowerCase(Locale.ROOT)));
        return new DirListing(path, home, list);
    }

    private void applyListing(DirListing listing, boolean confirmed, boolean pinned) {
        currentPath = listing.path();
        pathConfirmed = confirmed;
        pathPinned = pinned;
        pathField.setText(currentPath);
        entries.clear();
        entries.addAll(listing.entries());
        model.setRowCount(0);
        int dirs = 0;
        int files = 0;
        for (RemoteEntry entry : entries) {
            if (entry.dir()) {
                dirs++;
            } else {
                files++;
            }
            model.addRow(new Object[]{
                    entry.name(),
                    entry.dir() ? "—" : SystemMetricsCollector.formatBytes(entry.size()),
                    TIME_FORMAT.format(Instant.ofEpochSecond(entry.modified())),
                    entry.permissions()
            });
        }
        if (!confirmed) {
            statusLabel.setForeground(Theme.AMBER);
            statusLabel.setText("当前显示 SFTP 初始目录 " + currentPath
                    + "；终端 Shell 目录未知，上传前需要你确认该目标。");
        } else {
            statusLabel.setForeground(Theme.TEXT_FAINT);
            statusLabel.setText("共 " + entries.size() + " 项（" + dirs + " 个目录，" + files + " 个文件）· " + currentPath);
        }
        table.clearSelection();
        updateActionState();
    }

    private void handleError(String prefix, Exception ex) {
        String message = rootMessage(ex);
        statusLabel.setText(prefix + "：" + message);
        statusLabel.setForeground(Theme.RED);
        updateActionState();
    }

    // ---- Selection & actions ---------------------------------------------------------------

    private RemoteEntry selectedEntry() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= entries.size()) {
            return null;
        }
        return entries.get(table.convertRowIndexToModel(row));
    }

    private void updateActionState() {
        boolean hasSession = session != null && !session.isTerminated();
        boolean idle = hasSession && !busy;
        upBtn.setEnabled(idle && currentPath != null && !"/".equals(currentPath));
        refreshBtn.setEnabled(idle);
        uploadBtn.setEnabled(idle && currentPath != null);
        RemoteEntry selected = selectedEntry();
        viewBtn.setEnabled(idle && selected != null && !selected.dir());
        downloadBtn.setEnabled(idle && selected != null && !selected.dir());
        pathField.setEnabled(hasSession && !busy);
    }

    private void previewSelected() {
        RemoteEntry entry = selectedEntry();
        if (entry == null || entry.dir()) {
            return;
        }
        previewEntry(entry);
    }

    private void previewEntry(RemoteEntry entry) {
        if (session == null || busy) {
            return;
        }
        final SshTerminalSession target = session;
        busy = true;
        updateActionState();
        statusLabel.setText("正在读取 " + entry.name() + "…");
        statusLabel.setForeground(Theme.TEXT_MUTED);
        new SwingWorker<PreviewData, Void>() {
            @Override
            protected PreviewData doInBackground() throws Exception {
                ChannelSftp channel = ensureSftp(target);
                String lower = entry.name().toLowerCase(Locale.ROOT);
                boolean maybeImage = lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                        || lower.endsWith(".gif") || lower.endsWith(".bmp");
                if (maybeImage && entry.size() > 0 && entry.size() <= PREVIEW_IMAGE_LIMIT) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    try (InputStream in = channel.get(entry.path())) {
                        in.transferTo(out);
                    }
                    byte[] bytes = out.toByteArray();
                    BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
                    if (image != null) {
                        return new PreviewData("image", null, bytes, bytes.length, false);
                    }
                    // Not a decodable image: fall through to text preview of the downloaded bytes.
                    String text = decodeTextPreview(bytes, bytes.length);
                    return new PreviewData(text == null ? "binary" : "text", text, null, bytes.length,
                            bytes.length > PREVIEW_TEXT_LIMIT);
                }
                byte[] buffer = new byte[PREVIEW_TEXT_LIMIT + 1];
                int total = 0;
                try (InputStream in = channel.get(entry.path())) {
                    while (total < buffer.length) {
                        int read = in.read(buffer, total, buffer.length - total);
                        if (read < 0) {
                            break;
                        }
                        total += read;
                    }
                }
                boolean truncated = total > PREVIEW_TEXT_LIMIT || entry.size() > PREVIEW_TEXT_LIMIT;
                byte[] data = java.util.Arrays.copyOf(buffer, Math.min(total, PREVIEW_TEXT_LIMIT));
                String text = decodeTextPreview(data, total);
                return new PreviewData(text == null ? "binary" : "text", text, null, entry.size(), truncated);
            }

            @Override
            protected void done() {
                busy = false;
                if (session != target) {
                    return;
                }
                try {
                    PreviewData data = get();
                    showPreviewDialog(entry.name(), data);
                    statusLabel.setText("已预览 " + entry.name());
                    statusLabel.setForeground(Theme.TEXT_FAINT);
                } catch (Exception ex) {
                    handleError("预览失败", ex);
                }
                updateActionState();
            }
        }.execute();
    }

    private static String decodeTextPreview(byte[] data, int rawTotal) {
        if (data == null || data.length == 0) {
            return "";
        }
        for (byte b : data) {
            if (b == 0) {
                return null;
            }
        }
        String text = new String(data, StandardCharsets.UTF_8);
        int bad = 0;
        for (int i = 0; i < Math.min(text.length(), 4000); i++) {
            char c = text.charAt(i);
            if (c == '\uFFFD') {
                bad++;
            }
        }
        if (bad > Math.max(3, Math.min(text.length(), 4000) / 20)) {
            return null;
        }
        return text;
    }

    private void showPreviewDialog(String name, PreviewData data) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(this), "查看 - " + name, JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        JPanel header = Widgets.transparent(new BorderLayout());
        header.add(Widgets.boldLabel(name, 14, Theme.TEXT), BorderLayout.WEST);
        JLabel meta = Widgets.label(SystemMetricsCollector.formatBytes(data.size())
                + (data.truncated() ? " · 仅预览前 " + SystemMetricsCollector.formatBytes(PREVIEW_TEXT_LIMIT) : ""),
                11.5f, Theme.TEXT_FAINT);
        header.add(meta, BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);

        if ("image".equals(data.kind())) {
            BufferedImage image = null;
            try {
                image = ImageIO.read(new ByteArrayInputStream(data.imageBytes()));
            } catch (Exception ignored) {
                // handled below
            }
            if (image != null) {
                int maxW = 960;
                int maxH = 620;
                int w = image.getWidth();
                int h = image.getHeight();
                if (w > maxW || h > maxH) {
                    double scale = Math.min((double) maxW / w, (double) maxH / h);
                    w = Math.max(1, (int) Math.round(w * scale));
                    h = Math.max(1, (int) Math.round(h * scale));
                    Image scaled = image.getScaledInstance(w, h, Image.SCALE_SMOOTH);
                    JLabel imageLabel = new JLabel(new javax.swing.ImageIcon(scaled));
                    imageLabel.setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 0));
                    JPanel wrap = Widgets.transparent(new BorderLayout());
                    wrap.add(imageLabel, BorderLayout.CENTER);
                    root.add(wrap, BorderLayout.CENTER);
                } else {
                    JLabel imageLabel = new JLabel(new javax.swing.ImageIcon(image));
                    imageLabel.setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 0));
                    JPanel wrap = Widgets.transparent(new BorderLayout());
                    wrap.add(imageLabel, BorderLayout.CENTER);
                    root.add(wrap, BorderLayout.CENTER);
                }
            } else {
                JTextArea area = previewArea("无法解析图片内容，请下载后使用图片查看器打开。");
                root.add(new JScrollPane(area), BorderLayout.CENTER);
            }
        } else if ("text".equals(data.kind())) {
            JTextArea area = previewArea(data.text());
            JScrollPane scroll = new JScrollPane(area);
            scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
            scroll.getViewport().setBackground(Theme.BG_CODE);
            scroll.setPreferredSize(new Dimension(820, 520));
            Widgets.styleScrollBar(scroll.getVerticalScrollBar());
            Widgets.styleScrollBar(scroll.getHorizontalScrollBar());
            root.add(scroll, BorderLayout.CENTER);
        } else {
            JPanel center = Widgets.transparent(new BorderLayout(0, 8));
            center.setBorder(BorderFactory.createEmptyBorder(30, 10, 30, 10));
            JLabel icon = new JLabel(Icons.of("alert", 24, Theme.AMBER));
            icon.setHorizontalAlignment(JLabel.CENTER);
            center.add(icon, BorderLayout.NORTH);
            JLabel message = Widgets.label("这是二进制文件，无法以文本预览，请下载后查看。", 13, Theme.TEXT_SOFT);
            message.setHorizontalAlignment(JLabel.CENTER);
            center.add(message, BorderLayout.CENTER);
            center.setPreferredSize(new Dimension(460, 150));
            root.add(center, BorderLayout.CENTER);
        }

        JButton close = Widgets.primaryButton("关闭", null);
        close.addActionListener(e -> dialog.dispose());
        JPanel footer = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 6));
        footer.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        footer.add(close);
        root.add(footer, BorderLayout.SOUTH);
        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private static JTextArea previewArea(String text) {
        JTextArea area = new JTextArea(text == null ? "" : text);
        area.setEditable(false);
        area.setFont(Theme.mono(12.5f));
        area.setForeground(Theme.TEXT);
        area.setBackground(Theme.BG_CODE);
        area.setCaretColor(Theme.TEXT);
        area.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        area.setLineWrap(false);
        area.setCaretPosition(0);
        return area;
    }

    // ---- Upload / download -----------------------------------------------------------------

    /** Opens the remote directory browser for the same live session used by script upload. */
    public String chooseScriptDirectory(SshTerminalSession target, String initialPath) {
        if (target == null || target.isTerminated()) {
            throw new IllegalStateException("目标 SSH 会话不存在或已断开");
        }
        if (session != target) {
            setSession(target);
        }
        try {
            ChannelSftp channel = ensureSftp(target);
            String base = initialPath == null || initialPath.isBlank() ? currentPath : initialPath;
            return ScriptDirectoryChooser.show(this, channel, base == null ? "/" : base);
        } catch (Exception ex) {
            throw new IllegalStateException("打开远程目录浏览器失败：" + rootMessage(ex), ex);
        }
    }

    /**
     * Uploads in-memory script content through the SFTP channel owned by this panel's session.
     * The panel remains the single owner/cache of that SFTP channel.
     */
    public void uploadScriptText(SshTerminalSession target, RemoteScriptUploadPlan plan, String content,
                                 Consumer<RemoteScriptUploadResult> onSuccess,
                                 Consumer<Exception> onError) {
        if (target == null || target.isTerminated()) {
            onError.accept(new IllegalStateException("目标 SSH 会话不存在或已断开"));
            return;
        }
        if (busy) {
            onError.accept(new IllegalStateException("文件面板正在处理其他传输任务"));
            return;
        }
        if (session != target) {
            setSession(target);
        }
        busy = true;
        updateActionState();
        showProgress("准备上传脚本…", 0);
        new SwingWorker<RemoteScriptUploadResult, Void>() {
            @Override
            protected RemoteScriptUploadResult doInBackground() throws Exception {
                ChannelSftp channel = ensureSftp(target);
                return RemoteScriptUploadService.uploadText(channel, plan, content);
            }

            @Override
            protected void done() {
                busy = false;
                hideProgress();
                try {
                    RemoteScriptUploadResult result = get();
                    currentPath = RemoteScriptUploads.normalizeDirectory(plan.remoteDirectory());
                    pathConfirmed = true;
                    pathPinned = true;
                    pathField.setText(currentPath);
                    statusLabel.setText("已上传脚本：" + result.remotePath());
                    statusLabel.setForeground(Theme.TEXT_SOFT);
                    updateActionState();
                    loadDirectory(currentPath, true, true);
                    onSuccess.accept(result);
                } catch (Exception ex) {
                    Exception error = ex instanceof java.util.concurrent.ExecutionException ee
                            && ee.getCause() instanceof Exception cause ? cause : ex;
                    statusLabel.setText("脚本上传失败：" + rootMessage(error));
                    statusLabel.setForeground(Theme.RED);
                    updateActionState();
                    onError.accept(error);
                }
            }
        }.execute();
    }

    private void chooseAndUpload() {
        if (session == null || busy) {
            return;
        }
        if (requiresUploadConfirmation(pathConfirmed, currentPath)) {
            String target = currentPath == null ? "未知远程目录" : currentPath;
            int choice = JOptionPane.showConfirmDialog(this,
                    "终端尚未确认当前 Shell 目录。\n本次文件将上传到文件面板当前目录：\n" + target
                            + "\n\n请确认这就是目标目录；如不确定，请先取消并在路径栏输入或浏览正确目录。",
                    "确认上传目标目录", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.OK_OPTION) {
                statusLabel.setText("已取消上传；请先确认或选择远程目录。");
                statusLabel.setForeground(Theme.TEXT_MUTED);
                return;
            }
            pathConfirmed = true;
            pathPinned = true;
            updateActionState();
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择要上传到 " + currentPath + " 的文件");
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File[] files = chooser.getSelectedFiles();
        if (files == null || files.length == 0) {
            File single = chooser.getSelectedFile();
            if (single != null) {
                files = new File[]{single};
            }
        }
        if (files == null || files.length == 0) {
            return;
        }
        startUpload(files);
    }

    private void startUpload(File[] files) {
        final SshTerminalSession target = session;
        final String remoteDir = currentPath;
        if (target == null || remoteDir == null) {
            return;
        }
        final File[] uploadFiles = files.clone();
        busy = true;
        updateActionState();
        showProgress("准备上传…", 0);
        new SwingWorker<Integer, Object[]>() {
            @Override
            protected Integer doInBackground() throws Exception {
                ChannelSftp channel = ensureSftp(target);
                int done = 0;
                for (int i = 0; i < uploadFiles.length; i++) {
                    File file = uploadFiles[i];
                    String label = "上传 (" + (i + 1) + "/" + uploadFiles.length + ") " + file.getName();
                    publish(new Object[]{label, 0});
                    long total = Math.max(1, file.length());
                    ProgressMonitor monitor = new ProgressMonitor(label, total, (bytes, max, text) ->
                            publish(new Object[]{text, (int) Math.min(100, bytes * 100 / Math.max(1, max))}));
                    String remotePath = "/".equals(remoteDir) ? "/" + file.getName() : remoteDir + "/" + file.getName();
                    try (InputStream in = new FileInputStream(file)) {
                        channel.put(in, remotePath, monitor, ChannelSftp.OVERWRITE);
                    }
                    done++;
                }
                return done;
            }

            @Override
            protected void process(List<Object[]> chunks) {
                if (chunks.isEmpty()) {
                    return;
                }
                Object[] last = chunks.get(chunks.size() - 1);
                showProgress((String) last[0], (Integer) last[1]);
            }

            @Override
            protected void done() {
                busy = false;
                try {
                    int count = get();
                    hideProgress();
                    toasts.success("已上传 " + count + " 个文件到 " + remoteDir);
                    loadDirectory(remoteDir, true, true);
                } catch (Exception ex) {
                    hideProgress();
                    toasts.error("上传失败：" + rootMessage(ex));
                    statusLabel.setText("上传失败：" + rootMessage(ex));
                    statusLabel.setForeground(Theme.RED);
                    updateActionState();
                }
            }
        }.execute();
    }

    private void downloadSelected() {
        RemoteEntry entry = selectedEntry();
        if (entry == null || entry.dir() || session == null || busy) {
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("保存到本地");
        chooser.setSelectedFile(new File(entry.name()));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File targetFile = chooser.getSelectedFile();
        if (targetFile == null) {
            return;
        }
        startDownload(entry, targetFile);
    }

    private void startDownload(RemoteEntry entry, File targetFile) {
        final SshTerminalSession target = session;
        if (target == null) {
            return;
        }
        busy = true;
        updateActionState();
        showProgress("准备下载 " + entry.name() + "…", 0);
        new SwingWorker<Long, Object[]>() {
            @Override
            protected Long doInBackground() throws Exception {
                ChannelSftp channel = ensureSftp(target);
                long total = Math.max(1, entry.size());
                ProgressMonitor monitor = new ProgressMonitor("下载 " + entry.name(), total, (bytes, max, text) ->
                        publish(new Object[]{text, (int) Math.min(100, bytes * 100 / Math.max(1, max))}));
                try (InputStream in = channel.get(entry.path());
                     OutputStream out = new FileOutputStream(targetFile)) {
                    byte[] buffer = new byte[32 * 1024];
                    long transferred = 0;
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        out.write(buffer, 0, read);
                        transferred += read;
                        monitor.count(read);
                    }
                    return transferred;
                }
            }

            @Override
            protected void process(List<Object[]> chunks) {
                if (chunks.isEmpty()) {
                    return;
                }
                Object[] last = chunks.get(chunks.size() - 1);
                showProgress((String) last[0], (Integer) last[1]);
            }

            @Override
            protected void done() {
                busy = false;
                try {
                    long bytes = get();
                    hideProgress();
                    statusLabel.setText("已下载 " + entry.name() + " 到 " + targetFile.getAbsolutePath());
                    statusLabel.setForeground(Theme.TEXT_FAINT);
                    toasts.success("已下载 " + entry.name() + "（" + SystemMetricsCollector.formatBytes(bytes) + "）");
                } catch (Exception ex) {
                    hideProgress();
                    try {
                        Files.deleteIfExists(targetFile.toPath());
                    } catch (Exception ignored) {
                        // ignore partial cleanup failure
                    }
                    toasts.error("下载失败：" + rootMessage(ex));
                    statusLabel.setText("下载失败：" + rootMessage(ex));
                    statusLabel.setForeground(Theme.RED);
                }
                updateActionState();
            }
        }.execute();
    }

    private void showProgress(String text, int percent) {
        progress.setVisible(true);
        progress.setValue(Math.max(0, Math.min(100, percent)));
        progress.setString(percent + "%");
        statusLabel.setText(text);
        statusLabel.setForeground(Theme.ACCENT);
    }

    private void hideProgress() {
        progress.setVisible(false);
    }

    // ---- Path helpers ----------------------------------------------------------------------

    static String normalizeRemote(String path) {
        if (path == null || path.isBlank()) {
            return "/";
        }
        String p = path.replace('\\', '/');
        boolean absolute = p.startsWith("/");
        String[] parts = p.split("/");
        java.util.ArrayDeque<String> stack = new java.util.ArrayDeque<>();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (!stack.isEmpty()) {
                    stack.removeLast();
                }
                continue;
            }
            stack.addLast(part);
        }
        String joined = String.join("/", stack);
        if (absolute) {
            return "/" + joined;
        }
        return joined.isEmpty() ? "." : joined;
    }

    static String parentRemote(String path) {
        if (path == null || "/".equals(path) || path.isEmpty()) {
            return "/";
        }
        String normalized = normalizeRemote(path);
        int idx = normalized.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return normalized.substring(0, idx);
    }

    private static String rootMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    private interface ProgressCallback {
        void onProgress(long bytes, long max, String text);
    }

    private static final class ProgressMonitor implements SftpProgressMonitor {
        private final String text;
        private final long max;
        private final ProgressCallback callback;
        private long count;

        ProgressMonitor(String text, long max, ProgressCallback callback) {
            this.text = text;
            this.max = max;
            this.callback = callback;
        }

        @Override
        public void init(int op, String src, String dest, long max) {
            callback.onProgress(0, this.max, text);
        }

        @Override
        public boolean count(long count) {
            this.count += count;
            callback.onProgress(this.count, max, text);
            return true;
        }

        @Override
        public void end() {
            callback.onProgress(max, max, text);
        }
    }

    private final class FileTableCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (c instanceof JLabel label) {
                label.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 8));
                if (!isSelected) {
                    label.setBackground(Theme.BG_CARD);
                    label.setForeground(column == 0 ? Theme.TEXT : (column == 1 ? Theme.TEXT_MUTED : Theme.TEXT_FAINT));
                }
                if (column == 0) {
                    label.setFont(Theme.ui(12.5f));
                    int modelRow = row >= 0 ? table.convertRowIndexToModel(row) : -1;
                    if (modelRow >= 0 && modelRow < entries.size()) {
                        RemoteEntry entry = entries.get(modelRow);
                        String iconName = entry.dir() ? "folder" : (entry.link() ? "link" : "file");
                        label.setIcon(Icons.of(iconName, 15, entry.dir() ? Theme.ACCENT : Theme.TEXT_MUTED));
                        label.setIconTextGap(8);
                    } else {
                        label.setIcon(null);
                    }
                } else if (column == 1 || column == 3) {
                    label.setIcon(null);
                    label.setFont(Theme.mono(11.5f));
                } else {
                    label.setIcon(null);
                    label.setFont(Theme.ui(11.5f));
                }
            }
            return c;
        }
    }
}

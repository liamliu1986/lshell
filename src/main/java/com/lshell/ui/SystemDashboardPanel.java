package com.lshell.ui;

import com.lshell.monitor.SystemMetricsCollector;
import com.lshell.monitor.SystemMetricsCollector.DiskMount;
import com.lshell.monitor.SystemMetricsCollector.SystemMetrics;
import com.lshell.ssh.SshClientService;
import com.lshell.ssh.SshTerminalSession;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.util.List;
import java.util.function.Consumer;

/**
 * Live system resource dashboard for the active SSH session: CPU, memory,
 * network throughput and disk usage, refreshed every two seconds.
 */
public class SystemDashboardPanel extends JPanel {

    private static final int REFRESH_MS = 2000;

    private final AppContext context;
    private final TerminalWorkspace workspace;
    private final SshClientService ssh;
    private final SystemMetricsCollector collector = new SystemMetricsCollector();

    private final Timer timer;
    private SshTerminalSession session;
    private boolean active;
    private boolean busy;
    private boolean hasData;
    private SystemMetrics latestMetrics;
    private Consumer<String> collapsedSummaryListener;

    private final JLabel connectionLabel = Widgets.label("未连接", 12, Theme.TEXT_MUTED);
    private final JLabel statusLabel = Widgets.label("等待采集…", 11.5f, Theme.TEXT_FAINT);
    private final JLabel cpuValue = Widgets.boldLabel("--", 26, Theme.ACCENT);
    private final JLabel cpuSub = Widgets.label("负载 --", 11.5f, Theme.TEXT_MUTED);
    private final Meter cpuMeter = new Meter(Theme.ACCENT);
    private final JLabel memValue = Widgets.boldLabel("--", 26, Theme.INDIGO);
    private final JLabel memSub = Widgets.label("已用 -- / 总计 --", 11.5f, Theme.TEXT_MUTED);
    private final JLabel swapSub = Widgets.label("Swap --", 11.5f, Theme.TEXT_FAINT);
    private final Meter memMeter = new Meter(Theme.INDIGO);
    private final JLabel netDown = Widgets.boldLabel("↓ --", 20, Theme.GREEN);
    private final JLabel netUp = Widgets.boldLabel("↑ --", 20, Theme.ACCENT);
    private final JLabel netSub = Widgets.label("累计接收 -- · 发送 --", 11.5f, Theme.TEXT_MUTED);
    private final JLabel diskValue = Widgets.boldLabel("--", 26, Theme.AMBER);
    private final JLabel diskSub = Widgets.label("根目录 / 已用 -- / 总计 --", 11.5f, Theme.TEXT_MUTED);
    private final Meter diskMeter = new Meter(Theme.AMBER);
    private final JPanel mountsList = Widgets.transparent(null);
    private final JLabel mountsTitle = Widgets.boldLabel("磁盘挂载点", 12.5f, Theme.TEXT_SOFT);

    public SystemDashboardPanel(AppContext context, TerminalWorkspace workspace) {
        super(new BorderLayout());
        this.context = context;
        this.workspace = workspace;
        this.ssh = new SshClientService(context.properties);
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
        headerLeft.add(new JLabel(Icons.of("activity", 17, Theme.ACCENT)));
        headerLeft.add(Widgets.boldLabel("资源看板", 14, Theme.TEXT));
        headerLeft.add(Widgets.label("·", 12, Theme.TEXT_FAINT));
        headerLeft.add(connectionLabel);
        header.add(headerLeft, BorderLayout.WEST);

        JPanel headerRight = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        headerRight.add(statusLabel);
        JButton refresh = Widgets.secondaryButton("立即刷新", Icons.of("refresh", 13, Theme.TEXT_SOFT));
        refresh.addActionListener(e -> poll());
        headerRight.add(refresh);
        header.add(headerRight, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        // ---- Metric cards grid ----
        JPanel cards = new JPanel(new GridLayout(2, 2, 12, 12));
        cards.setOpaque(false);
        cards.setBorder(BorderFactory.createEmptyBorder(14, 14, 10, 14));
        cards.add(buildCpuCard());
        cards.add(buildMemoryCard());
        cards.add(buildNetworkCard());
        cards.add(buildDiskCard());

        // ---- Mount list card ----
        Widgets.CardPanel mountsCard = Widgets.card(Theme.BG_CARD, Theme.BORDER, 14);
        mountsCard.setLayout(new BorderLayout(0, 8));
        mountsCard.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        mountsCard.add(mountsTitle, BorderLayout.NORTH);
        mountsList.setLayout(new BoxLayout(mountsList, BoxLayout.Y_AXIS));
        mountsCard.add(mountsList, BorderLayout.CENTER);
        JPanel mountsWrap = Widgets.transparent(new BorderLayout());
        mountsWrap.setBorder(BorderFactory.createEmptyBorder(0, 14, 14, 14));
        mountsWrap.add(mountsCard, BorderLayout.CENTER);

        ViewportWidthPanel content = new ViewportWidthPanel();
        content.setOpaque(false);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        cards.setAlignmentX(Component.LEFT_ALIGNMENT);
        mountsWrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        cards.setMaximumSize(new Dimension(Integer.MAX_VALUE, 430));
        mountsWrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 2000));
        content.add(cards);
        content.add(mountsWrap);
        content.add(Box.createVerticalGlue());

        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        Widgets.styleScrollBar(scroll.getVerticalScrollBar());
        add(scroll, BorderLayout.CENTER);

        timer = new Timer(REFRESH_MS, e -> poll());
        timer.setRepeats(true);
        showIdle("尚未连接服务器");
    }

    /** Updates the target session (called when the active terminal tab changes). */
    public void setSession(SshTerminalSession session) {
        if (this.session != null && session != null && this.session.id().equals(session.id())) {
            return;
        }
        this.session = session;
        this.hasData = false;
        if (session == null) {
            showIdle("尚未连接服务器");
            if (timer.isRunning() && active) {
                timer.stop();
            }
        } else {
            connectionLabel.setText(session.getName());
            connectionLabel.setForeground(Theme.TEXT_SOFT);
            statusLabel.setText("准备采集…");
            statusLabel.setForeground(Theme.TEXT_FAINT);
            clearValues();
            if (active) {
                poll();
            }
        }
    }

    void setCollapsedSummaryListener(Consumer<String> listener) {
        this.collapsedSummaryListener = listener;
    }

    /** Enables/disables polling when the dashboard view is shown or hidden. */
    public void setActive(boolean active) {
        this.active = active;
        if (active) {
            SshTerminalSession current = workspace.activeSession();
            if (current != null || session == null) {
                setSession(current);
            }
            if (session != null && !session.isTerminated()) {
                timer.start();
                poll();
            }
        } else {
            timer.stop();
        }
    }

    public void refreshNow() {
        if (!active && isVisible()) {
            // allow manual poll when repainted
        }
        poll();
    }

    private void poll() {
        if (busy) {
            return;
        }
        SshTerminalSession current = workspace.activeSession();
        if (current == null) {
            if (session != null) {
                setSession(null);
            }
            showIdle("当前没有已连接的 SSH 会话");
            return;
        }
        if (session == null || !session.id().equals(current.id())) {
            session = current;
            hasData = false;
            connectionLabel.setText(current.getName());
            connectionLabel.setForeground(Theme.TEXT_SOFT);
            clearValues();
        }
        final SshTerminalSession target = current;
        busy = true;
        if (!hasData) {
            statusLabel.setText("正在采集…");
            statusLabel.setForeground(Theme.TEXT_FAINT);
        }
        new SwingWorker<SystemMetrics, Void>() {
            @Override
            protected SystemMetrics doInBackground() {
                String output = ssh.exec(target.sshSession(), SystemMetricsCollector.COMMAND, 8).output();
                return collector.snapshot(target.id(), output);
            }

            @Override
            protected void done() {
                busy = false;
                if (session == null || !session.id().equals(target.id())) {
                    return;
                }
                try {
                    render(get());
                    hasData = true;
                    statusLabel.setText("每 2 秒自动刷新 · 最近更新 " + java.time.LocalTime.now().withNano(0));
                    statusLabel.setForeground(Theme.TEXT_FAINT);
                } catch (Exception ex) {
                    statusLabel.setText("采集失败：" + rootMessage(ex));
                    statusLabel.setForeground(Theme.RED);
                }
            }
        }.execute();
    }

    private JComponent buildCpuCard() {
        return metricCard("CPU 使用率", cpuValue, cpuMeter, cpuSub, null, Theme.ACCENT);
    }

    private JComponent buildMemoryCard() {
        return metricCard("内存使用", memValue, memMeter, memSub, swapSub, Theme.INDIGO);
    }

    private JComponent buildDiskCard() {
        return metricCard("磁盘使用（/）", diskValue, diskMeter, diskSub, null, Theme.AMBER);
    }

    private JComponent buildNetworkCard() {
        Widgets.CardPanel card = Widgets.card(Theme.BG_CARD, Theme.BORDER, 14);
        card.setLayout(new BorderLayout(0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        card.add(Widgets.label("网络吞吐", 12, Theme.TEXT_MUTED), BorderLayout.NORTH);
        JPanel row = Widgets.transparent(new GridLayout(1, 2, 12, 0));
        JPanel down = Widgets.transparent(new BorderLayout(0, 2));
        down.add(Widgets.label("下载 / 接收", 11, Theme.TEXT_FAINT), BorderLayout.NORTH);
        down.add(netDown, BorderLayout.CENTER);
        JPanel up = Widgets.transparent(new BorderLayout(0, 2));
        up.add(Widgets.label("上传 / 发送", 11, Theme.TEXT_FAINT), BorderLayout.NORTH);
        up.add(netUp, BorderLayout.CENTER);
        row.add(down);
        row.add(up);
        card.add(row, BorderLayout.CENTER);
        card.add(netSub, BorderLayout.SOUTH);
        return card;
    }

    private JComponent metricCard(String title, JLabel value, Meter meter, JLabel sub, JLabel sub2, Color accent) {
        Widgets.CardPanel card = Widgets.card(Theme.BG_CARD, Theme.BORDER, 14);
        card.setLayout(new BorderLayout(0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        JPanel top = Widgets.transparent(new BorderLayout());
        top.add(Widgets.label(title, 12, Theme.TEXT_MUTED), BorderLayout.NORTH);
        top.add(value, BorderLayout.CENTER);
        card.add(top, BorderLayout.NORTH);
        JPanel bottom = Widgets.transparent(null);
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        meter.setAlignmentX(Component.LEFT_ALIGNMENT);
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);
        bottom.add(meter);
        bottom.add(Box.createVerticalStrut(7));
        bottom.add(sub);
        if (sub2 != null) {
            sub2.setAlignmentX(Component.LEFT_ALIGNMENT);
            bottom.add(Box.createVerticalStrut(3));
            bottom.add(sub2);
        }
        card.add(bottom, BorderLayout.SOUTH);
        return card;
    }

    private void clearValues() {
        latestMetrics = null;
        cpuValue.setText("--");
        cpuSub.setText("负载 --");
        cpuMeter.setFraction(0);
        memValue.setText("--");
        memSub.setText("已用 -- / 总计 --");
        swapSub.setText("Swap --");
        memMeter.setFraction(0);
        netDown.setText("↓ --");
        netUp.setText("↑ --");
        netSub.setText("累计接收 -- · 发送 --");
        diskValue.setText("--");
        diskSub.setText("根目录 / 已用 -- / 总计 --");
        diskMeter.setFraction(0);
        mountsList.removeAll();
        mountsList.revalidate();
        mountsList.repaint();
        emitCollapsedSummary();
    }

    private void render(SystemMetrics m) {
        latestMetrics = m;
        cpuValue.setText(String.format("%.1f%%", m.cpuPercent()));
        cpuMeter.setFraction(m.cpuPercent() / 100.0);
        cpuSub.setText(String.format("负载（1/5/15 分钟）：%.2f / %.2f / %.2f", m.load1(), m.load5(), m.load15()));

        memValue.setText(String.format("%.1f%%", m.memPercent()));
        memMeter.setFraction(m.memPercent() / 100.0);
        memSub.setText("已用 " + formatKb(m.memUsedKb()) + " / 总计 " + formatKb(m.memTotalKb())
                + " · 可用 " + formatKb(m.memAvailableKb()));
        if (m.swapTotalKb() > 0) {
            swapSub.setText("Swap 已用 " + formatKb(m.swapUsedKb()) + " / " + formatKb(m.swapTotalKb())
                    + String.format("（%.1f%%）", m.swapPercent()));
        } else {
            swapSub.setText("Swap：未启用");
        }

        netDown.setText("↓ " + SystemMetricsCollector.formatBytes(m.netRxBytesPerSec()) + "/s");
        netUp.setText("↑ " + SystemMetricsCollector.formatBytes(m.netTxBytesPerSec()) + "/s");
        netSub.setText("累计接收 " + SystemMetricsCollector.formatBytes(m.netRxTotalBytes())
                + " · 发送 " + SystemMetricsCollector.formatBytes(m.netTxTotalBytes()));

        diskValue.setText(String.format("%.1f%%", m.diskPercent()));
        diskMeter.setFraction(m.diskPercent() / 100.0);
        diskSub.setText("已用 " + formatKb(m.diskUsedKb()) + " / 总计 " + formatKb(m.diskTotalKb())
                + " · 可用 " + formatKb(m.diskAvailableKb()));

        List<DiskMount> mounts = m.diskMounts();
        mountsTitle.setText("磁盘挂载点" + (mounts.isEmpty() ? "" : "（" + mounts.size() + "）"));
        mountsList.removeAll();
        if (mounts.isEmpty()) {
            mountsList.add(Widgets.label("未读取到磁盘挂载信息", 12, Theme.TEXT_FAINT));
        } else {
            for (int i = 0; i < mounts.size(); i++) {
                DiskMount mount = mounts.get(i);
                mountsList.add(buildMountRow(mount));
                if (i < mounts.size() - 1) {
                    mountsList.add(Box.createVerticalStrut(7));
                }
            }
        }
        mountsList.revalidate();
        mountsList.repaint();
        emitCollapsedSummary();
    }

    private void emitCollapsedSummary() {
        if (collapsedSummaryListener == null) {
            return;
        }
        collapsedSummaryListener.accept(collapsedSummary(latestMetrics));
    }

    static String collapsedSummary(SystemMetrics metrics) {
        if (metrics == null) {
            return "CPU 使用率 -- · 内存使用率 -- · 网络流量 下行 -- · 上行 --";
        }
        return String.format(java.util.Locale.ROOT,
                "CPU 使用率 %.1f%% · 内存使用率 %.1f%% · 网络流量 下行 %s/s · 上行 %s/s",
                metrics.cpuPercent(), metrics.memPercent(),
                SystemMetricsCollector.formatBytes(metrics.netRxBytesPerSec()),
                SystemMetricsCollector.formatBytes(metrics.netTxBytesPerSec()));
    }

    private JComponent buildMountRow(DiskMount mount) {
        JPanel row = Widgets.transparent(new BorderLayout(10, 0));
        JPanel left = Widgets.transparent(new BorderLayout(0, 2));
        left.add(Widgets.boldLabel(mount.mount(), 12.5f, Theme.TEXT_SOFT), BorderLayout.NORTH);
        left.add(Widgets.label(mount.filesystem(), 11, Theme.TEXT_FAINT), BorderLayout.SOUTH);
        row.add(left, BorderLayout.WEST);
        JPanel right = Widgets.transparent(new BorderLayout(0, 3));
        JLabel value = Widgets.label(mount.percent() + "% · 已用 " + formatKb(mount.usedKb())
                + " / " + formatKb(mount.totalKb()), 11.5f, Theme.TEXT_MUTED);
        value.setHorizontalAlignment(JLabel.RIGHT);
        right.add(value, BorderLayout.NORTH);
        Meter meter = new Meter(mount.percent() >= 90 ? Theme.RED : (mount.percent() >= 75 ? Theme.AMBER : Theme.GREEN));
        meter.setFraction(mount.percent() / 100.0);
        right.add(meter, BorderLayout.CENTER);
        right.setPreferredSize(new Dimension(300, 30));
        row.add(right, BorderLayout.CENTER);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        return row;
    }

    private void showIdle(String message) {
        connectionLabel.setText("未连接");
        connectionLabel.setForeground(Theme.TEXT_MUTED);
        statusLabel.setText(message);
        statusLabel.setForeground(Theme.TEXT_FAINT);
        clearValues();
    }

    private static String formatKb(long kb) {
        return SystemMetricsCollector.formatBytes(kb * 1024.0);
    }

    private static String rootMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    /** Keeps the dashboard content as wide as the viewport so resizing never clips cards. */
    private static final class ViewportWidthPanel extends JPanel implements javax.swing.Scrollable {
        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle visibleRect, int orientation, int direction) {
            return 18;
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle visibleRect, int orientation, int direction) {
            return Math.max(40, orientation == javax.swing.SwingConstants.VERTICAL ? visibleRect.height : visibleRect.width);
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

    /** Thin rounded progress meter painted manually to match the dark theme. */
    static final class Meter extends JComponent {
        private final Color color;
        private double fraction;

        Meter(Color color) {
            this.color = color;
            setOpaque(false);
            Dimension size = new Dimension(80, 8);
            setPreferredSize(size);
            setMinimumSize(size);
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 8));
        }

        void setFraction(double fraction) {
            this.fraction = Math.max(0, Math.min(1, fraction));
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                g2.setColor(new Color(0x16243a));
                g2.fillRoundRect(0, 0, w, h, h, h);
                int fill = (int) Math.round(w * fraction);
                if (fill > 0) {
                    g2.setColor(color);
                    g2.fillRoundRect(0, 0, Math.max(fill, h), h, h, h);
                }
            } finally {
                g2.dispose();
            }
        }
    }
}

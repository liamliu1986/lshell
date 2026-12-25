package com.scterm.ui;

import com.scterm.audit.AuditRecord;
import com.scterm.audit.AuditService;
import com.scterm.common.FileIo;
import com.scterm.dto.ConnectionDtos.ConnectionDto;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Local audit log browser and report exporter. It deliberately shows metadata
 * and command text only; remote output bodies are not stored by AuditService.
 */
public final class AuditDialog {

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final int EXPORT_LIMIT = 20_000;

    private final JDialog dialog;
    private final AppContext context;
    private final AuditService auditService;
    private final JComboBox<FilterOption> connectionFilter = new JComboBox<>();
    private final JComboBox<String> riskFilter = new JComboBox<>(new String[]{
            "全部风险", "L0", "L1", "L2", "L3", "L4"});
    private final JComboBox<String> statusFilter = new JComboBox<>(new String[]{
            "全部状态", "WAITING_APPROVAL", "RUNNING", "SUCCESS", "FAILED", "TIMEOUT",
            "REJECTED", "CANCELLED", "SESSION_DISCONNECTED", "EXECUTION_ERROR"});
    private final JComboBox<EventTypeOption> eventFilter = new JComboBox<>(new EventTypeOption[]{
            new EventTypeOption(null, "全部类型"),
            new EventTypeOption("COMMAND", "命令执行"),
            new EventTypeOption("FILE_UPLOAD", "脚本上传")});
    private final JTextField sinceField = new JTextField(10);
    private final JTextField untilField = new JTextField(10);
    private final JTextField keywordField = new JTextField(18);
    private final JLabel countLabel = Widgets.label("0 条记录", 12, Theme.TEXT_MUTED);
    private final DefaultTableModel tableModel = new DefaultTableModel(
            new Object[]{"时间", "目标", "类型", "风险", "审批", "状态", "退出码", "耗时", "命令/动作"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = new JTable(tableModel);
    private final JTextArea detailArea = new JTextArea(8, 40);
    private List<AuditRecord> current = List.of();

    private AuditDialog(Window owner, AppContext context) {
        this.context = context;
        this.auditService = context.audit;
        this.dialog = new JDialog(owner, "命令审计日志", JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Theme.BG_ROOT);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));
        root.add(buildHeader(), BorderLayout.NORTH);
        root.add(buildBody(), BorderLayout.CENTER);
        root.add(buildFooter(), BorderLayout.SOUTH);

        dialog.setContentPane(root);
        dialog.setSize(1180, 720);
        dialog.setMinimumSize(new Dimension(940, 560));
        dialog.setLocationRelativeTo(owner);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

        reloadConnections();
        reload();
    }

    public static void open(Component parent, AppContext context) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        new AuditDialog(owner, context).dialog.setVisible(true);
    }

    private JComponent buildHeader() {
        JPanel header = new JPanel(new BorderLayout(12, 8));
        header.setOpaque(false);

        JPanel titles = new JPanel(new BorderLayout(0, 3));
        titles.setOpaque(false);
        titles.add(Widgets.boldLabel("命令与上传审计日志", 17, Theme.TEXT), BorderLayout.NORTH);
        titles.add(Widgets.label("记录 AI 命令和脚本上传的目标、风险、审批、执行/上传结果与元数据；不额外保存远程输出或脚本正文。",
                12, Theme.TEXT_MUTED), BorderLayout.SOUTH);
        header.add(titles, BorderLayout.NORTH);

        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        filters.setOpaque(false);
        connectionFilter.setPreferredSize(new Dimension(180, 32));
        eventFilter.setPreferredSize(new Dimension(112, 32));
        riskFilter.setPreferredSize(new Dimension(96, 32));
        statusFilter.setPreferredSize(new Dimension(158, 32));
        sinceField.setPreferredSize(new Dimension(105, 32));
        untilField.setPreferredSize(new Dimension(105, 32));
        sinceField.putClientProperty("JTextField.placeholderText", "开始 2026-12-24");
        untilField.putClientProperty("JTextField.placeholderText", "结束 2026-12-24");
        keywordField.setPreferredSize(new Dimension(170, 32));
        keywordField.putClientProperty("JTextField.placeholderText", "搜索命令、目标或错误…");
        JButton query = Widgets.primaryButton("筛选", Icons.of("search", 14, new Color(0x04121f)));
        query.addActionListener(e -> reload());
        JButton reset = Widgets.secondaryButton("重置", Icons.of("x", 14, Theme.TEXT_MUTED));
        reset.addActionListener(e -> {
            connectionFilter.setSelectedIndex(0);
            eventFilter.setSelectedIndex(0);
            riskFilter.setSelectedIndex(0);
            statusFilter.setSelectedIndex(0);
            sinceField.setText("");
            untilField.setText("");
            keywordField.setText("");
            reload();
        });
        keywordField.addActionListener(e -> reload());
        filters.add(new JLabel("目标"));
        filters.add(connectionFilter);
        filters.add(eventFilter);
        filters.add(riskFilter);
        filters.add(statusFilter);
        filters.add(new JLabel("开始"));
        filters.add(sinceField);
        filters.add(new JLabel("结束"));
        filters.add(untilField);
        filters.add(keywordField);
        filters.add(query);
        filters.add(reset);
        header.add(filters, BorderLayout.CENTER);
        return header;
    }

    private JComponent buildBody() {
        styleTable();
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        tableScroll.getViewport().setBackground(Theme.BG_PANEL);

        detailArea.setEditable(false);
        detailArea.setLineWrap(true);
        detailArea.setWrapStyleWord(true);
        detailArea.setFont(Theme.mono(12f));
        detailArea.setBackground(new Color(0x080e1a));
        detailArea.setForeground(Theme.TEXT_SOFT);
        detailArea.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        JScrollPane detailScroll = new JScrollPane(detailArea);
        detailScroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, detailScroll);
        split.setResizeWeight(0.72);
        split.setDividerSize(7);
        split.setBorder(null);
        return split;
    }

    private JComponent buildFooter() {
        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setOpaque(false);
        countLabel.setBorder(BorderFactory.createEmptyBorder(6, 2, 0, 0));
        footer.add(countLabel, BorderLayout.WEST);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        JButton refresh = Widgets.secondaryButton("刷新", Icons.of("refresh", 14, Theme.TEXT_MUTED));
        refresh.addActionListener(e -> reload());
        JButton exportMd = Widgets.secondaryButton("导出 Markdown", Icons.of("download", 14, Theme.TEXT_MUTED));
        exportMd.addActionListener(e -> exportReport(false));
        JButton exportJson = Widgets.primaryButton("导出 JSON", Icons.of("download", 14, new Color(0x04121f)));
        exportJson.addActionListener(e -> exportReport(true));
        JButton close = Widgets.secondaryButton("关闭", null);
        close.addActionListener(e -> dialog.dispose());
        actions.add(refresh);
        actions.add(exportMd);
        actions.add(exportJson);
        actions.add(close);
        footer.add(actions, BorderLayout.EAST);
        return footer;
    }

    private void styleTable() {
        table.setFillsViewportHeight(true);
        table.setRowHeight(28);
        table.setBackground(Theme.BG_PANEL);
        table.setForeground(Theme.TEXT);
        table.setFont(Theme.ui(12f));
        table.setSelectionBackground(Theme.alpha(Theme.ACCENT, 45));
        table.setSelectionForeground(Theme.TEXT);
        table.setGridColor(Theme.alpha(Theme.BORDER, 120));
        table.getTableHeader().setFont(Theme.uiBold(12f));
        table.getTableHeader().setBackground(new Color(0x101a2d));
        table.getTableHeader().setForeground(Theme.TEXT_SOFT);
        table.getColumnModel().getColumn(0).setPreferredWidth(145);
        table.getColumnModel().getColumn(1).setPreferredWidth(130);
        table.getColumnModel().getColumn(2).setPreferredWidth(76);
        table.getColumnModel().getColumn(3).setPreferredWidth(52);
        table.getColumnModel().getColumn(4).setPreferredWidth(125);
        table.getColumnModel().getColumn(5).setPreferredWidth(125);
        table.getColumnModel().getColumn(6).setPreferredWidth(62);
        table.getColumnModel().getColumn(7).setPreferredWidth(78);
        table.getColumnModel().getColumn(8).setPreferredWidth(390);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showSelectedDetail();
            }
        });
    }

    private void reloadConnections() {
        Object selected = connectionFilter.getSelectedItem();
        connectionFilter.removeAllItems();
        connectionFilter.addItem(new FilterOption(null, "全部目标"));
        List<ConnectionDto> connections = new ArrayList<>(context.connections.list());
        connections.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        for (ConnectionDto connection : connections) {
            connectionFilter.addItem(new FilterOption(connection.id(), connection.name()));
        }
        if (selected instanceof FilterOption option) {
            for (int i = 0; i < connectionFilter.getItemCount(); i++) {
                if (connectionFilter.getItemAt(i).id() != null
                        && connectionFilter.getItemAt(i).id().equals(option.id())) {
                    connectionFilter.setSelectedIndex(i);
                    break;
                }
            }
        }
    }

    private void reload() {
        List<AuditRecord> records = queryCurrentFilters(2000);
        if (records == null) {
            return;
        }
        current = records;
        tableModel.setRowCount(0);
        for (AuditRecord r : current) {
            String exit = r.exitCodeKnown() != null && r.exitCodeKnown() && r.exitCode() != null
                    ? String.valueOf(r.exitCode()) : "未知";
            String duration = r.durationMs() == null ? "-" : r.durationMs() + " ms";
            tableModel.addRow(new Object[]{
                    TIME.format(Instant.ofEpochMilli(r.timestamp())),
                    display(r.connectionName()),
                    eventTypeLabel(r.eventType()),
                    "FILE_UPLOAD".equals(r.eventType()) ? "-" : display(r.riskLevel()),
                    approvalLabel(r.approval()),
                    statusLabel(r.status()),
                    exit,
                    duration,
                    r.command()
            });
        }
        countLabel.setText("当前显示 " + current.size()
                + " 条（表格最多 2000 条，导出按当前筛选最多 20000 条；日志文件："
                + auditService.file().getFileName() + "）");
        if (!current.isEmpty()) {
            table.setRowSelectionInterval(0, 0);
        } else {
            detailArea.setText("当前筛选条件下没有审计记录。\n\n"
                    + "AI 提出命令后，这里会记录等待批准；批准、拒绝和执行结果也会追加为独立事件。");
        }
    }

    private List<AuditRecord> queryCurrentFilters(int limit) {
        FilterOption connection = (FilterOption) connectionFilter.getSelectedItem();
        EventTypeOption eventType = (EventTypeOption) eventFilter.getSelectedItem();
        String risk = riskFilter.getSelectedIndex() <= 0 ? null : (String) riskFilter.getSelectedItem();
        String status = statusFilter.getSelectedIndex() <= 0 ? null : (String) statusFilter.getSelectedItem();
        String keyword = keywordField.getText();
        Long since;
        Long until;
        try {
            since = parseDateStart(sinceField.getText());
            until = parseDateEnd(untilField.getText());
        } catch (DateTimeParseException ex) {
            JOptionPane.showMessageDialog(dialog, "日期格式应为 YYYY-MM-DD，例如 2026-12-24。",
                    "日期筛选无效", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        if (since != null && until != null && since > until) {
            JOptionPane.showMessageDialog(dialog, "开始日期不能晚于结束日期。",
                    "日期范围无效", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return auditService.query(connection == null ? null : connection.id(),
                risk, status, eventType == null ? null : eventType.id(),
                keyword, since, until, limit);
    }

    private void showSelectedDetail() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= current.size()) {
            return;
        }
        AuditRecord r = current.get(row);
        StringBuilder sb = new StringBuilder();
        sb.append("时间：").append(TIME.format(Instant.ofEpochMilli(r.timestamp()))).append('\n');
        sb.append("目标：").append(display(r.connectionName()))
                .append("（").append(display(r.connectionId())).append("）\n");
        sb.append("类型：").append(eventTypeLabel(r.eventType())).append('\n');
        sb.append("会话：").append(display(r.sessionId())).append('\n');
        sb.append("关联/调用 ID：").append(display(r.toolCallId())).append('\n');
        if (!"FILE_UPLOAD".equals(r.eventType())) {
            sb.append("风险：").append(display(r.riskLevel())).append(' ')
                    .append(display(r.riskLabel()));
            if (r.compound()) {
                sb.append(" · 复合命令");
            }
            sb.append('\n');
        }
        if (!r.riskReasons().isEmpty()) {
            sb.append("判定原因：\n");
            for (String reason : r.riskReasons()) {
                sb.append("  • ").append(reason).append('\n');
            }
        }
        sb.append("审批：").append(approvalLabel(r.approval())).append('\n');
        sb.append("状态：").append(statusLabel(r.status())).append('\n');
        sb.append("退出码：").append(r.exitCodeKnown() != null && r.exitCodeKnown() && r.exitCode() != null
                ? r.exitCode() : "未知").append('\n');
        sb.append("耗时：").append(r.durationMs() == null ? "-" : r.durationMs() + " ms").append('\n');
        sb.append("输出长度：").append(r.outputLength() == null ? "-" : r.outputLength() + " 字符");
        if (Boolean.TRUE.equals(r.outputTruncated())) {
            sb.append("（远端输出已截断）");
        }
        sb.append("\n\n").append("FILE_UPLOAD".equals(r.eventType()) ? "动作：" : "命令：")
                .append('\n').append(r.command());
        if (r.detail() != null && !r.detail().isBlank()) {
            sb.append("\n\n详情：\n").append(r.detail());
        }
        if (r.errorMessage() != null && !r.errorMessage().isBlank()) {
            sb.append("\n\n错误：\n").append(r.errorMessage());
        }
        detailArea.setText(sb.toString());
        detailArea.setCaretPosition(0);
    }

    private void exportReport(boolean json) {
        List<AuditRecord> records = queryCurrentFilters(EXPORT_LIMIT);
        if (records == null) {
            return;
        }
        if (records.isEmpty()) {
            JOptionPane.showMessageDialog(dialog, "当前筛选条件下没有可导出的审计记录。", "无法导出",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (records.size() >= EXPORT_LIMIT) {
            JOptionPane.showMessageDialog(dialog,
                    "当前筛选结果达到单次导出上限 " + EXPORT_LIMIT + " 条。\n"
                            + "请缩小时间范围或增加筛选条件后分批导出，避免报告静默截断。",
                    "导出记录较多", JOptionPane.WARNING_MESSAGE);
        }
        String suffix = json ? ".json" : ".md";
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(json ? "导出审计 JSON" : "导出审计 Markdown");
        chooser.setSelectedFile(new File("scterm-command-audit-"
                + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(Instant.now()) + suffix));
        if (chooser.showSaveDialog(dialog) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        Path target = chooser.getSelectedFile().toPath();
        if (target.getFileName() != null && !target.getFileName().toString().toLowerCase().endsWith(suffix)) {
            target = target.resolveSibling(target.getFileName() + suffix);
        }
        if (Files.exists(target)) {
            int overwrite = JOptionPane.showConfirmDialog(dialog,
                    "文件已存在，是否覆盖？\n" + target, "确认覆盖",
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (overwrite != JOptionPane.YES_OPTION) {
                return;
            }
        }
        try {
            String content = json ? auditService.toJson(records) : auditService.toMarkdown(records);
            FileIo.writeString(target, content, StandardCharsets.UTF_8);
            JOptionPane.showMessageDialog(dialog,
                    "审计报告已导出 " + records.size() + " 条记录：\n" + target,
                    "导出成功", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(dialog, "导出失败：" + ex.getMessage(), "导出失败",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private static String display(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private static String eventTypeLabel(String value) {
        if ("FILE_UPLOAD".equals(value)) {
            return "脚本上传";
        }
        if ("COMMAND".equals(value)) {
            return "命令执行";
        }
        return display(value);
    }

    private static String approvalLabel(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return switch (value) {
            case "PENDING" -> "待批准";
            case "APPROVED_ONCE" -> "单次批准";
            case "APPROVED_SESSION" -> "会话批准";
            case "APPROVED_EXTRA_CONFIRM" -> "二次确认后批准";
            case "REJECTED" -> "已拒绝";
            case "CANCELLED" -> "已取消";
            case "UPLOAD_CONFIRMED" -> "上传前确认";
            default -> value;
        };
    }

    private static String statusLabel(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return switch (value) {
            case "WAITING_APPROVAL" -> "等待批准";
            case "RUNNING" -> "执行中";
            case "SUCCESS" -> "成功";
            case "FAILED" -> "失败";
            case "TIMEOUT" -> "超时";
            case "REJECTED" -> "已拒绝";
            case "CANCELLED" -> "已取消";
            case "SESSION_DISCONNECTED" -> "会话断开";
            case "EXECUTION_ERROR" -> "执行错误";
            default -> value;
        };
    }

    private static Long parseDateStart(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return LocalDate.parse(value.trim())
                .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static Long parseDateEnd(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return LocalDate.parse(value.trim())
                .atTime(23, 59, 59, 999_000_000).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private record FilterOption(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private record EventTypeOption(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }
}

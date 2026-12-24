package com.scterm.ui;

import com.scterm.update.DesktopUpdateService;
import com.scterm.update.UpdateSupport;
import com.scterm.update.UpdateSupport.UpdateInfo;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;

/** Prompt shown when a newer GitHub release is available. */
public final class UpdateDialog {

    private UpdateDialog() {
    }

    /**
     * Opens the update dialog. When the installer has been launched successfully,
     * {@code onExit} is invoked so the app can shut down before files are replaced.
     */
    public static void show(JFrame owner, DesktopUpdateService service, UpdateInfo info, Runnable onExit) {
        JDialog dialog = new JDialog(owner, "发现新版本", true);
        dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        dialog.setResizable(false);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        // ---- Header ----
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        header.add(Widgets.iconTile(Icons.of("rocket", 20, Theme.ACCENT), Theme.alpha(Theme.ACCENT, 30), 42),
                BorderLayout.WEST);
        JPanel headerTexts = new JPanel(new BorderLayout(0, 4));
        headerTexts.setOpaque(false);
        headerTexts.add(Widgets.boldLabel("发现新版本 v" + info.version(), 17, Theme.TEXT), BorderLayout.NORTH);
        headerTexts.add(Widgets.label("当前版本 v" + UpdateSupport.CURRENT_VERSION + "  →  最新版本 v" + info.version(),
                12, Theme.TEXT_MUTED), BorderLayout.SOUTH);
        header.add(headerTexts, BorderLayout.CENTER);
        root.add(header, BorderLayout.NORTH);

        // ---- Release notes ----
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(16, 0, 10, 0));
        JLabel notesTitle = Widgets.boldLabel("更新内容", 12.5f, Theme.TEXT_SOFT);
        body.add(notesTitle, BorderLayout.NORTH);

        JTextArea notesArea = new JTextArea(info.notes() == null || info.notes().isBlank()
                ? "本次更新包含功能改进与问题修复。" : info.notes());
        notesArea.setEditable(false);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        notesArea.setFont(Theme.ui(12.5f));
        notesArea.setForeground(Theme.TEXT_SOFT);
        notesArea.setBackground(Theme.BG_INPUT);
        notesArea.setCaretColor(Theme.TEXT);
        notesArea.setBorder(BorderFactory.createEmptyBorder(9, 10, 9, 10));
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        notesScroll.getViewport().setBackground(Theme.BG_INPUT);
        notesScroll.setPreferredSize(new Dimension(520, 210));
        Widgets.styleScrollBar(notesScroll.getVerticalScrollBar());
        body.add(notesScroll, BorderLayout.CENTER);

        String sizeText = info.assetSize() > 0
                ? String.format("安装包：%s（%.1f MB）", info.assetName() == null ? "Scterm-Setup" : info.assetName(),
                info.assetSize() / 1048576.0)
                : "安装包：将从 GitHub Releases 下载";
        JLabel assetLabel = Widgets.label(sizeText, 11.5f, Theme.TEXT_FAINT);
        body.add(assetLabel, BorderLayout.SOUTH);
        root.add(body, BorderLayout.CENTER);

        // ---- Footer: status + progress + actions ----
        JPanel footer = new JPanel(new BorderLayout(0, 9));
        footer.setOpaque(false);

        JProgressBar progress = new JProgressBar(0, 100);
        progress.setStringPainted(true);
        progress.setString("正在下载安装包…");
        progress.setForeground(Theme.ACCENT);
        progress.setBackground(Theme.BG_INPUT);
        progress.setFont(Theme.ui(11.5f));
        progress.setPreferredSize(new Dimension(100, 20));
        progress.setVisible(false);

        JLabel status = Widgets.label("下载完成后将自动校验并启动安装程序。", 11.5f, Theme.TEXT_FAINT);
        JPanel statusWrap = new JPanel(new BorderLayout(0, 7));
        statusWrap.setOpaque(false);
        statusWrap.add(status, BorderLayout.NORTH);
        statusWrap.add(progress, BorderLayout.CENTER);

        JButton later = Widgets.secondaryButton("稍后", null);
        JButton update = Widgets.primaryButton("立即更新", Icons.of("download", 15, new Color(0x04121f)));
        if (info.assetUrl() == null || info.assetUrl().isBlank()) {
            update.setEnabled(false);
            update.setToolTipText("该版本未提供 Windows 安装包");
        }
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(later);
        buttons.add(update);

        footer.add(statusWrap, BorderLayout.NORTH);
        footer.add(buttons, BorderLayout.SOUTH);
        root.add(footer, BorderLayout.SOUTH);

        boolean[] busy = {false};
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (!busy[0]) {
                    dialog.dispose();
                }
            }
        });
        later.addActionListener(e -> {
            if (!busy[0]) {
                dialog.dispose();
            }
        });
        update.addActionListener(e -> {
            if (busy[0]) {
                return;
            }
            busy[0] = true;
            later.setEnabled(false);
            update.setEnabled(false);
            progress.setVisible(true);
            progress.setValue(0);
            status.setText("正在下载安装包，请保持网络连接…");
            status.setForeground(Theme.ACCENT);
            SwingWorker<Path, Integer> worker = new SwingWorker<>() {
                @Override
                protected Path doInBackground() throws Exception {
                    return service.downloadInstaller(info, p -> publish(p));
                }

                @Override
                protected void process(List<Integer> chunks) {
                    if (chunks.isEmpty()) {
                        return;
                    }
                    int percent = chunks.get(chunks.size() - 1);
                    progress.setValue(percent);
                    progress.setString("正在下载安装包… " + percent + "%");
                }

                @Override
                protected void done() {
                    busy[0] = false;
                    try {
                        Path installer = get();
                        progress.setValue(100);
                        progress.setString("下载完成");
                        status.setForeground(Theme.GREEN);
                        status.setText("下载与校验完成，正在启动安装程序…");
                        try {
                            service.launchInstaller(installer);
                            dialog.dispose();
                            if (onExit != null) {
                                onExit.run();
                            }
                        } catch (Exception launchError) {
                            showError(status, "无法启动安装程序：" + rootMessage(launchError));
                            later.setEnabled(true);
                            update.setEnabled(true);
                        }
                    } catch (Exception ex) {
                        showError(status, "更新失败：" + rootMessage(ex));
                        later.setEnabled(true);
                        update.setEnabled(true);
                    }
                }
            };
            worker.execute();
        });

        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    private static void showError(JLabel label, String message) {
        label.setForeground(Theme.RED);
        label.setText("<html><body style='width:460px;'>" + escape(message) + "</body></html>");
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String rootMessage(Throwable ex) {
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

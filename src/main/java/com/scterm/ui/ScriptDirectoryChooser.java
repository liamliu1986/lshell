package com.scterm.ui;

import com.jcraft.jsch.ChannelSftp;
import com.scterm.transfer.RemoteScriptUploads;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Vector;

/** 轻量远程目录选择器：只列目录、进入目录和新建目录，不选择文件。 */
public final class ScriptDirectoryChooser extends JDialog {

    public record RemoteDirectory(String path, String name) {
    }

    private final ChannelSftp sftp;
    private final DefaultListModel<RemoteDirectory> dirsModel = new DefaultListModel<>();
    private final JList<RemoteDirectory> dirsList = new JList<>(dirsModel);
    private final JTextField pathField = new JTextField();
    private final JLabel status = new JLabel(" ");
    private final JButton upButton = Widgets.secondaryButton("上一级", null);
    private final JButton mkdirButton = Widgets.secondaryButton("新建目录", null);
    private String selectedPath;
    private boolean busy;

    private ScriptDirectoryChooser(Window owner, ChannelSftp sftp, String initialPath) {
        super(owner, "选择远程脚本目录", DEFAULT_MODALITY_TYPE);
        this.sftp = sftp;
        this.selectedPath = RemoteScriptUploads.normalizeDirectory(initialPath);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setOpaque(false);
        pathField.setText(selectedPath);
        pathField.setFont(Theme.mono(12.5f));
        Widgets.styleInput(pathField);
        JButton go = Widgets.secondaryButton("转到", null);
        go.addActionListener(e -> load(pathField.getText()));
        pathField.addActionListener(e -> load(pathField.getText()));
        upButton.addActionListener(e -> load(parent(selectedPath)));
        mkdirButton.addActionListener(e -> createDirectory());
        top.add(upButton, BorderLayout.WEST);
        top.add(pathField, BorderLayout.CENTER);
        top.add(go, BorderLayout.EAST);
        root.add(top, BorderLayout.NORTH);

        dirsList.setCellRenderer((list, value, index, isSelected, cellHasFocus) -> {
            JLabel label = new JLabel("[目录] " + value.name());
            label.setOpaque(true);
            label.setFont(Theme.ui(12.5f));
            label.setBackground(isSelected ? new java.awt.Color(0x1d3556) : Theme.BG_CARD);
            label.setForeground(isSelected ? java.awt.Color.WHITE : Theme.TEXT);
            label.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
            return label;
        });
        dirsList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                RemoteDirectory dir = dirsList.getSelectedValue();
                if (dir != null) {
                    selectedPath = dir.path();
                    pathField.setText(selectedPath);
                }
            }
        });
        dirsList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    RemoteDirectory dir = dirsList.getSelectedValue();
                    if (dir != null) {
                        load(dir.path());
                    }
                }
            }
        });
        JScrollPane scroll = new JScrollPane(dirsList);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        scroll.getViewport().setBackground(Theme.BG_CARD);
        root.add(scroll, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(8, 0));
        bottom.setOpaque(false);
        status.setFont(Theme.ui(11.5f));
        status.setForeground(Theme.TEXT_FAINT);
        bottom.add(status, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        JButton cancel = Widgets.secondaryButton("取消", null);
        JButton choose = Widgets.primaryButton("选择此目录", null);
        cancel.addActionListener(e -> dispose());
        choose.addActionListener(e -> {
            selectedPath = RemoteScriptUploads.normalizeDirectory(pathField.getText());
            dispose();
        });
        actions.add(mkdirButton);
        actions.add(cancel);
        actions.add(choose);
        bottom.add(actions, BorderLayout.EAST);
        root.add(bottom, BorderLayout.SOUTH);

        setContentPane(root);
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        setPreferredSize(new Dimension(560, 430));
        pack();
        setLocationRelativeTo(owner);
        load(selectedPath);
    }

    public static String show(Component parent, ChannelSftp sftp, String initialPath) {
        Window owner = SwingUtilities.getWindowAncestor(parent);
        ScriptDirectoryChooser chooser = new ScriptDirectoryChooser(owner, sftp, initialPath);
        chooser.setVisible(true);
        return chooser.selectedPath;
    }

    private void load(String rawPath) {
        if (busy) {
            return;
        }
        final String path = RemoteScriptUploads.normalizeDirectory(rawPath);
        busy = true;
        setButtonsEnabled(false);
        status.setText("正在读取目录…");
        new SwingWorker<List<RemoteDirectory>, Void>() {
            @Override
            protected List<RemoteDirectory> doInBackground() throws Exception {
                List<RemoteDirectory> result = new ArrayList<>();
                Vector<ChannelSftp.LsEntry> entries = sftp.ls(path);
                for (ChannelSftp.LsEntry entry : entries) {
                    String name = entry.getFilename();
                    if (".".equals(name) || "..".equals(name) || !entry.getAttrs().isDir()) {
                        continue;
                    }
                    result.add(new RemoteDirectory(join(path, name), name));
                }
                result.sort(Comparator.comparing(RemoteDirectory::name, String.CASE_INSENSITIVE_ORDER));
                return result;
            }

            @Override
            protected void done() {
                busy = false;
                setButtonsEnabled(true);
                try {
                    List<RemoteDirectory> dirs = get();
                    selectedPath = path;
                    pathField.setText(path);
                    dirsModel.clear();
                    dirs.forEach(dirsModel::addElement);
                    status.setText("共 " + dirs.size() + " 个子目录；双击进入，或选择后确认。");
                    status.setForeground(Theme.TEXT_FAINT);
                } catch (Exception ex) {
                    status.setText("读取失败：" + rootMessage(ex));
                    status.setForeground(Theme.RED);
                }
            }
        }.execute();
    }

    private void createDirectory() {
        if (busy) {
            return;
        }
        String name = JOptionPane.showInputDialog(this, "新目录名称（将创建在 " + selectedPath + "）：",
                "新建远程目录", JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.isBlank()) {
            return;
        }
        String safeName = RemoteScriptUploads.sanitizeFileName(name.trim());
        String path = join(selectedPath, safeName);
        try {
            sftp.mkdir(path);
            load(path);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "创建目录失败：" + rootMessage(ex),
                    "无法新建目录", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void setButtonsEnabled(boolean enabled) {
        upButton.setEnabled(enabled && !"/".equals(selectedPath));
        mkdirButton.setEnabled(enabled);
    }

    private static String join(String parent, String name) {
        return "/".equals(parent) ? "/" + name : parent + "/" + name;
    }

    private static String parent(String path) {
        if (path == null || "/".equals(path)) {
            return "/";
        }
        int slash = path.lastIndexOf('/');
        return slash <= 0 ? "/" : path.substring(0, slash);
    }

    private static String rootMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }
}

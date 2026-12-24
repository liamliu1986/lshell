package com.lshell.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Window;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Shows the open-source license of Smartchat Term (MITNC-1.0) together with
 * the notices of the bundled third-party components. The texts are bundled as
 * resources so they always match the shipped build.
 */
public final class LicenseDialog {

    private LicenseDialog() {
    }

    public static void open(Component parent) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "开源许可与第三方声明", JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(Theme.uiBold(12.5f));
        tabs.setForeground(Theme.TEXT);
        tabs.addTab("Smartchat Term 开源许可 (MITNC-1.0)", buildTextPane(readResource("/license/LICENSE.txt")));
        tabs.addTab("第三方组件与字体许可", buildTextPane(readResource("/license/THIRD-PARTY-NOTICES.md")));

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        JTextArea intro = new JTextArea(
                "Smartchat Term 以 MIT + NO CLAUDE License（MITNC-1.0）开源，欢迎 fork、修改与再分发；分发时请保留本许可声明与版权信息。"
                        + System.lineSeparator()
                        + "项目主页：https://github.com/liamliu1986/lshell");
        intro.setEditable(false);
        intro.setOpaque(false);
        intro.setFont(Theme.ui(12));
        intro.setForeground(Theme.TEXT_MUTED);
        intro.setLineWrap(true);
        intro.setWrapStyleWord(true);
        intro.setRows(2);
        root.add(intro, BorderLayout.NORTH);

        root.add(tabs, BorderLayout.CENTER);

        JButton close = Widgets.primaryButton("关闭", null);
        close.addActionListener(e -> dialog.dispose());
        JPanel footer = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 6));
        footer.setOpaque(false);
        footer.add(close);
        root.add(footer, BorderLayout.SOUTH);

        dialog.setContentPane(root);
        dialog.setMinimumSize(new Dimension(760, 560));
        dialog.pack();
        dialog.setSize(820, 620);
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
    }

    private static JScrollPane buildTextPane(String text) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setForeground(Theme.TEXT);
        area.setBackground(Theme.BG_CODE);
        area.setCaretColor(Theme.TEXT);
        area.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        JScrollPane scroll = new JScrollPane(area);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        scroll.getViewport().setBackground(Theme.BG_CODE);
        scroll.setPreferredSize(new Dimension(760, 420));
        Widgets.styleScrollBar(scroll.getVerticalScrollBar());
        return scroll;
    }

    private static String readResource(String path) {
        try (InputStream in = LicenseDialog.class.getResourceAsStream(path)) {
            if (in == null) {
                return "未找到许可声明文件：" + path;
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) >= 0) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toString(StandardCharsets.UTF_8);
        } catch (Exception ex) {
            return "读取许可声明失败：" + ex.getMessage();
        }
    }
}

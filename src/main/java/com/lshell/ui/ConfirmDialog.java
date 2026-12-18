package com.lshell.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** Small themed confirm dialog used for destructive actions. */
public final class ConfirmDialog {

    private ConfirmDialog() {
    }

    public static boolean show(Component parent, String title, String message,
                               String confirmText, boolean danger) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, title, JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setResizable(false);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);
        root.setBorder(BorderFactory.createEmptyBorder(20, 22, 16, 22));

        JPanel top = new JPanel(new BorderLayout(12, 0));
        top.setOpaque(false);
        Color accent = danger ? Theme.RED : Theme.ACCENT;
        String iconName = danger ? "alert-dot" : "info";
        JComponent tile = Widgets.iconTile(Icons.of(iconName, 20, accent), Theme.alpha(accent, 30), 40);
        top.add(tile, BorderLayout.WEST);

        JPanel texts = new JPanel(new BorderLayout(0, 6));
        texts.setOpaque(false);
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(Theme.uiBold(15));
        titleLabel.setForeground(Theme.TEXT);
        texts.add(titleLabel, BorderLayout.NORTH);

        JTextArea body = Widgets.wrapText(message, 13, Theme.TEXT_SOFT);
        body.setColumns(34);
        body.setRows(Math.max(2, countLines(message)));
        texts.add(body, BorderLayout.CENTER);
        top.add(texts, BorderLayout.CENTER);
        root.add(top, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        actions.setBorder(BorderFactory.createEmptyBorder(18, 0, 0, 0));
        JButton cancel = Widgets.secondaryButton("取消", null);
        JButton confirm = danger ? Widgets.dangerButton(confirmText, null) : Widgets.primaryButton(confirmText, null);
        actions.add(cancel);
        actions.add(confirm);
        root.add(actions, BorderLayout.SOUTH);

        boolean[] result = {false};
        cancel.addActionListener(e -> dialog.dispose());
        confirm.addActionListener(e -> {
            result[0] = true;
            dialog.dispose();
        });
        dialog.getRootPane().setDefaultButton(confirm);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        dialog.setContentPane(root);
        dialog.pack();
        dialog.setMinimumSize(new Dimension(430, dialog.getHeight()));
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        return result[0];
    }

    private static int countLines(String text) {
        if (text == null) {
            return 2;
        }
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return Math.min(8, lines);
    }

    /** Installs a click listener that runs on mouse release inside the component. */
    public static void onPress(JComponent component, Runnable action) {
        component.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && component.contains(e.getPoint())) {
                    action.run();
                }
            }
        });
    }
}

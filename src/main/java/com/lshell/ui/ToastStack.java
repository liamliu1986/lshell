package com.lshell.ui;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;

/**
 * In-app toast notifications stacked at the top center of the main window.
 * Lives in the frame's layered pane so it floats above dialogs-free content
 * without stealing focus.
 */
public class ToastStack extends JPanel {

    private static final int MAX_TOASTS = 4;
    private final List<JComponent> toasts = new ArrayList<>();
    private Runnable layoutCallback = () -> {
    };

    /** Called whenever toasts are added/removed so the host can re-measure this overlay. */
    public void setLayoutCallback(Runnable callback) {
        this.layoutCallback = callback == null ? () -> {
        } : callback;
    }

    public ToastStack() {
        setOpaque(false);
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
    }

    public void show(String message, String type) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> show(message, type));
            return;
        }
        if (message == null || message.isBlank()) {
            return;
        }
        Color accent = switch (type == null ? "info" : type) {
            case "success" -> Theme.GREEN;
            case "error" -> Theme.RED;
            case "warning" -> Theme.AMBER;
            default -> Theme.ACCENT;
        };
        String iconName = switch (type == null ? "info" : type) {
            case "success" -> "circle-check";
            case "error" -> "circle-x";
            case "warning" -> "alert";
            default -> "info";
        };
        Icon icon = Icons.of(iconName, 18, accent);
        JComponent toast = buildToast(message, icon, accent);
        while (toasts.size() >= MAX_TOASTS) {
            remove(toasts.remove(0));
        }
        toasts.add(toast);
        add(toast);
        add(Box.createVerticalStrut(8));
        revalidate();
        repaint();
        revalidateHost();
        Timer timer = new Timer(4200, e -> dismiss(toast));
        timer.setRepeats(false);
        timer.start();
    }

    public void success(String message) {
        show(message, "success");
    }

    public void error(String message) {
        show(message, "error");
    }

    public void info(String message) {
        show(message, "info");
    }

    public void warning(String message) {
        show(message, "warning");
    }

    private void dismiss(JComponent toast) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> dismiss(toast));
            return;
        }
        if (!toasts.remove(toast)) {
            return;
        }
        remove(toast);
        // Remove one spacer along with the toast.
        for (int i = 0; i < getComponentCount(); i++) {
            Component c = getComponent(i);
            if (c instanceof Box.Filler) {
                remove(i);
                break;
            }
        }
        revalidate();
        repaint();
        revalidateHost();
    }

    private void revalidateHost() {
        layoutCallback.run();
        Component parent = getParent();
        if (parent != null) {
            parent.revalidate();
            parent.repaint();
        }
    }

    private JComponent buildToast(String message, Icon icon, Color accent) {
        Widgets.CardPanel panel = new Widgets.CardPanel(new BorderLayout(10, 0), new Color(0x121e34), Theme.alpha(accent, 120), 12) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(accent);
                    g2.fillRoundRect(0, 8, 3, getHeight() - 16, 3, 3);
                } finally {
                    g2.dispose();
                }
                super.paintComponent(g);
            }
        };
        panel.setBorder(javax.swing.BorderFactory.createEmptyBorder(10, 16, 10, 8));

        JLabel iconLabel = new JLabel(icon);
        panel.add(iconLabel, BorderLayout.WEST);

        JLabel text = new JLabel(message);
        text.setFont(Theme.ui(13));
        text.setForeground(Theme.TEXT);
        int width = Math.min(560, Math.max(180, text.getFontMetrics(text.getFont()).stringWidth(message) + 12));
        text.setPreferredSize(new Dimension(width, text.getPreferredSize().height));
        panel.add(text, BorderLayout.CENTER);

        JButton close = new JButton(Icons.of("x", 14, Theme.TEXT_MUTED));
        close.setFocusable(false);
        close.setContentAreaFilled(false);
        close.setBorderPainted(false);
        close.setOpaque(false);
        close.setBorder(javax.swing.BorderFactory.createEmptyBorder(2, 2, 2, 2));
        close.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        close.addActionListener(e -> dismiss(panel));
        panel.add(close, BorderLayout.EAST);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.add(panel, BorderLayout.CENTER);
        wrapper.setAlignmentX(Component.CENTER_ALIGNMENT);
        wrapper.setPreferredSize(new Dimension(Math.min(650, panel.getPreferredSize().width),
                panel.getPreferredSize().height + 2));
        wrapper.setMaximumSize(new Dimension(Math.min(650, panel.getPreferredSize().width),
                panel.getPreferredSize().height + 2));
        return wrapper;
    }

    @Override
    public Dimension getPreferredSize() {
        int w = 0;
        int h = 0;
        for (Component c : getComponents()) {
            Dimension d = c.getPreferredSize();
            w = Math.max(w, d.width);
            h += d.height;
        }
        return new Dimension(w, h);
    }
}

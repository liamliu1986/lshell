package com.scterm.ui;

import com.formdev.flatlaf.FlatClientProperties;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.border.Border;
import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.InputStream;

/**
 * Shared Swing building blocks styled with the Scterm dark palette.
 */
public final class Widgets {

    public static final String STYLE = FlatClientProperties.STYLE;

    private Widgets() {
    }

    // ---- Panels ----------------------------------------------------------------------------

    /** A non-opaque panel that paints a rounded background and optional 1px border. */
    public static class CardPanel extends JPanel {
        private Color bg;
        private Color border;
        private int arc;
        private boolean topBorderOnly;

        public CardPanel(LayoutManager layout, Color bg, Color border, int arc) {
            super(layout);
            this.bg = bg;
            this.border = border;
            this.arc = arc;
            setOpaque(false);
        }

        public CardPanel(Color bg, Color border, int arc) {
            this(null, bg, border, arc);
        }

        public void setColors(Color bg, Color border) {
            this.bg = bg;
            this.border = border;
            repaint();
        }

        public void setTopBorderOnly(boolean topBorderOnly) {
            this.topBorderOnly = topBorderOnly;
            repaint();
        }

        @Override
        public Dimension getMaximumSize() {
            if (getParent() != null && getParent().getLayout() instanceof javax.swing.BoxLayout) {
                Dimension pref = getPreferredSize();
                return new Dimension(Integer.MAX_VALUE, pref.height);
            }
            return super.getMaximumSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                if (bg != null && w > 0 && h > 0) {
                    g2.setColor(bg);
                    if (arc > 0) {
                        g2.fill(new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, arc, arc));
                    } else {
                        g2.fillRect(0, 0, w, h);
                    }
                }
                if (border != null && w > 0 && h > 0) {
                    g2.setColor(border);
                    if (topBorderOnly) {
                        g2.fillRect(0, 0, w, 1);
                    } else if (arc > 0) {
                        g2.setStroke(new BasicStroke(1f));
                        g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, arc, arc));
                    } else {
                        g2.fillRect(0, 0, w, 1);
                        g2.fillRect(0, h - 1, w, 1);
                        g2.fillRect(0, 0, 1, h);
                        g2.fillRect(w - 1, 0, 1, h);
                    }
                }
            } finally {
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }

    public static CardPanel card(Color bg, Color border, int arc) {
        return new CardPanel(bg, border, arc);
    }

    public static CardPanel padded(int top, int left, int bottom, int right) {
        CardPanel p = new CardPanel(null, null, 0);
        p.setLayout(new BorderLayout());
        p.setBorder(BorderFactory.createEmptyBorder(top, left, bottom, right));
        return p;
    }

    public static JPanel transparent(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setOpaque(false);
        return p;
    }

    public static JPanel transparentBorder(int top, int left, int bottom, int right) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(top, left, bottom, right));
        return p;
    }

    // ---- Labels ----------------------------------------------------------------------------

    public static JLabel label(String text, float size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.ui(size));
        l.setForeground(color);
        return l;
    }

    public static JLabel boldLabel(String text, float size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.uiBold(size));
        l.setForeground(color);
        return l;
    }

    public static JLabel monoLabel(String text, float size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.mono(size));
        l.setForeground(color);
        return l;
    }

    /** Wrapping, non-selectable explanatory text (opaque background is suppressed). */
    public static JTextArea wrapText(String text, float size, Color color) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.ui(size));
        area.setForeground(color);
        area.setBorder(null);
        area.setMargin(new Insets(0, 0, 0, 0));
        return area;
    }

    /**
     * Wrapping, non-selectable text with an estimated row count so its
     * preferred height stays accurate inside BoxLayouts without an HTML pane.
     */
    public static JTextArea wrapped(String text, Font font, Color color, int charsPerLine, int maxRows) {
        String value = text == null ? "" : text;
        JTextArea area = new JTextArea(value);
        area.setEditable(false);
        area.setFocusable(true);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(font);
        area.setForeground(color);
        area.setBorder(null);
        area.setMargin(new Insets(0, 0, 0, 0));
        area.setColumns(10);
        int perLine = Math.max(8, charsPerLine);
        int lines = 0;
        for (String raw : value.split("\n", -1)) {
            lines += Math.max(1, (int) Math.ceil(displayWidth(raw) / (double) perLine));
        }
        area.setRows(Math.max(1, Math.min(Math.max(1, maxRows), lines)));
        return area;
    }

    /** Approximate monospace column count: CJK / full-width characters count as 2. */
    public static int displayWidth(String text) {
        if (text == null) {
            return 0;
        }
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            width += (c >= 0x1100 && (c <= 0x115f || (c >= 0x2e80 && c <= 0xa4cf) || (c >= 0xac00 && c <= 0xd7a3)
                    || (c >= 0xf900 && c <= 0xfaff) || (c >= 0xfe30 && c <= 0xfe4f)
                    || (c >= 0xff00 && c <= 0xff60) || (c >= 0xffe0 && c <= 0xffe6))) ? 2 : 1;
        }
        return width;
    }

    // ---- Buttons ---------------------------------------------------------------------------

    public static JButton primaryButton(String text, Icon icon) {
        JButton b = baseButton(text, icon);
        b.setFont(Theme.uiBold(13));
        b.setForeground(new Color(0x04121f));
        b.putClientProperty(STYLE, "arc: 10; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #22d3ee; foreground: #04121f; hoverBackground: #67e8f9;"
                + " pressedBackground: #0ea5b7; disabledBackground: #173247; disabledText: #5e7488;"
                + " margin: 7, 14, 7, 14;");
        return b;
    }

    public static JButton secondaryButton(String text, Icon icon) {
        JButton b = baseButton(text, icon);
        b.setForeground(Theme.TEXT);
        b.putClientProperty(STYLE, "arc: 10; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #13203a; foreground: #e6edf8; borderColor: #2b3d5a; hoverBackground: #1a2c4c;"
                + " pressedBackground: #0f1a2f; disabledBackground: #0d1627; disabledText: #5e7488;"
                + " disabledBorderColor: #1a2940; margin: 7, 14, 7, 14;");
        return b;
    }

    public static JButton ghostButton(String text, Icon icon) {
        JButton b = baseButton(text, icon);
        b.setForeground(Theme.TEXT_SOFT);
        b.putClientProperty(STYLE, "arc: 10; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0d1526; foreground: #b9c6da; hoverBackground: #15223a; pressedBackground: #101b30;"
                + " disabledBackground: #0d1526; disabledText: #44556d; margin: 6, 10, 6, 10;");
        return b;
    }

    public static JButton successButton(String text, Icon icon) {
        JButton b = baseButton(text, icon);
        b.setFont(Theme.uiBold(12));
        b.putClientProperty(STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #2bbf8f; foreground: #03170f; hoverBackground: #4adeb0; pressedBackground: #1d9e76;"
                + " disabledBackground: #173247; disabledText: #5e7488; margin: 6, 12, 6, 12;");
        return b;
    }

    public static JButton dangerButton(String text, Icon icon) {
        JButton b = baseButton(text, icon);
        b.setFont(Theme.uiBold(12));
        b.putClientProperty(STYLE, "arc: 9; borderWidth: 1; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #2a141a; foreground: #f87171; borderColor: #5b2730; hoverBackground: #3a1c24;"
                + " pressedBackground: #241117; disabledBackground: #1b1218; disabledText: #7a5258;"
                + " margin: 6, 12, 6, 12;");
        return b;
    }

    public static JButton iconButton(Icon icon, String tooltip) {
        JButton b = new JButton(icon);
        b.setToolTipText(tooltip);
        b.setFocusable(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setPreferredSize(new Dimension(32, 32));
        b.setMinimumSize(new Dimension(32, 32));
        b.setMaximumSize(new Dimension(32, 32));
        b.putClientProperty(STYLE, "arc: 9; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #0d1526; hoverBackground: #1a2c4c; pressedBackground: #13203a; margin: 0, 0, 0, 0;");
        return b;
    }

    private static JButton baseButton(String text, Icon icon) {
        JButton b = new JButton(text, icon);
        b.setFont(Theme.ui(13));
        b.setFocusPainted(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setIconTextGap(7);
        b.setHorizontalAlignment(SwingConstants.CENTER);
        return b;
    }

    /** Flat, clickable text link. */
    public static JButton linkButton(String text, Color color) {
        JButton b = new JButton(text);
        b.setFont(Theme.uiBold(12));
        b.setForeground(color);
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setOpaque(false);
        b.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    // ---- Inputs ----------------------------------------------------------------------------

    public static JTextField textField(String placeholder) {
        JTextField field = new JTextField();
        field.setFont(Theme.ui(13));
        field.setForeground(Theme.TEXT);
        field.setCaretColor(Theme.TEXT);
        field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
        field.putClientProperty(STYLE, "arc: 10; borderWidth: 1; focusWidth: 1; innerFocusWidth: 0;"
                + " background: #0b1322; foreground: #e6edf8; borderColor: #22324c;"
                + " focusedBorderColor: #22d3ee; margin: 6, 10, 6, 10;");
        return field;
    }

    public static JPasswordField passwordField(String placeholder) {
        JPasswordField field = new JPasswordField();
        field.setFont(Theme.ui(13));
        field.setForeground(Theme.TEXT);
        field.setCaretColor(Theme.TEXT);
        field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
        field.putClientProperty(FlatClientProperties.STYLE, "showRevealButton: true;");
        field.putClientProperty(STYLE, "arc: 10; borderWidth: 1; focusWidth: 1; innerFocusWidth: 0;"
                + " background: #0b1322; foreground: #e6edf8; borderColor: #22324c;"
                + " focusedBorderColor: #22d3ee; margin: 6, 10, 6, 10;");
        return field;
    }

    /** Applies the standard input style to a combo box or other text-like component. */
    public static void styleInput(JComponent component) {
        component.putClientProperty(STYLE, "arc: 10; borderWidth: 1; focusWidth: 1; innerFocusWidth: 0;"
                + " background: #0b1322; foreground: #e6edf8; borderColor: #22324c;"
                + " focusedBorderColor: #22d3ee; buttonBackground: #0b1322; arrowType: chevron;");
    }

    /**
     * Styles a borderless JTextArea as a rounded, filled input. FlatLaf's text
     * area UI does not support border style keys, so the background and focus
     * ring are painted by a custom border instead.
     */
    public static void roundedTextArea(JTextArea area) {
        final Color normal = new Color(0x22324c);
        final Color focused = Theme.BORDER_FOCUS;
        final Color[] stroke = {normal};
        area.setOpaque(false);
        area.setBorder(new javax.swing.border.AbstractBorder() {
            @Override
            public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(Theme.BG_INPUT);
                    g2.fill(new RoundRectangle2D.Float(x, y, w - 1f, h - 1f, 12f, 12f));
                    g2.setColor(stroke[0]);
                    g2.setStroke(new BasicStroke(1f));
                    g2.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 2f, h - 2f, 12f, 12f));
                } finally {
                    g2.dispose();
                }
            }

            @Override
            public Insets getBorderInsets(Component c, Insets insets) {
                insets.set(6, 10, 6, 10);
                return insets;
            }
        });
        area.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusGained(java.awt.event.FocusEvent e) {
                stroke[0] = focused;
                area.repaint();
            }

            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                stroke[0] = normal;
                area.repaint();
            }
        });
    }

    // ---- Scrolling -------------------------------------------------------------------------

    public static JScrollPane scroll(Component view) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        sp.getVerticalScrollBar().setUnitIncrement(18);
        sp.getVerticalScrollBar().setBlockIncrement(120);
        styleScrollBar(sp.getVerticalScrollBar());
        return sp;
    }

    public static void styleScrollBar(JScrollBar bar) {
        bar.putClientProperty(STYLE, "width: 9; thumbArc: 9; thumbInsets: 2, 2, 2, 2;"
                + " track: #070b14; thumb: #22324c; hoverThumbColor: #33496e; pressedThumbColor: #45608f;"
                + " showButtons: false;");
    }

    // ---- Decorative ------------------------------------------------------------------------

    /** Loads the shared brand artwork packaged in the desktop JAR. */
    static BufferedImage loadBrandImage() {
        try (InputStream in = Widgets.class.getResourceAsStream("/brand-mark-128.png")) {
            if (in != null) {
                return ImageIO.read(in);
            }
        } catch (Exception ignored) {
            // Use the vector fallback below if the resource is unavailable.
        }
        return null;
    }

    /** Brand mark rendered from the same artwork used by installers and launchers. */
    public static class BrandMark extends JComponent {
        private static final BufferedImage ARTWORK = loadBrandImage();
        private final int size;

        public BrandMark(int size) {
            this.size = size;
            setOpaque(false);
            setPreferredSize(new Dimension(size, size));
            setMinimumSize(new Dimension(size, size));
            setMaximumSize(new Dimension(size, size));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                int s = Math.min(getWidth(), getHeight());
                if (ARTWORK != null) {
                    g2.drawImage(ARTWORK, 0, 0, s, s, null);
                    return;
                }
                paintFallback(g2, s);
            } finally {
                g2.dispose();
            }
        }

        static void paintFallback(Graphics2D g2, int s) {
            RoundRectangle2D shape = new RoundRectangle2D.Float(0, 0, s, s, s * 0.226f, s * 0.226f);
            g2.setPaint(new GradientPaint(0, 0, new Color(0x081627), s, s, new Color(0x6366f1)));
            g2.fill(shape);
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(Math.max(1.8f, s * 0.078f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            float left = s * 0.363f;
            float midX = s * 0.488f;
            float topY = s * 0.459f;
            float midY = s * 0.584f;
            float bottomY = s * 0.709f;
            g2.drawLine(Math.round(left), Math.round(topY), Math.round(midX), Math.round(midY));
            g2.drawLine(Math.round(midX), Math.round(midY), Math.round(left), Math.round(bottomY));
            g2.drawLine(Math.round(s * 0.553f), Math.round(bottomY), Math.round(s * 0.678f), Math.round(bottomY));
        }
    }

    /** A small colored status dot. */
    public static class Dot extends JComponent {
        private Color color;
        private final int size;

        public Dot(Color color, int size) {
            this.color = color;
            this.size = size;
            setOpaque(false);
            Dimension d = new Dimension(size + 2, size + 2);
            setPreferredSize(d);
            setMinimumSize(d);
            setMaximumSize(d);
        }

        public void setColor(Color color) {
            if (color != null && !color.equals(this.color)) {
                this.color = color;
                repaint();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int c = 1;
                g2.setColor(Theme.alpha(color, 55));
                g2.fillOval(c - 1, c - 1, size + 2, size + 2);
                g2.setColor(color);
                g2.fillOval(c, c, size, size);
            } finally {
                g2.dispose();
            }
        }
    }

    /** A badge with tinted background, e.g. a protocol or group tag. */
    public static JLabel badge(String text, Color fg, Color bg) {
        JLabel l = new JLabel(text, SwingConstants.CENTER) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(bg);
                    g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), getHeight(), getHeight()));
                } finally {
                    g2.dispose();
                }
                super.paintComponent(g);
            }
        };
        l.setFont(Theme.uiBold(11));
        l.setForeground(fg);
        l.setOpaque(false);
        l.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        return l;
    }

    /** A vertical accent icon tile (rounded square with tinted background). */
    public static JComponent iconTile(Icon icon, Color bg, int size) {
        JComponent tile = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(bg);
                    g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                } finally {
                    g2.dispose();
                }
            }
        };
        tile.setOpaque(false);
        tile.setLayout(new BorderLayout());
        JLabel label = new JLabel(icon);
        label.setHorizontalAlignment(SwingConstants.CENTER);
        tile.add(label, BorderLayout.CENTER);
        Dimension d = new Dimension(size, size);
        tile.setPreferredSize(d);
        tile.setMinimumSize(d);
        tile.setMaximumSize(d);
        return tile;
    }

    /** Adds a hand cursor and click handler to any component. */
    public static void onClick(JComponent component, Runnable action) {
        component.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        component.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1) {
                    action.run();
                }
            }
        });
    }

    public static Border gap(int top, int left, int bottom, int right) {
        return BorderFactory.createEmptyBorder(top, left, bottom, right);
    }

    public static JPanel vstack(int gap) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new javax.swing.BoxLayout(p, javax.swing.BoxLayout.Y_AXIS));
        if (gap > 0) {
            p.setBorder(BorderFactory.createEmptyBorder(gap / 2, 0, gap / 2, 0));
        }
        return p;
    }

    public static JPanel hbox(int gap, Component... components) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, gap, 0));
        p.setOpaque(false);
        for (Component c : components) {
            p.add(c);
        }
        return p;
    }

    /** Simple centered text used for empty states. */
    public static JLabel centered(JLabel label) {
        label.setHorizontalAlignment(SwingConstants.CENTER);
        return label;
    }

    public static String ellipsis(String text, Font font, int maxWidth) {
        if (text == null) {
            return "";
        }
        FontMetrics fm = new JLabel().getFontMetrics(font);
        if (fm.stringWidth(text) <= maxWidth) {
            return text;
        }
        String suffix = "…";
        int end = text.length();
        while (end > 0 && fm.stringWidth(text.substring(0, end) + suffix) > maxWidth) {
            end--;
        }
        return text.substring(0, Math.max(0, end)) + suffix;
    }
}

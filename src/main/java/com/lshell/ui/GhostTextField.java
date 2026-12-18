package com.lshell.ui;

import javax.swing.JTextField;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

/**
 * Single-line command input that renders an AI-suggested suffix as inline
 * ghost text after the typed content. Tab accepts the ghost suggestion.
 */
public class GhostTextField extends JTextField {

    private static final Color GHOST_COLOR = new Color(0x8095b5);
    private static final Color CHIP_BG = new Color(0x16243d);
    private static final Color CHIP_BORDER = new Color(0x2b3d5a);
    private static final Color CHIP_TEXT = new Color(0x9db0ca);

    private String ghost = "";
    private String placeholder = "";

    public GhostTextField() {
        // Tab must reach our "accept ghost" key binding instead of moving focus.
        setFocusTraversalKeysEnabled(false);
    }

    public String ghost() {
        return ghost;
    }

    /**
     * Sets the hint shown when the field is empty. Painted with the UI font
     * (not the monospace command font) so Chinese hints render correctly.
     */
    public void setPlaceholder(String text) {
        String next = text == null ? "" : text;
        if (!next.equals(placeholder)) {
            placeholder = next;
            repaint();
        }
    }

    public void setGhost(String suggestion) {
        String next = suggestion == null ? "" : suggestion;
        if (!next.equals(ghost)) {
            ghost = next;
            repaint();
        }
    }

    public boolean hasGhost() {
        return !ghost.isEmpty();
    }

    /** Appends the ghost suggestion to the typed text. Returns false if none. */
    public boolean acceptGhost() {
        if (ghost.isEmpty() || !isEnabled()) {
            return false;
        }
        String next = getText() + ghost;
        ghost = "";
        setText(next);
        setCaretPosition(next.length());
        repaint();
        return true;
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (getText() == null || getText().isEmpty()) {
            if (!placeholder.isEmpty() && getWidth() > 0) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g2.setFont(Theme.ui(13.5f));
                    g2.setColor(isEnabled() ? Theme.TEXT_FAINT : new Color(0x4a5a72));
                    FontMetrics fm = g2.getFontMetrics();
                    int baseline = getBaseline(getWidth(), getHeight());
                    if (baseline < 0) {
                        baseline = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
                    }
                    g2.clipRect(getInsets().left, 0, Math.max(0, getWidth() - getInsets().left - getInsets().right), getHeight());
                    g2.drawString(placeholder, getInsets().left, baseline);
                } finally {
                    g2.dispose();
                }
            }
            return;
        }
        if (ghost.isEmpty() || !isEnabled()) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            int insetsLeft = getInsets().left;
            int insetsRight = getInsets().right;
            int available = getWidth() - insetsLeft - insetsRight;
            int textWidth = fm.stringWidth(getText());
            int ghostWidth = fm.stringWidth(ghost);
            int chipW = 30;
            if (textWidth + ghostWidth + 10 <= available - chipW) {
                g2.clipRect(insetsLeft, 0, Math.max(0, available), getHeight());
                int baseline = getBaseline(getWidth(), getHeight());
                if (baseline < 0) {
                    baseline = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
                }
                g2.setColor(GHOST_COLOR);
                g2.drawString(ghost, insetsLeft + textWidth, baseline);
            }
            // Draw a small "Tab" keycap on the trailing edge as an acceptance hint.
            int chipH = 19;
            int chipX = getWidth() - insetsRight - chipW - 4;
            int chipY = (getHeight() - chipH) / 2;
            RoundRectangle2D chip = new RoundRectangle2D.Float(chipX, chipY, chipW, chipH, 7, 7);
            g2.setColor(CHIP_BG);
            g2.fill(chip);
            g2.setColor(CHIP_BORDER);
            g2.draw(chip);
            g2.setFont(Theme.uiBold(10));
            FontMetrics chipFm = g2.getFontMetrics();
            String label = "Tab";
            int tx = chipX + (chipW - chipFm.stringWidth(label)) / 2;
            int ty = chipY + (chipH - chipFm.getHeight()) / 2 + chipFm.getAscent();
            g2.setColor(CHIP_TEXT);
            g2.drawString(label, tx, ty);
        } finally {
            g2.dispose();
        }
    }
}

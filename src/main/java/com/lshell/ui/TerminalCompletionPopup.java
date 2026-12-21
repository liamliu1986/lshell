package com.lshell.ui;

import com.lshell.dto.AiDtos.CompletionSuggestion;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Floating candidate list shown inside the terminal after the AI predicts up
 * to 10 command completions. Each row shows the completed command plus a short
 * explanation so the user can choose quickly. Rows are clickable and
 * keyboard-navigable; picking a row only fills the terminal input and never
 * executes the command.
 */
final class TerminalCompletionPopup extends JPanel {

    private static final int ROW_HEIGHT = 46;
    private static final int ROW_GAP = 2;
    private static final int POPUP_WIDTH = 600;

    private final Consumer<Integer> onPick;
    private final Runnable onSizeChanged;
    private final JLabel titleLabel;
    private final JLabel statusLabel;
    private final JLabel messageLabel;
    private final JPanel body = new JPanel();
    private final JPanel rowsPanel = new JPanel();
    private final List<SuggestionRow> rows = new ArrayList<>();

    private List<CompletionSuggestion> suggestions = List.of();
    private String inputPrefix = "";
    private int selectedIndex = -1;

    TerminalCompletionPopup(Consumer<Integer> onPick, Runnable onSizeChanged) {
        super(new BorderLayout(0, 6));
        this.onPick = onPick;
        this.onSizeChanged = onSizeChanged == null ? () -> {
        } : onSizeChanged;
        setOpaque(false);
        setFocusable(false);
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        titleLabel = new JLabel("✦ AI 补全预测");
        titleLabel.setFont(Theme.uiBold(12));
        titleLabel.setForeground(Theme.ACCENT_BRIGHT);
        statusLabel = new JLabel("");
        statusLabel.setFont(Theme.ui(11));
        statusLabel.setForeground(Theme.TEXT_FAINT);
        statusLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        header.add(titleLabel, BorderLayout.WEST);
        header.add(statusLabel, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        body.setOpaque(false);
        body.setLayout(new BorderLayout());
        rowsPanel.setOpaque(false);
        rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
        messageLabel = new JLabel("", SwingConstants.LEFT);
        messageLabel.setFont(Theme.ui(12));
        messageLabel.setForeground(Theme.TEXT_MUTED);
        messageLabel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        body.add(rowsPanel, BorderLayout.CENTER);
        add(body, BorderLayout.CENTER);
    }

    void showLoading() {
        suggestions = List.of();
        selectedIndex = -1;
        rows.clear();
        rowsPanel.removeAll();
        messageLabel.setText("正在生成补全预测…");
        messageLabel.setForeground(Theme.TEXT_MUTED);
        rowsPanel.add(messageLabel);
        statusLabel.setText("请稍候");
        refresh();
    }

    void showMessage(String message) {
        suggestions = List.of();
        selectedIndex = -1;
        rows.clear();
        rowsPanel.removeAll();
        messageLabel.setText(message == null ? "" : message);
        messageLabel.setForeground(Theme.TEXT_MUTED);
        rowsPanel.add(messageLabel);
        statusLabel.setText("Esc 关闭");
        refresh();
    }

    void showSuggestions(List<CompletionSuggestion> items, String inputPrefix) {
        suggestions = items == null ? List.of() : List.copyOf(items);
        this.inputPrefix = inputPrefix == null ? "" : inputPrefix;
        selectedIndex = suggestions.isEmpty() ? -1 : 0;
        rows.clear();
        rowsPanel.removeAll();
        for (int i = 0; i < suggestions.size(); i++) {
            if (i > 0) {
                rowsPanel.add(Box.createVerticalStrut(ROW_GAP));
            }
            SuggestionRow row = new SuggestionRow(i, suggestions.get(i), this.inputPrefix);
            rows.add(row);
            rowsPanel.add(row);
        }
        statusLabel.setText("↑↓ 选择 · Enter 填入 · Esc 关闭");
        updateRowStates();
        refresh();
    }

    void clear() {
        suggestions = List.of();
        selectedIndex = -1;
        rows.clear();
        rowsPanel.removeAll();
        refresh();
    }

    boolean hasSelection() {
        return !suggestions.isEmpty() && selectedIndex >= 0 && selectedIndex < suggestions.size();
    }

    int selectedIndex() {
        return selectedIndex;
    }

    String selectedSuggestion() {
        return hasSelection() ? suggestions.get(selectedIndex).suffix() : null;
    }

    String suggestionAt(int index) {
        return index >= 0 && index < suggestions.size() ? suggestions.get(index).suffix() : null;
    }

    void moveSelection(int delta) {
        if (suggestions.isEmpty()) {
            return;
        }
        int next = selectedIndex < 0 ? (delta >= 0 ? 0 : suggestions.size() - 1) : selectedIndex + delta;
        next = ((next % suggestions.size()) + suggestions.size()) % suggestions.size();
        selectedIndex = next;
        updateRowStates();
    }

    void setSelectedIndex(int index) {
        if (index >= 0 && index < suggestions.size()) {
            selectedIndex = index;
            updateRowStates();
        }
    }

    private void updateRowStates() {
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).setSelected(i == selectedIndex);
        }
    }

    private void refresh() {
        revalidate();
        repaint();
        onSizeChanged.run();
    }

    @Override
    public Dimension getPreferredSize() {
        Insets in = getInsets();
        int headerHeight = Math.max(titleLabel.getPreferredSize().height, statusLabel.getPreferredSize().height);
        int bodyHeight;
        if (rows.isEmpty()) {
            bodyHeight = Math.max(24, messageLabel.getPreferredSize().height + 8);
        } else {
            bodyHeight = rows.size() * ROW_HEIGHT + Math.max(0, rows.size() - 1) * ROW_GAP;
        }
        return new Dimension(POPUP_WIDTH, in.top + in.bottom + headerHeight + 6 + bodyHeight);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            g2.setColor(new Color(0x0b1424));
            g2.fillRoundRect(0, 0, w - 1, h - 1, 14, 14);
            g2.setColor(new Color(0x2a4660));
            g2.drawRoundRect(0, 0, w - 1, h - 1, 14, 14);
            g2.setColor(Theme.alpha(Theme.ACCENT, 90));
            g2.drawLine(14, 1, w - 15, 1);
        } finally {
            g2.dispose();
        }
    }

    private final class SuggestionRow extends JComponent {

        private final int index;
        private final String suffix;
        private final String fullCommand;
        private final String description;
        private boolean selected;
        private boolean hover;

        private SuggestionRow(int index, CompletionSuggestion suggestion, String prefix) {
            this.index = index;
            this.suffix = suggestion == null ? "" : suggestion.suffix();
            this.description = suggestion == null ? "" : suggestion.description();
            this.fullCommand = (prefix == null ? "" : prefix) + this.suffix;
            setOpaque(false);
            setFocusable(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            String tip = description.isEmpty()
                    ? "填入终端：" + fullCommand + "（不会自动执行）"
                    : description + " — 填入终端：" + fullCommand + "（不会自动执行）";
            setToolTipText(tip);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1) {
                        onPick.accept(index);
                    }
                }
            });
        }

        private void setSelected(boolean selected) {
            if (this.selected != selected) {
                this.selected = selected;
                repaint();
            }
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(200, ROW_HEIGHT);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, ROW_HEIGHT);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                if (selected || hover) {
                    g2.setColor(selected ? Theme.alpha(Theme.ACCENT, 34) : Theme.BG_CARD_HOVER);
                    g2.fillRoundRect(0, 0, w, h, 8, 8);
                }
                if (selected) {
                    g2.setColor(Theme.alpha(Theme.ACCENT, 120));
                    g2.drawRoundRect(0, 0, w - 1, h - 1, 8, 8);
                }
                int badgeW = 24;
                int badgeH = 18;
                int badgeX = 6;
                int badgeY = (h - badgeH) / 2;
                RoundRectangle2D badge = new RoundRectangle2D.Float(badgeX, badgeY, badgeW, badgeH, 6, 6);
                g2.setColor(selected ? Theme.alpha(Theme.ACCENT, 48) : new Color(0x15243c));
                g2.fill(badge);
                g2.setFont(Theme.uiBold(10.5f));
                String number = String.valueOf(index + 1);
                FontMetrics badgeFm = g2.getFontMetrics();
                g2.setColor(selected ? Theme.ACCENT_BRIGHT : Theme.TEXT_MUTED);
                g2.drawString(number,
                        badgeX + (badgeW - badgeFm.stringWidth(number)) / 2,
                        badgeY + (badgeH - badgeFm.getHeight()) / 2 + badgeFm.getAscent());

                int textX = badgeX + badgeW + 8;
                int available = w - textX - 10;
                if (available <= 0) {
                    return;
                }
                boolean hasDesc = !description.isEmpty();
                Font mono = Theme.mono(12.5f);
                g2.setFont(mono);
                FontMetrics fm = g2.getFontMetrics();
                String clipped = ellipsize(fullCommand, fm, available);
                int prefixVisible = Math.min(clipped.length(), inputPrefix.length());
                int baseline;
                if (hasDesc) {
                    baseline = 6 + fm.getAscent();
                } else {
                    baseline = (h - fm.getHeight()) / 2 + fm.getAscent();
                }
                if (prefixVisible > 0) {
                    g2.setColor(Theme.TEXT_MUTED);
                    g2.drawString(clipped.substring(0, prefixVisible), textX, baseline);
                }
                if (prefixVisible < clipped.length()) {
                    g2.setColor(selected ? Theme.TEXT : Theme.TEXT_SOFT);
                    g2.drawString(clipped.substring(prefixVisible),
                            textX + fm.stringWidth(clipped.substring(0, prefixVisible)), baseline);
                }
                if (hasDesc) {
                    Font descFont = Theme.ui(11f);
                    g2.setFont(descFont);
                    FontMetrics descFm = g2.getFontMetrics();
                    int descBaseline = 6 + fm.getHeight() + 1 + descFm.getAscent();
                    if (descBaseline + descFm.getDescent() > h - 3) {
                        descBaseline = h - 4 - descFm.getDescent();
                    }
                    String clippedDesc = ellipsize(description, descFm, available);
                    g2.setColor(selected ? Theme.TEXT_SOFT : Theme.TEXT_MUTED);
                    g2.drawString(clippedDesc, textX, descBaseline);
                }
            } finally {
                g2.dispose();
            }
        }

        private String ellipsize(String text, FontMetrics fm, int maxWidth) {
            if (fm.stringWidth(text) <= maxWidth) {
                return text;
            }
            String ellipsis = "…";
            int ellipsisW = fm.stringWidth(ellipsis);
            int end = text.length();
            while (end > 0 && fm.stringWidth(text.substring(0, end)) + ellipsisW > maxWidth) {
                end--;
            }
            return text.substring(0, end) + ellipsis;
        }
    }
}

package com.scterm.ui;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Bottom dock for session-bound tools such as the resource dashboard and file
 * manager. It keeps the terminal/console visible above the tools and can be
 * collapsed to a compact tab strip.
 */
final class BottomToolDock extends JPanel {

    private final CardLayout contentLayout = new CardLayout();
    private final JPanel contentPanel = new JPanel(contentLayout);
    private final JPanel tabsPanel = Widgets.transparent(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final ButtonGroup tabGroup = new ButtonGroup();
    private final Map<String, JToggleButton> tabs = new LinkedHashMap<>();
    private final Map<String, String> collapsedSummaries = new LinkedHashMap<>();
    private final JLabel summaryLabel = Widgets.label("", 12f, Theme.TEXT_SOFT);
    private final JButton collapseButton;
    private final JComponent resizeHandle;

    private String activeTool;
    private boolean collapsed;
    private int expandedHeight = 320;
    private Consumer<String> toolActivatedListener;
    private Runnable collapsedChangedListener;

    BottomToolDock() {
        super(new BorderLayout(0, 0));
        setOpaque(true);
        setBackground(Theme.BG_PANEL);
        setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER_STRONG));

        resizeHandle = new ResizeHandle();

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(true);
        header.setBackground(Theme.BG_PANEL);
        header.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        header.add(tabsPanel, BorderLayout.WEST);
        summaryLabel.setBorder(BorderFactory.createEmptyBorder(0, 14, 0, 14));
        header.add(summaryLabel, BorderLayout.CENTER);

        collapseButton = Widgets.iconButton(Icons.of("chevron-down", 15, Theme.TEXT_MUTED), "最小化底部工具");
        collapseButton.addActionListener(e -> setCollapsed(!collapsed));
        JPanel actions = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        actions.add(collapseButton);
        header.add(actions, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(resizeHandle, BorderLayout.NORTH);
        north.add(header, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        contentPanel.setOpaque(true);
        contentPanel.setBackground(Theme.BG_ROOT);
        contentPanel.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER));
        add(contentPanel, BorderLayout.CENTER);

        setMinimumSize(new Dimension(520, 42));
        setCollapsed(false);
        setPreferredSize(new Dimension(900, expandedHeight));
    }

    void addTool(String key, String title, Icon icon, JComponent component) {
        if (key == null || component == null || tabs.containsKey(key)) {
            return;
        }
        contentPanel.add(component, key);

        JToggleButton tab = new JToggleButton(title, icon) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    if (isSelected()) {
                        g2.setColor(Theme.alpha(Theme.ACCENT, 26));
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                    } else if (getModel().isRollover()) {
                        g2.setColor(Theme.BG_ELEVATED);
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                    }
                } finally {
                    g2.dispose();
                }
                super.paintComponent(g);
            }
        };
        tab.setFocusable(false);
        tab.setContentAreaFilled(false);
        tab.setBorderPainted(false);
        tab.setOpaque(false);
        tab.setFont(Theme.uiBold(12.5f));
        tab.setForeground(Theme.TEXT_MUTED);
        tab.setIconTextGap(6);
        tab.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        tab.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        tab.addActionListener(e -> {
            setCollapsed(false);
            activateTool(key, true);
        });
        tabGroup.add(tab);
        tabs.put(key, tab);
        tabsPanel.add(tab);

        if (activeTool == null) {
            activateTool(key, false);
        }
    }

    void setActiveTool(String key) {
        activateTool(key, false);
    }

    String getActiveTool() {
        return activeTool;
    }

    void setCollapsedSummary(String tool, String summary) {
        if (tool == null || !tabs.containsKey(tool)) {
            return;
        }
        if (summary == null || summary.isBlank()) {
            collapsedSummaries.remove(tool);
        } else {
            collapsedSummaries.put(tool, summary);
        }
        updateSummaryLabel();
    }

    void setCollapsed(boolean collapsed) {
        if (this.collapsed == collapsed) {
            updateCollapseButton();
            return;
        }
        this.collapsed = collapsed;
        contentPanel.setVisible(!collapsed);
        resizeHandle.setVisible(!collapsed);
        setPreferredSize(new Dimension(getWidth() > 0 ? getWidth() : 900,
                collapsed ? 43 : expandedHeight));
        updateCollapseButton();
        updateSummaryLabel();
        revalidate();
        repaint();
        if (collapsedChangedListener != null) {
            collapsedChangedListener.run();
        }
    }

    boolean isCollapsed() {
        return collapsed;
    }

    JLabel getSummaryLabelForTest() {
        return summaryLabel;
    }

    void setOnToolActivated(Consumer<String> listener) {
        this.toolActivatedListener = listener;
    }

    void setOnCollapsedChanged(Runnable listener) {
        this.collapsedChangedListener = listener;
    }

    private void activateTool(String key, boolean notify) {
        JToggleButton tab = tabs.get(key);
        if (tab == null) {
            return;
        }
        boolean changed = !key.equals(activeTool);
        activeTool = key;
        if (!tab.isSelected()) {
            tab.setSelected(true);
        }
        contentLayout.show(contentPanel, key);
        updateSummaryLabel();
        if (changed && notify && toolActivatedListener != null) {
            toolActivatedListener.accept(key);
        }
    }

    private void updateSummaryLabel() {
        String summary = collapsed ? collapsedSummaries.get(activeTool) : null;
        boolean visible = collapsed && summary != null && !summary.isBlank();
        summaryLabel.setText(visible ? summary : "");
        summaryLabel.setToolTipText(visible ? summary : null);
        summaryLabel.setVisible(visible);
    }

    private void updateCollapseButton() {
        collapseButton.setIcon(Icons.of(collapsed ? "chevron-up" : "chevron-down", 15, Theme.TEXT_MUTED));
        collapseButton.setToolTipText(collapsed ? "展开底部工具" : "最小化底部工具");
    }

    private final class ResizeHandle extends JComponent {
        private int dragStartY;
        private int startHeight;

        private ResizeHandle() {
            setPreferredSize(new Dimension(1, 5));
            setCursor(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (collapsed) {
                        return;
                    }
                    dragStartY = e.getYOnScreen();
                    startHeight = BottomToolDock.this.getHeight();
                }
            });
            addMouseMotionListener(new MouseAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    if (collapsed) {
                        return;
                    }
                    int nextHeight = Math.max(150, Math.min(560, startHeight + dragStartY - e.getYOnScreen()));
                    expandedHeight = nextHeight;
                    setPreferredSize(new Dimension(getWidth(), nextHeight));
                    BottomToolDock.this.revalidate();
                    var parent = BottomToolDock.this.getParent();
                    if (parent != null) {
                        parent.revalidate();
                    }
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(Theme.BORDER);
                g2.fillRect(0, getHeight() - 1, getWidth(), 1);
                g2.setColor(Theme.TEXT_FAINT);
                int center = getWidth() / 2;
                g2.fillRoundRect(center - 22, 1, 44, 3, 2, 2);
            } finally {
                g2.dispose();
            }
        }
    }
}

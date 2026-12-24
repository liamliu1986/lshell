package com.scterm.ui;

import javax.swing.JWindow;
import javax.swing.JComponent;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseEvent;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Non-focus-stealing completion window. The chat text area keeps keyboard
 * focus while candidates are shown; mouse clicks on candidates still work.
 */
final class MentionPopupWindow extends JWindow {

    private static final Set<MentionPopupWindow> OPEN_WINDOWS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static boolean outsideClickListenerInstalled;

    private final JComponent anchor;
    private final Runnable onOutsideClose;

    MentionPopupWindow(JComponent anchor, JComponent content, Runnable onOutsideClose) {
        super(SwingUtilities.getWindowAncestor(anchor));
        this.anchor = anchor;
        this.onOutsideClose = onOutsideClose == null ? () -> setVisible(false) : onOutsideClose;
        setFocusableWindowState(false);
        setFocusCycleRoot(false);
        setContentPane(content);
        installOutsideClickListener();
    }

    void showBelowAnchor() {
        pack();
        Point location = new Point(6, -getHeight() - 4);
        SwingUtilities.convertPointToScreen(location, anchor);

        GraphicsConfiguration configuration = anchor.getGraphicsConfiguration();
        Rectangle screen = configuration.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
        int minX = screen.x + insets.left + 4;
        int maxX = screen.x + screen.width - insets.right - getWidth() - 4;
        int minY = screen.y + insets.top + 4;
        int maxY = screen.y + screen.height - insets.bottom - getHeight() - 4;

        int x = clamp(location.x, minX, maxX);
        int y = location.y;
        if (y < minY) {
            y = Math.min(anchor.getLocationOnScreen().y + anchor.getHeight() + 4, maxY);
        }
        setLocation(x, clamp(y, minY, maxY));
        OPEN_WINDOWS.add(this);
        setVisible(true);
    }

    @Override
    public void setVisible(boolean visible) {
        if (!visible) {
            OPEN_WINDOWS.remove(this);
        }
        super.setVisible(visible);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private static synchronized void installOutsideClickListener() {
        if (outsideClickListenerInstalled) {
            return;
        }
        outsideClickListenerInstalled = true;
        Toolkit.getDefaultToolkit().addAWTEventListener(new AWTEventListener() {
            @Override
            public void eventDispatched(AWTEvent event) {
                if (!(event instanceof MouseEvent mouseEvent)
                        || mouseEvent.getID() != MouseEvent.MOUSE_PRESSED
                        || OPEN_WINDOWS.isEmpty()) {
                    return;
                }
                Object source = mouseEvent.getSource();
                for (MentionPopupWindow window : Set.copyOf(OPEN_WINDOWS)) {
                    if (!window.isVisible()) {
                        OPEN_WINDOWS.remove(window);
                        continue;
                    }
                    boolean insideAnchor = source instanceof Component component
                            && SwingUtilities.isDescendingFrom(component, window.anchor);
                    boolean insidePopup = source instanceof Component component
                            && SwingUtilities.isDescendingFrom(component, window);
                    if (!insideAnchor && !insidePopup) {
                        window.onOutsideClose.run();
                    }
                }
            }
        }, AWTEvent.MOUSE_EVENT_MASK);
    }
}

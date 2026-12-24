package com.lshell.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import java.awt.BorderLayout;
import java.awt.GraphicsEnvironment;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class BottomToolDockTest {

    @Test
    void dockKeepsToolStateAndExpandsWhenCollapsedTabClicked() {
        assumeFalse(GraphicsEnvironment.isHeadless());

        BottomToolDock dock = new BottomToolDock();
        JComponent dashboard = new JPanel();
        JComponent files = new JTextArea();
        dock.addTool("dashboard", "资源看板", null, dashboard);
        dock.addTool("files", "文件管理", null, files);

        AtomicReference<String> activated = new AtomicReference<>();
        AtomicInteger collapsedChanges = new AtomicInteger();
        dock.setOnToolActivated(activated::set);
        dock.setOnCollapsedChanged(collapsedChanges::incrementAndGet);

        assertEquals("dashboard", dock.getActiveTool());
        dock.setCollapsed(true);
        assertTrue(dock.isCollapsed());
        assertEquals(43, dock.getPreferredSize().height);
        JComponent content = (JComponent) ((BorderLayout) dock.getLayout())
                .getLayoutComponent(BorderLayout.CENTER);
        assertFalse(content.isVisible());

        JToggleButton filesTab = findTab(dock, "文件管理");
        filesTab.doClick();

        assertFalse(dock.isCollapsed());
        assertEquals("files", dock.getActiveTool());
        assertEquals("files", activated.get());
        assertTrue(content.isVisible());
        assertTrue(collapsedChanges.get() >= 2);
    }

    private JToggleButton findTab(BottomToolDock dock, String text) {
        for (java.awt.Component component : dock.getComponents()) {
            if (component instanceof JPanel north) {
                for (java.awt.Component northChild : north.getComponents()) {
                    if (northChild instanceof JPanel header) {
                        for (java.awt.Component headerChild : header.getComponents()) {
                            if (headerChild instanceof JPanel tabs) {
                                for (java.awt.Component tab : tabs.getComponents()) {
                                    if (tab instanceof JToggleButton button && text.equals(button.getText())) {
                                        return button;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("未找到底部 Dock 标签：" + text);
    }
}

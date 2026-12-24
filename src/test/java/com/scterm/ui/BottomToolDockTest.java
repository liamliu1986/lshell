package com.scterm.ui;

import com.scterm.monitor.SystemMetricsCollector.SystemMetrics;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import java.awt.BorderLayout;
import java.awt.GraphicsEnvironment;
import java.util.List;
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
        dock.setCollapsedSummary("dashboard",
                "CPU 使用率 12.3% · 内存使用率 45.6% · 网络流量 下行 1.2 MB/s · 上行 34.0 KB/s");
        dock.setCollapsed(true);
        assertTrue(dock.isCollapsed());
        assertEquals(43, dock.getPreferredSize().height);
        JComponent content = (JComponent) ((BorderLayout) dock.getLayout())
                .getLayoutComponent(BorderLayout.CENTER);
        assertFalse(content.isVisible());
        JLabel summary = dock.getSummaryLabelForTest();
        assertTrue(summary.isVisible());
        assertTrue(summary.getText().contains("CPU 使用率 12.3%"));
        assertTrue(summary.getText().contains("下行 1.2 MB/s"));

        JToggleButton filesTab = findTab(dock, "文件管理");
        filesTab.doClick();

        assertFalse(dock.isCollapsed());
        assertEquals("files", dock.getActiveTool());
        assertEquals("files", activated.get());
        assertTrue(content.isVisible());
        assertFalse(summary.isVisible());
        assertTrue(collapsedChanges.get() >= 2);
    }

    @Test
    void dashboardCollapsedSummaryUsesChineseMetricLabels() {
        SystemMetrics metrics = new SystemMetrics(0L, 12.34, 1, 2, 3,
                1024, 512, 512, 50.0, 0, 0, 0,
                123_456, 4_096, 0, 0,
                1024, 512, 512, 50.0, List.of());

        String summary = SystemDashboardPanel.collapsedSummary(metrics);

        assertTrue(summary.contains("CPU 使用率 12.3%"));
        assertTrue(summary.contains("内存使用率 50.0%"));
        assertTrue(summary.contains("网络流量 下行"));
        assertTrue(summary.contains("上行"));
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

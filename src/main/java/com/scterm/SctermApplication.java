package com.scterm;

import com.scterm.ui.AppContext;
import com.scterm.ui.MainFrame;
import com.scterm.ui.Theme;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/**
 * Desktop entry point. Scterm is a pure client-server desktop application:
 * SSH connections, the terminal emulator and the AI assistant all run inside
 * this process, talking directly to remote servers and AI providers.
 */
public final class SctermApplication {

    private static final Logger log = LoggerFactory.getLogger(SctermApplication.class);

    private SctermApplication() {
    }

    public static void main(String[] args) {
        System.setProperty("file.encoding", "UTF-8");
        try {
            Theme.install();
        } catch (Throwable t) {
            log.warn("FlatLaf theme failed to initialise; using default look and feel", t);
        }
        AppContext context;
        try {
            context = AppContext.create();
        } catch (Throwable t) {
            log.error("Failed to initialise workspace", t);
            JOptionPane.showMessageDialog(null,
                    "Smartchat Term 启动失败：\n" + rootMessage(t)
                            + "\n\n数据目录：" + System.getProperty("user.home") + "\\.scterm",
                    "Smartchat Term 启动失败", JOptionPane.ERROR_MESSAGE);
            System.exit(1);
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                MainFrame frame = new MainFrame(context);
                frame.setVisible(true);
                context.store.logLocation();
                frame.scheduleStartupUpdateCheck();
            } catch (Throwable t) {
                log.error("Failed to open main window", t);
                JOptionPane.showMessageDialog(null, "无法打开主窗口：\n" + rootMessage(t),
                        "Smartchat Term 启动失败", JOptionPane.ERROR_MESSAGE);
                context.shutdown();
                System.exit(1);
            }
        });
    }

    private static String rootMessage(Throwable t) {
        Throwable current = t;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String msg = current.getMessage();
        return msg == null || msg.isBlank() ? current.getClass().getSimpleName() : msg;
    }
}

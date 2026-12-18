package com.lshell.ui;

import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.LinesStorage;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.TerminalPanel;
import com.jediterm.terminal.ui.settings.SettingsProvider;
import com.lshell.ssh.SshTerminalSession;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;

/**
 * One live terminal tab: a JediTerm emulator widget wired directly to an
 * {@link SshTerminalSession} (a {@code TtyConnector} over JSch).
 */
public class TerminalPane extends JPanel {

    private static final Color TERMINAL_BG = new Color(0x080e1a);

    private final SshTerminalSession session;
    private final JediTermWidget widget;

    public TerminalPane(SshTerminalSession session) {
        super(new BorderLayout());
        this.session = session;
        setBackground(TERMINAL_BG);
        setOpaque(true);

        widget = new JediTermWidget(120, 32, new DarkTerminalSettings()) {
            @Override
            protected TerminalPanel createTerminalPanel(SettingsProvider settingsProvider, StyleState styleState,
                                                        TerminalTextBuffer textBuffer) {
                return new FallbackTerminalPanel(settingsProvider, textBuffer, styleState);
            }
        };
        widget.setBackground(TERMINAL_BG);
        widget.setTtyConnector(session);
        add(widget, BorderLayout.CENTER);
    }

    /** Starts the emulator thread; call after the component is attached to the UI. */
    public void start() {
        widget.start();
        focusTerminal();
    }

    public SshTerminalSession session() {
        return session;
    }

    public JediTermWidget widget() {
        return widget;
    }

    public void focusTerminal() {
        SwingUtilities.invokeLater(widget::requestFocusInWindow);
    }

    /** Types a command into the interactive shell as if the user pressed Enter. */
    public void sendCommand(String command) {
        if (command == null) {
            return;
        }
        session.sendCommand(command);
        focusTerminal();
    }

    /**
     * Returns a plain-text snapshot of recent history plus the visible screen,
     * used as untrusted context for AI chat and command completion.
     */
    public String excerpt() {
        try {
            TerminalTextBuffer buffer = widget.getTerminalTextBuffer();
            if (buffer == null) {
                return "";
            }
            buffer.lock();
            try {
                StringBuilder sb = new StringBuilder();
                LinesStorage history = buffer.getHistoryLinesStorage();
                int total = history.getSize();
                int start = Math.max(0, total - 160);
                for (int i = start; i < total; i++) {
                    String line = history.get(i).getText();
                    if (line != null) {
                        sb.append(line).append('\n');
                    }
                }
                sb.append(buffer.getScreenLines());
                return sb.toString();
            } finally {
                buffer.unlock();
            }
        } catch (Exception ex) {
            return "";
        }
    }

    /** Stops the emulator and releases the terminal resources. */
    public void dispose() {
        try {
            widget.close();
        } catch (Exception ignored) {
            // best effort cleanup
        }
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(200, 120);
    }

    /**
     * Terminal panel with per-run font fallback: the bundled Nerd Font Mono
     * renders ASCII, Powerline and Nerd icons, while CJK text falls back to the
     * CJK-capable monospace family and emoji fall back to a system symbol font.
     */
    private static final class FallbackTerminalPanel extends TerminalPanel {

        private FallbackTerminalPanel(SettingsProvider settingsProvider, TerminalTextBuffer textBuffer,
                                      StyleState styleState) {
            super(settingsProvider, textBuffer, styleState);
        }

        @Override
        protected Font getFontToDisplay(char[] chars, int start, int end, TextStyle style) {
            Font base = super.getFontToDisplay(chars, start, end, style);
            if (base == null || start >= end || base.canDisplayUpTo(chars, start, end) == -1) {
                return base;
            }
            if (needsCjkFont(chars, start, end)) {
                Font cjk = Theme.mono(base.getSize2D()).deriveFont(base.getStyle());
                if (cjk.canDisplayUpTo(chars, start, end) == -1) {
                    return cjk;
                }
            }
            Font fallback = Theme.displayFallback(chars, start, end, base.getSize2D(), base.getStyle());
            return fallback != null ? fallback : base;
        }

        private static boolean needsCjkFont(char[] chars, int start, int end) {
            for (int i = start; i < end; ) {
                int cp = Character.codePointAt(chars, i, end);
                i += Character.charCount(cp);
                Character.UnicodeScript script = Character.UnicodeScript.of(cp);
                if (script == Character.UnicodeScript.HAN
                        || script == Character.UnicodeScript.HIRAGANA
                        || script == Character.UnicodeScript.KATAKANA
                        || script == Character.UnicodeScript.HANGUL
                        || (cp >= 0x3000 && cp <= 0x303F)
                        || (cp >= 0xFF00 && cp <= 0xFFEF)) {
                    return true;
                }
            }
            return false;
        }
    }
}

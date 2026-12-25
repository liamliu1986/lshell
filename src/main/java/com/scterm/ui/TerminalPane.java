package com.scterm.ui;

import com.jediterm.terminal.Terminal;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.LinesStorage;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalLine;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.TerminalPanel;
import com.jediterm.terminal.ui.settings.SettingsProvider;
import com.scterm.dto.AiDtos.CompleteContext;
import com.scterm.dto.AiDtos.CompleteRequest;
import com.scterm.dto.AiDtos.CompleteResponse;
import com.scterm.dto.AiDtos.CompletionSuggestion;
import com.scterm.ssh.SshTerminalSession;

import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.KeyboardFocusManager;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseWheelEvent;
import java.io.IOException;
import java.util.List;

/**
 * One live terminal tab: a JediTerm emulator widget wired directly to an
 * {@link SshTerminalSession} (a {@code TtyConnector} over JSch). AI command
 * predictions are shown as a floating list inside the terminal itself after
 * three seconds of typing pause or when Ctrl+Tab is pressed; picking a
 * prediction only fills the terminal input and never executes it.
 */
public class TerminalPane extends JPanel {

    private static final Color TERMINAL_BG = new Color(0x080e1a);
    private static final int IDLE_DELAY_MS = 3000;
    private static final int POLL_INTERVAL_MS = 120;
    private static final int MESSAGE_HIDE_MS = 2800;

    private final SshTerminalSession session;
    private final AppContext context;
    private final TerminalWorkspace workspace;
    private final DarkTerminalSettings terminalSettings = new DarkTerminalSettings();
    private final JediTermWidget widget;
    private final JLayeredPane layered = new JLayeredPane();
    private final TerminalCompletionPopup popup;
    private final Timer idleTimer;
    private final Timer pollTimer;
    private final Timer messageTimer;

    private String lastInput = "";
    private long requestSeq;
    private long suppressIdleUntil;
    private double zoomWheelAccum;
    private boolean pending;
    private boolean disposed;

    public TerminalPane(SshTerminalSession session, AppContext context, TerminalWorkspace workspace) {
        super(new BorderLayout());
        this.session = session;
        this.context = context;
        this.workspace = workspace;
        setBackground(TERMINAL_BG);
        setOpaque(true);

        popup = new TerminalCompletionPopup(this::acceptSuggestion, this::positionPopup);
        popup.setVisible(false);

        widget = new JediTermWidget(120, 32, terminalSettings) {
            @Override
            protected TerminalPanel createTerminalPanel(SettingsProvider settingsProvider, StyleState styleState,
                                                        TerminalTextBuffer textBuffer) {
                return new FallbackTerminalPanel(settingsProvider, textBuffer, styleState);
            }
        };
        widget.setBackground(TERMINAL_BG);
        widget.setFocusTraversalKeysEnabled(false);
        widget.setTtyConnector(session);

        layered.setOpaque(true);
        layered.setBackground(TERMINAL_BG);
        layered.add(widget, Integer.valueOf(JLayeredPane.DEFAULT_LAYER));
        layered.add(popup, Integer.valueOf(JLayeredPane.POPUP_LAYER));
        layered.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                layoutLayers();
            }
        });
        add(layered, BorderLayout.CENTER);

        idleTimer = new Timer(IDLE_DELAY_MS, e -> requestCompletion());
        idleTimer.setRepeats(false);

        pollTimer = new Timer(POLL_INTERVAL_MS, e -> pollInput());
        pollTimer.setRepeats(true);

        messageTimer = new Timer(MESSAGE_HIDE_MS, e -> hidePopup());
        messageTimer.setRepeats(false);
    }

    /** Starts the emulator thread; call after the component is attached to the UI. */
    public void start() {
        widget.start();
        layoutLayers();
        pollTimer.start();
        focusTerminal();
    }

    public SshTerminalSession session() {
        return session;
    }

    public JediTermWidget widget() {
        return widget;
    }

    public void focusTerminal() {
        SwingUtilities.invokeLater(() -> {
            widget.requestFocusInWindow();
            Component panel = widget.getTerminalPanel();
            if (panel != null) {
                panel.requestFocusInWindow();
            }
        });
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
     * Appends output from an independent AI exec channel to this terminal view.
     * This is display-only: nothing is written to the interactive shell.
     */
    public void appendMirroredOutput(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            Terminal terminal = widget.getTerminal();
            if (terminal != null) {
                TerminalMirrorText.write(new TerminalMirrorText.Sink() {
                    @Override
                    public void text(String value) {
                        terminal.writeCharacters(value);
                    }

                    @Override
                    public void carriageReturn() {
                        terminal.carriageReturn();
                    }

                    @Override
                    public void lineFeed() {
                        terminal.newLine();
                    }

                    @Override
                    public void tab() {
                        terminal.horizontalTab();
                    }
                }, text);
            }
            widget.repaint();
        });
    }

    // ---- Font zoom (Ctrl + mouse wheel) ----------------------------------------------------

    private void zoomByWheel(double rotation) {
        if (rotation == 0 || Double.isNaN(rotation) || Double.isInfinite(rotation)) {
            return;
        }
        zoomWheelAccum += rotation;
        int steps = (int) zoomWheelAccum;
        if (steps == 0) {
            return;
        }
        zoomWheelAccum -= steps;
        // Wheel up (negative rotation) zooms in, wheel down zooms out.
        float current = terminalSettings.getTerminalFontSize();
        float next = DarkTerminalSettings.clampFontSize(current - steps);
        if (Math.abs(next - current) < 0.01f) {
            return;
        }
        terminalSettings.setFontSize(next);
        Component panel = widget.getTerminalPanel();
        if (panel instanceof FallbackTerminalPanel fallback) {
            fallback.applyFontSize();
        }
        widget.revalidate();
        widget.repaint();
        layoutLayers();
        if (popup.isVisible()) {
            positionPopup();
        }
    }

    // ---- In-terminal AI completion ---------------------------------------------------------

    private void layoutLayers() {
        int w = layered.getWidth();
        int h = layered.getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        widget.setBounds(0, 0, w, h);
        if (popup.isVisible()) {
            positionPopup();
        }
        layered.revalidate();
        layered.repaint();
    }

    private void positionPopup() {
        if (widget == null || popup == null) {
            return;
        }
        int w = layered.getWidth();
        int h = layered.getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        Dimension pref = popup.getPreferredSize();
        int popupW = Math.max(300, Math.min(pref.width, w - 20));
        int popupH = Math.max(60, Math.min(pref.height, h - 20));
        popup.setSize(popupW, popupH);

        int row = 0;
        int col = 0;
        Terminal terminal = widget.getTerminal();
        if (terminal != null) {
            row = Math.max(0, terminal.getCursorY() - 1);
            col = Math.max(0, terminal.getCursorX() - 1);
        }
        Component panel = widget.getTerminalPanel();
        Font font = panel == null ? null : panel.getFont();
        FontMetrics fm = font == null || panel == null ? null : panel.getFontMetrics(font);
        int charW = fm == null ? 9 : Math.max(6, fm.charWidth('M'));
        int charH = fm == null ? 20 : Math.max(12, fm.getHeight());

        int x = 10 + col * charW;
        int below = 10 + (row + 1) * charH + 4;
        int above = 10 + row * charH - popupH - 4;
        int y = below + popupH <= h - 10 ? below : above;
        x = Math.max(10, Math.min(x, w - popupW - 10));
        y = Math.max(10, Math.min(y, Math.max(10, h - popupH - 10)));
        popup.setBounds(x, y, popupW, popupH);
        popup.revalidate();
        popup.repaint();
    }

    private void pollInput() {
        if (disposed) {
            return;
        }
        if (!session.isConnected() || !isShowing() || !isTerminalFocused()) {
            idleTimer.stop();
            if (popup.isVisible() || pending) {
                hidePopup();
            }
            lastInput = "";
            return;
        }
        InputSnapshot snap = readCurrentInput();
        if (snap == null || snap.command.isBlank() || !snap.atEnd) {
            idleTimer.stop();
            if (popup.isVisible() || pending) {
                hidePopup();
            }
            lastInput = "";
            return;
        }
        if (System.currentTimeMillis() < suppressIdleUntil) {
            // Absorb the shell echo of an accepted prediction without starting a new idle timer.
            idleTimer.stop();
            lastInput = snap.command;
            return;
        }
        if (!snap.command.equals(lastInput)) {
            idleTimer.stop();
            if (popup.isVisible() || pending) {
                hidePopup();
            }
            lastInput = snap.command;
            idleTimer.restart();
        }
    }

    private boolean isTerminalFocused() {
        Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        return owner != null && SwingUtilities.isDescendingFrom(owner, this);
    }

    private void requestCompletion() {
        if (disposed || !session.isConnected()) {
            return;
        }
        InputSnapshot snap = readCurrentInput();
        if (snap == null || snap.command.isBlank() || !snap.atEnd) {
            return;
        }
        String input = snap.command;
        String sessionId = session.id();
        if (sessionId == null) {
            return;
        }
        idleTimer.stop();
        long seq = ++requestSeq;
        pending = true;
        popup.setVisible(true);
        popup.showLoading();
        positionPopup();

        String excerpt = excerpt();
        List<String> recent = workspace.recentCommands(sessionId);
        String dialect = com.scterm.terminal.PromptDialects.infer(input, excerpt);
        CompleteRequest request = new CompleteRequest(input, input.length(), sessionId,
                new CompleteContext(excerpt, recent, session.currentWorkingDirectory(), dialect));
        SwingWorker<CompleteResponse, Void> worker = new SwingWorker<>() {
            @Override
            protected CompleteResponse doInBackground() {
                return context.ai.complete(request);
            }

            @Override
            protected void done() {
                if (seq != requestSeq || !pending || disposed) {
                    return;
                }
                pending = false;
                InputSnapshot current = readCurrentInput();
                if (!session.isConnected() || !isTerminalFocused()
                        || current == null || !current.atEnd || !input.equals(current.command)) {
                    hidePopup();
                    return;
                }
                try {
                    CompleteResponse response = get();
                    List<CompletionSuggestion> suggestions = response == null ? List.of() : response.suggestions();
                    popup.setVisible(true);
                    if (suggestions == null || suggestions.isEmpty()) {
                        popup.showMessage("未生成补全预测，可继续输入或按 Ctrl+Tab 重试");
                        positionPopup();
                        messageTimer.restart();
                    } else {
                        popup.showSuggestions(suggestions, input);
                        positionPopup();
                    }
                } catch (Exception ex) {
                    popup.setVisible(true);
                    popup.showMessage("AI 补全暂不可用，请检查模型配置后重试");
                    positionPopup();
                    messageTimer.restart();
                }
            }
        };
        worker.execute();
    }

    private void hidePopup() {
        if (pending) {
            requestSeq++;
            pending = false;
        }
        messageTimer.stop();
        if (popup != null) {
            if (popup.isVisible()) {
                popup.setVisible(false);
            }
            popup.clear();
        }
    }

    private void acceptSuggestion(int index) {
        String suffix = popup.suggestionAt(index);
        if (suffix == null || suffix.isEmpty()) {
            return;
        }
        hidePopup();
        idleTimer.stop();
        try {
            session.write(suffix);
            suppressIdleUntil = System.currentTimeMillis() + 700;
            lastInput = "";
        } catch (IOException ex) {
            popup.setVisible(true);
            popup.showMessage("无法填入补全：终端当前不可写");
            positionPopup();
            messageTimer.restart();
        }
        focusTerminal();
    }

    /** Intercepts completion keys before JediTerm forwards them to the shell. */
    private boolean interceptKey(KeyEvent e) {
        if (e.getID() != KeyEvent.KEY_PRESSED) {
            return false;
        }
        int code = e.getKeyCode();
        int mods = e.getModifiersEx();
        if (code == KeyEvent.VK_TAB && (mods & KeyEvent.CTRL_DOWN_MASK) != 0) {
            e.consume();
            if (session.isConnected()) {
                requestCompletion();
            }
            return true;
        }
        if (popup.isVisible()) {
            if (code == KeyEvent.VK_ESCAPE) {
                e.consume();
                hidePopup();
                return true;
            }
            if (code == KeyEvent.VK_UP) {
                e.consume();
                popup.moveSelection(-1);
                return true;
            }
            if (code == KeyEvent.VK_DOWN) {
                e.consume();
                popup.moveSelection(1);
                return true;
            }
            if (code == KeyEvent.VK_ENTER || code == KeyEvent.VK_TAB) {
                e.consume();
                if (popup.hasSelection()) {
                    acceptSuggestion(popup.selectedIndex());
                } else {
                    hidePopup();
                }
                return true;
            }
            if ((mods & (KeyEvent.CTRL_DOWN_MASK | KeyEvent.ALT_DOWN_MASK | KeyEvent.META_DOWN_MASK)) == 0) {
                int digit = digitIndex(code);
                if (digit >= 0) {
                    if (popup.suggestionAt(digit) != null) {
                        e.consume();
                        acceptSuggestion(digit);
                        return true;
                    }
                    e.consume();
                    return true;
                }
            }
            if (!isModifierKey(code)) {
                hidePopup();
            }
        }
        if (code == KeyEvent.VK_ENTER) {
            InputSnapshot snap = readCurrentInput();
            if (snap != null && !snap.command.isBlank()) {
                workspace.recordCommand(session.id(), snap.command);
            }
            idleTimer.stop();
            lastInput = "";
        }
        return false;
    }

    private static boolean isIgnorableTail(String rowText, int from) {
        for (int i = Math.max(0, from); i < rowText.length(); i++) {
            char ch = rowText.charAt(i);
            if (Character.isWhitespace(ch)) {
                continue;
            }
            // Prompt frames (e.g. oh-my-posh/powerlevel10k) draw a right border
            // after the input area; those box-drawing glyphs are not command text.
            if ((ch >= '\u2500' && ch <= '\u257F') || (ch >= '\uE0B0' && ch <= '\uE0BF')) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static boolean isModifierKey(int code) {
        return code == KeyEvent.VK_SHIFT || code == KeyEvent.VK_CONTROL || code == KeyEvent.VK_ALT
                || code == KeyEvent.VK_ALT_GRAPH || code == KeyEvent.VK_META || code == KeyEvent.VK_WINDOWS;
    }

    private static int digitIndex(int keyCode) {
        if (keyCode >= KeyEvent.VK_1 && keyCode <= KeyEvent.VK_9) {
            return keyCode - KeyEvent.VK_1;
        }
        if (keyCode == KeyEvent.VK_0) {
            return 9;
        }
        return -1;
    }

    private InputSnapshot readCurrentInput() {
        try {
            Terminal terminal = widget.getTerminal();
            TerminalTextBuffer buffer = widget.getTerminalTextBuffer();
            if (terminal == null || buffer == null) {
                return null;
            }
            buffer.lock();
            try {
                // JediTerm cursor coordinates are 1-based; buffer rows/columns are 0-based.
                int row = Math.max(0, terminal.getCursorY() - 1);
                int col = Math.max(0, terminal.getCursorX() - 1);
                if (row >= buffer.getHeight()) {
                    row = buffer.getHeight() - 1;
                }
                int startRow = row;
                while (startRow > 0) {
                    TerminalLine line = buffer.getLine(startRow);
                    if (line != null && line.isWrapped()) {
                        startRow--;
                    } else {
                        break;
                    }
                }
                StringBuilder before = new StringBuilder();
                for (int r = startRow; r < row; r++) {
                    TerminalLine line = buffer.getLine(r);
                    if (line != null) {
                        before.append(line.getText());
                    }
                }
                TerminalLine current = buffer.getLine(row);
                String rowText = current == null ? "" : current.getText();
                int c = Math.max(0, Math.min(col, rowText.length()));
                before.append(rowText, 0, c);
                boolean atEnd = isIgnorableTail(rowText, c);
                String command = ShellInput.extractCommand(before.toString());
                return new InputSnapshot(command, atEnd);
            } finally {
                buffer.unlock();
            }
        } catch (Exception ex) {
            return null;
        }
    }

    private static final class InputSnapshot {
        private final String command;
        private final boolean atEnd;

        private InputSnapshot(String command, boolean atEnd) {
            this.command = command == null ? "" : command;
            this.atEnd = atEnd;
        }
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
        disposed = true;
        pollTimer.stop();
        idleTimer.stop();
        messageTimer.stop();
        requestSeq++;
        pending = false;
        if (popup != null) {
            popup.setVisible(false);
            popup.clear();
        }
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
    private final class FallbackTerminalPanel extends TerminalPanel {

        private FallbackTerminalPanel(SettingsProvider settingsProvider, TerminalTextBuffer textBuffer,
                                      StyleState styleState) {
            super(settingsProvider, textBuffer, styleState);
            // Ctrl+Tab must reach interceptKey() instead of moving Swing focus.
            setFocusTraversalKeysEnabled(false);
        }

        @Override
        public void processKeyEvent(KeyEvent e) {
            if (interceptKey(e)) {
                return;
            }
            super.processKeyEvent(e);
        }

        @Override
        public void processMouseWheelEvent(MouseWheelEvent e) {
            if ((e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) {
                e.consume();
                zoomByWheel(e.getPreciseWheelRotation());
                return;
            }
            super.processMouseWheelEvent(e);
        }

        /** Rebuilds glyph metrics and refits the terminal rows/columns to the window. */
        private void applyFontSize() {
            reinitFontAndResize();
            revalidate();
            repaint();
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

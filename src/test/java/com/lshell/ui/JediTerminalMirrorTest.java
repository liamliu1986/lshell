package com.lshell.ui;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.Terminal;
import com.jediterm.terminal.TerminalDisplay;
import com.jediterm.terminal.TerminalMode;
import com.jediterm.terminal.model.JediTerminal;
import com.jediterm.terminal.model.TerminalSelection;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class JediTerminalMirrorTest {

    @Test
    void mirroredOutputMovesThroughRealTerminalBufferAndScrolls() {
        StyleState styleState = new StyleState();
        TerminalTextBuffer buffer = new TerminalTextBuffer(30, 5, styleState);
        TerminalDisplay display = new NoopTerminalDisplay();
        Terminal terminal = new JediTerminal(display, buffer, styleState);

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
        }, "──── AI 执行 · display version ────\r\nline-1\r\nline-2\r\nline-3\r\nline-4\r\nline-5\r\nline-6\r\n");

        buffer.lock();
        try {
            String screen = buffer.getScreenLines();
            String history = buffer.getHistoryBuffer().getLines();
            String all = history + "\n" + screen;
            assertTrue(screen.contains("line-6"), screen);
            assertTrue(all.contains("display version"), all);
            assertTrue(all.contains("line-1"), all);
        } finally {
            buffer.unlock();
        }
    }

    private static class NoopTerminalDisplay implements TerminalDisplay {
        @Override public void setCursor(int x, int y) { }
        @Override public void setCursorShape(com.jediterm.terminal.CursorShape shape) { }
        @Override public void beep() { }
        @Override public void scrollArea(int top, int bottom, int dy) { }
        @Override public void setCursorVisible(boolean visible) { }
        @Override public void useAlternateScreenBuffer(boolean useAlternate) { }
        @Override public String getWindowTitle() { return ""; }
        @Override public void setWindowTitle(String title) { }
        @Override public TerminalSelection getSelection() { return null; }
        @Override public void terminalMouseModeSet(com.jediterm.terminal.emulator.mouse.MouseMode mode) { }
        @Override public void setMouseFormat(com.jediterm.terminal.emulator.mouse.MouseFormat format) { }
        @Override public boolean ambiguousCharsAreDoubleWidth() { return false; }
    }
}

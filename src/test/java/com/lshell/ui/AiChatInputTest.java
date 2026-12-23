package com.lshell.ui;

import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiChatInputTest {

    @Test
    void enterSendsButShiftEnterInsertsNewline() {
        JTextArea input = new JTextArea();
        AtomicInteger sends = new AtomicInteger();
        AiChatPanel.installSendBinding(input, sends::incrementAndGet);

        KeyStroke enter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0);
        KeyStroke shiftEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK);
        assertEquals("lshell.chat-send", input.getInputMap().get(enter));
        assertNotEquals("lshell.chat-send", input.getInputMap().get(shiftEnter));
        assertEquals("insert-break", input.getInputMap().get(shiftEnter));

        input.getActionMap().get("lshell.chat-send").actionPerformed(null);
        input.getActionMap().get("insert-break").actionPerformed(new java.awt.event.ActionEvent(
                input, java.awt.event.ActionEvent.ACTION_PERFORMED, "insert-break"));
        assertEquals(1, sends.get());
        assertEquals("\n", input.getText());

        KeyEvent shiftPressed = new KeyEvent(input, KeyEvent.KEY_PRESSED, 0,
                InputEvent.SHIFT_DOWN_MASK, KeyEvent.VK_ENTER, KeyEvent.CHAR_UNDEFINED);
        assertTrue(AiChatPanel.isShiftEnter(shiftPressed));
        KeyEvent plainPressed = new KeyEvent(input, KeyEvent.KEY_PRESSED, 0,
                0, KeyEvent.VK_ENTER, KeyEvent.CHAR_UNDEFINED);
        assertFalse(AiChatPanel.isShiftEnter(plainPressed));
    }
}

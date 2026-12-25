package com.scterm.ui;

import javax.swing.AbstractAction;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicBoolean;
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
        assertEquals("scterm.chat-send", input.getInputMap().get(enter));
        assertNotEquals("scterm.chat-send", input.getInputMap().get(shiftEnter));
        assertEquals("insert-break", input.getInputMap().get(shiftEnter));

        input.getActionMap().get("scterm.chat-send").actionPerformed(null);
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

    @Test
    void mentionEnterIsHandledBeforeSendBinding() {
        JTextArea input = new JTextArea();
        AtomicInteger sends = new AtomicInteger();
        AtomicInteger mentions = new AtomicInteger();
        AtomicBoolean visible = new AtomicBoolean(true);
        AiChatPanel.installSendBinding(input, sends::incrementAndGet);
        AiChatPanel.installMentionBindings(input, visible::get, (keyCode, modifiers) -> {
            if (keyCode == KeyEvent.VK_ENTER) {
                mentions.incrementAndGet();
                return true;
            }
            return false;
        });

        String actionKey = (String) input.getInputMap().get(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0));
        input.getActionMap().get(actionKey).actionPerformed(new ActionEvent(
                input, ActionEvent.ACTION_PERFORMED, "enter"));

        assertEquals(1, mentions.get());
        assertEquals(0, sends.get());
    }

    @Test
    void shiftEnterStillInsertsNewlineWhileMentionPopupVisible() {
        JTextArea input = new JTextArea();
        AtomicInteger mentions = new AtomicInteger();
        AtomicBoolean visible = new AtomicBoolean(true);
        AiChatPanel.installSendBinding(input, () -> {
        });
        AiChatPanel.installMentionBindings(input, visible::get, (keyCode, modifiers) -> {
            mentions.incrementAndGet();
            return keyCode == KeyEvent.VK_ENTER && (modifiers & InputEvent.SHIFT_DOWN_MASK) == 0;
        });

        String actionKey = (String) input.getInputMap().get(KeyStroke.getKeyStroke(
                KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK));
        input.getActionMap().get(actionKey).actionPerformed(new ActionEvent(
                input, ActionEvent.ACTION_PERFORMED, "insert-break",
                InputEvent.SHIFT_DOWN_MASK));

        assertEquals("\n", input.getText());
        assertEquals(0, mentions.get());
    }

    @Test
    void composerSwitchesToCancelOnlyForCancellableWaits() {
        assertFalse(AiChatPanel.composerCanCancel(false, false, false));
        assertTrue(AiChatPanel.composerCanCancel(true, false, false));
        assertTrue(AiChatPanel.composerCanCancel(false, true, false));
        assertFalse(AiChatPanel.composerCanCancel(false, true, true));

        assertTrue(AiChatPanel.composerStatusHint(false, false, true, false, true, false).contains("取消等待"));
        assertTrue(AiChatPanel.composerStatusHint(false, false, true, false, false, true).contains("不能从输入框取消"));
        assertTrue(AiChatPanel.composerStatusHint(false, true, true, false, false, false).contains("发送消息或批准命令时才会连接"));
    }

    @Test
    void hiddenMentionPopupFallsBackToOriginalArrowAction() {
        JTextArea input = new JTextArea();
        AtomicInteger fallback = new AtomicInteger();
        AtomicBoolean visible = new AtomicBoolean(false);
        String originalActionKey = "test-original-up";
        input.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), originalActionKey);
        input.getActionMap().put(originalActionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                fallback.incrementAndGet();
            }
        });
        AiChatPanel.installMentionBindings(input, visible::get, (keyCode, modifiers) -> false);

        String actionKey = (String) input.getInputMap().get(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0));
        input.getActionMap().get(actionKey).actionPerformed(new ActionEvent(
                input, ActionEvent.ACTION_PERFORMED, "up"));

        assertEquals(1, fallback.get());
    }
}

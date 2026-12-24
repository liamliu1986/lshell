package com.scterm.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.GraphicsEnvironment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class MentionPopupWindowTest {

    @Test
    void candidateWindowIsNonFocusableSoTextAreaKeepsKeyboardInput() {
        assumeFalse(GraphicsEnvironment.isHeadless());

        JTextArea anchor = new JTextArea();
        JList<String> list = new JList<>(new String[]{"alpha"});
        list.setFocusable(false);
        JScrollPane content = new JScrollPane(list);
        content.setFocusable(false);

        MentionPopupWindow popup = new MentionPopupWindow(anchor, content, () -> { });
        try {
            assertFalse(popup.getFocusableWindowState());
        } finally {
            popup.dispose();
        }
    }
}

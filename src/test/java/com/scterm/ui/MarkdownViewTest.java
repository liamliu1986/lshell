package com.scterm.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownViewTest {

    @Test
    void copiesParagraphsAndCodeWithoutInterfaceText() {
        MarkdownView view = new MarkdownView("这是第一段。\n\n第二段包含 `inline`。\n\n```bash\necho one\necho two\n```");
        view.setSize(420, 600);

        String text = view.plainText();

        assertTrue(text.contains("这是第一段。\n\n第二段包含 inline。"), () -> "实际复制文本=" + text.replace("\n", "\\n"));
        assertTrue(text.contains("echo one\necho two"), () -> "实际复制文本=" + text.replace("\n", "\\n"));
        assertFalse(text.contains("复制代码"));
    }

    @Test
    void exposesUploadActionOnlyWhenCallbackInstalled() {
        MarkdownView view = new MarkdownView("```bash\necho ok\n```");
        view.setSize(420, 600);
        AtomicReference<String> received = new AtomicReference<>();
        view.setCodeBlockAction((code, language) -> received.set(language + ":" + code));

        List<JButton> buttons = buttons(view);
        assertEquals(2, buttons.size());
        buttons.get(1).doClick();

        assertEquals("bash:echo ok", received.get());
    }

    private static List<JButton> buttons(Container root) {
        List<JButton> result = new ArrayList<>();
        collectButtons(root, result);
        return result;
    }

    private static void collectButtons(Container root, List<JButton> result) {
        for (Component component : root.getComponents()) {
            if (component instanceof JButton button) {
                result.add(button);
            }
            if (component instanceof Container container) {
                collectButtons(container, result);
            }
        }
    }

    @Test
    void preservesSpacesAtSoftWrappedEnglishLines() throws Exception {
        String words = "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma";
        MarkdownView view = new MarkdownView(words);
        view.setSize(190, 600);

        assertEquals(words, view.plainText());
    }

    @Test
    void visualWrappingDoesNotInventSourceLineBreaks() {
        String source = "abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789";
        MarkdownView view = new MarkdownView("```text\n" + source + "\nsecond\n```");
        view.setSize(190, 600);

        assertEquals(source + "\nsecond", view.plainText());
    }

    @Test
    void keepsHardLineBreakAndNormalizesTabsForDisplay() {
        MarkdownView view = new MarkdownView("第一行  \n第二行\n\n```text\n\tvalue\n```");
        view.setSize(420, 600);

        String text = view.plainText();

        assertTrue(text.contains("第一行\n第二行"));
        assertTrue(text.contains("    value"));
        assertEquals("\tvalue", MarkdownView.normalizeCodeForCopy("\tvalue\r\n"));
    }
}

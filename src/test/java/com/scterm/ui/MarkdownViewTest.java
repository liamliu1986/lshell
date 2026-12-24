package com.scterm.ui;

import org.junit.jupiter.api.Test;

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

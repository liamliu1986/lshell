package com.scterm.ui;

import org.commonmark.ext.gfm.strikethrough.Strikethrough;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.Parser;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight Markdown renderer drawn with Java2D. It wraps text to the
 * available width and reports an exact preferred height, which makes it safe
 * to embed inside Swing BoxLayouts and scroll panes (where HTML panes tend to
 * mis-measure). Supports headings, paragraphs, emphasis, inline code, fenced
 * code blocks, lists, blockquotes, rules, links, strikethrough and tables.
 */
public class MarkdownView extends JComponent {

    /** 用户点击代码块动作时回调；回调只携带代码文本与语言，不直接执行命令。 */
    public interface CodeBlockAction {
        void act(String code, String language);
    }

    private static final Parser PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create(), StrikethroughExtension.create()))
            .build();

    private static final Color INLINE_CODE_FG = new Color(0x7dd3fc);
    private static final Color INLINE_CODE_BG = new Color(0x13233b);
    private static final Color CODE_FG = new Color(0xd7e3f4);
    private static final Color CODE_BG = new Color(0x0a1220);
    private static final Color CODE_BORDER = new Color(0x1b2c46);
    private static final Color QUOTE_BAR = new Color(0x3b5278);
    private static final Color RULE_COLOR = new Color(0x1e2b42);
    private static final Color LINK_COLOR = new Color(0x22d3ee);
    private static final Color MARKER_COLOR = new Color(0x22d3ee);

    private static final float BODY_SIZE = 13.5f;
    private static final float CODE_SIZE = 12.5f;

    private List<Block> blocks = List.of();
    private final List<VisualLine> lines = new ArrayList<>();
    private final List<VisualCodeBox> codeBoxes = new ArrayList<>();
    private final List<VisualRule> rules = new ArrayList<>();
    private final List<VisualBar> bars = new ArrayList<>();
    private final List<VisualMarker> markers = new ArrayList<>();
    private final List<SelectableRow> selectableRows = new ArrayList<>();
    private final List<JButton> codeActionButtons = new ArrayList<>();
    private CodeBlockAction codeBlockAction;
    private String markdown = "";
    private int laidOutWidth = -1;
    private int contentHeight = 0;
    private int selectionStart = -1;
    private int selectionEnd = -1;
    private int pressAnchor = -1;

    public MarkdownView() {
        setOpaque(false);
        setFocusable(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR));
        installSelectionActions();
        MouseAdapter selectionMouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showCopyMenu(e);
                    return;
                }
                if (e.getButton() != MouseEvent.BUTTON1) {
                    return;
                }
                requestFocusInWindow();
                pressAnchor = indexAt(e.getX(), e.getY());
                selectionStart = pressAnchor;
                selectionEnd = pressAnchor;
                repaint();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (pressAnchor < 0) {
                    return;
                }
                selectionStart = pressAnchor;
                selectionEnd = indexAt(e.getX(), e.getY());
                repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showCopyMenu(e);
                    return;
                }
                if (e.getButton() == MouseEvent.BUTTON1 && pressAnchor >= 0) {
                    selectionStart = pressAnchor;
                    selectionEnd = indexAt(e.getX(), e.getY());
                    pressAnchor = -1;
                    repaint();
                }
            }
        };
        addMouseListener(selectionMouse);
        addMouseMotionListener(selectionMouse);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                int w = getWidth();
                if (w > 0 && w != laidOutWidth) {
                    layoutTo(w);
                    revalidate();
                    repaint();
                }
            }
        });
    }

    public MarkdownView(String markdown) {
        this();
        setMarkdown(markdown);
    }

    private void installSelectionActions() {
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_C,
                InputEvent.CTRL_DOWN_MASK), "scterm.copy-markdown-selection");
        getActionMap().put("scterm.copy-markdown-selection", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                copySelection();
            }
        });
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_A,
                InputEvent.CTRL_DOWN_MASK), "scterm.select-all-markdown");
        getActionMap().put("scterm.select-all-markdown", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                selectAll();
            }
        });
    }

    private void showCopyMenu(MouseEvent e) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copy = new JMenuItem("复制选中文本");
        copy.setEnabled(hasSelection());
        copy.addActionListener(a -> copySelection());
        menu.add(copy);
        JMenuItem all = new JMenuItem("复制整段 Markdown 原文");
        all.addActionListener(a -> copyText(markdown));
        menu.add(all);
        menu.show(this, e.getX(), e.getY());
    }

    private boolean hasSelection() {
        return selectionStart >= 0 && selectionEnd >= 0 && selectionStart != selectionEnd;
    }

    private void selectAll() {
        selectionStart = 0;
        selectionEnd = plainText().length();
        repaint();
    }

    private void copySelection() {
        if (!hasSelection()) {
            copyText(markdown);
            return;
        }
        String all = plainText();
        int from = Math.max(0, Math.min(all.length(), Math.min(selectionStart, selectionEnd)));
        int to = Math.max(from, Math.min(all.length(), Math.max(selectionStart, selectionEnd)));
        copyText(all.substring(from, to));
    }

    private static void copyText(String text) {
        try {
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(text == null ? "" : text), null);
        } catch (IllegalStateException ignored) {
            // The clipboard can be temporarily owned by another application.
        }
    }

    public synchronized String plainText() {
        if (selectableRows.isEmpty() && laidOutWidth < 0) {
            layoutTo(Math.max(140, getWidth()));
        }
        StringBuilder out = new StringBuilder();
        for (SelectableRow row : selectableRows) {
            appendSeparator(out, row);
            out.append(row.text);
        }
        int end = out.length();
        while (end > 0 && Character.isWhitespace(out.charAt(end - 1))) {
            end--;
        }
        return out.substring(0, end);
    }

    private void appendSeparator(StringBuilder out, SelectableRow row) {
        if (out.isEmpty()) {
            return;
        }
        out.append(separatorFor(row));
    }

    private static String separatorFor(SelectableRow row) {
        if (row.blockStart) {
            return "\n\n";
        }
        if (row.code) {
            // Wrapped visual continuation belongs to the same original source line.
            return row.sourceLineStart ? "\n" : "";
        }
        if (row.forcedBreak) {
            return "\n";
        }
        return row.softSpace ? " " : "";
    }

    private int indexAt(int x, int y) {
        if (selectableRows.isEmpty()) {
            return 0;
        }
        for (SelectableRow row : selectableRows) {
            int rowBottom = row.y + row.height + 3;
            if (y <= rowBottom || row == selectableRows.get(selectableRows.size() - 1)) {
                return row.globalStart + row.indexAt(x);
            }
            if (y < row.y) {
                return row.globalStart;
            }
        }
        return plainText().length();
    }

    public void setCodeBlockAction(CodeBlockAction codeBlockAction) {
        this.codeBlockAction = codeBlockAction;
        setMarkdown(markdown);
    }

    public void setMarkdown(String markdown) {
        this.markdown = markdown == null ? "" : markdown;
        this.blocks = parse(this.markdown);
        this.selectionStart = -1;
        this.selectionEnd = -1;
        this.pressAnchor = -1;
        this.laidOutWidth = -1;
        int w = getWidth() > 0 ? getWidth() : (getParent() != null && getParent().getWidth() > 0
                ? getParent().getWidth() : 440);
        layoutTo(w);
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        int w = getWidth();
        if (w <= 0) {
            if (getParent() != null && getParent().getWidth() > 0) {
                w = getParent().getWidth();
            } else {
                w = 450;
            }
        }
        layoutTo(w);
        return new Dimension(w, contentHeight);
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(120, 10);
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            int w = getWidth();
            if (w > 0 && w != laidOutWidth) {
                layoutTo(w);
            }
            for (VisualBar bar : bars) {
                g2.setColor(QUOTE_BAR);
                g2.fillRoundRect(bar.x, bar.y, 3, Math.max(4, bar.y2 - bar.y), 3, 3);
            }
            for (VisualRule rule : rules) {
                g2.setColor(RULE_COLOR);
                g2.fillRect(rule.x, rule.y, Math.max(4, rule.width), 1);
            }
            for (VisualCodeBox box : codeBoxes) {
                RoundRectangle2D rect = new RoundRectangle2D.Float(box.x + 0.5f, box.y + 0.5f,
                        box.width - 1f, box.height - 1f, 10, 10);
                g2.setColor(CODE_BG);
                g2.fill(rect);
                g2.setColor(CODE_BORDER);
                g2.draw(rect);
                g2.setFont(Theme.mono(CODE_SIZE));
                FontMetrics fm = g2.getFontMetrics();
                g2.setColor(CODE_FG);
                int baseline = box.y + 25 + fm.getAscent();
                for (String line : box.lines) {
                    g2.drawString(line, box.x + 11, baseline);
                    baseline += fm.getHeight() + 2;
                }
            }
            if (hasSelection()) {
                int from = Math.min(selectionStart, selectionEnd);
                int to = Math.max(selectionStart, selectionEnd);
                g2.setColor(new Color(59, 130, 246, 85));
                for (SelectableRow row : selectableRows) {
                    int start = Math.max(from, row.globalStart);
                    int end = Math.min(to, row.globalStart + row.length());
                    if (end <= start) {
                        continue;
                    }
                    int x1 = row.xForIndex(start - row.globalStart);
                    int x2 = row.xForIndex(end - row.globalStart);
                    int top = row.y - 1;
                    int height = row.code ? row.ascent + 5 : row.height;
                    g2.fillRect(Math.min(x1, x2), top, Math.max(3, Math.abs(x2 - x1)), height);
                }
            }
            for (VisualMarker marker : markers) {
                g2.setFont(marker.font);
                g2.setColor(marker.color);
                g2.drawString(marker.text, marker.x, marker.baseline);
            }
            for (VisualLine line : lines) {
                int baseline = line.y + line.topPad + line.ascent;
                for (PlacedRun pr : line.runs) {
                    RunStyle st = pr.run.style;
                    if (st.bg != null) {
                        g2.setColor(st.bg);
                        int bx = line.x + pr.x - 2;
                        int by = baseline - pr.ascent - 1;
                        g2.fillRoundRect(bx, by, pr.width + 4, pr.height + 2, 5, 5);
                    }
                }
                for (PlacedRun pr : line.runs) {
                    RunStyle st = pr.run.style;
                    g2.setFont(st.font);
                    g2.setColor(st.color);
                    int x = line.x + pr.x;
                    g2.drawString(pr.run.text, x, baseline);
                    if (st.underline) {
                        int uy = baseline + Math.max(2, pr.ascent / 5);
                        g2.fillRect(x, uy, pr.width, 1);
                    }
                    if (st.strike) {
                        int sy = baseline - pr.ascent / 3;
                        g2.fillRect(x, sy, pr.width, 1);
                    }
                }
            }
        } finally {
            g2.dispose();
        }
    }

    // ---- Parsing ---------------------------------------------------------------------------

    private sealed interface Block permits ParaBlock, CodeBlock, RuleBlock {
    }

    private record ParaBlock(List<Run> runs, int indent, String marker, int spaceBefore, int spaceAfter,
                             int barX) implements Block {
        ParaBlock withMarker(String value) {
            return new ParaBlock(runs, indent, value, spaceBefore, spaceAfter, barX);
        }
    }

    private record CodeBlock(String text, int indent, String lang, int spaceBefore, int spaceAfter,
                             int barX) implements Block {
    }

    private record RuleBlock(int indent, int barX) implements Block {
    }

    private record RunStyle(Font font, Color color, Color bg, boolean underline, boolean strike) {
        RunStyle withFont(Font f) {
            return new RunStyle(f, color, bg, underline, strike);
        }

        RunStyle withColor(Color c) {
            return new RunStyle(font, c, bg, underline, strike);
        }

        RunStyle withBg(Color b) {
            return new RunStyle(font, color, b, underline, strike);
        }

        RunStyle withUnderline(boolean u) {
            return new RunStyle(font, color, bg, u, strike);
        }

        RunStyle withStrike(boolean s) {
            return new RunStyle(font, color, bg, underline, s);
        }
    }

    private record Run(String text, RunStyle style) {
    }

    private List<Block> parse(String markdown) {
        List<Block> out = new ArrayList<>();
        String source = markdown == null ? "" : markdown;
        Node doc = PARSER.parse(source);
        collectBlocks(doc, out, 0, -1);
        if (out.isEmpty() && !source.isBlank()) {
            List<Run> runs = new ArrayList<>();
            addRun(runs, source, bodyStyle());
            out.add(new ParaBlock(runs, 0, null, 0, 6, -1));
        }
        return out;
    }

    private RunStyle bodyStyle() {
        return new RunStyle(Theme.ui(BODY_SIZE), Theme.TEXT, null, false, false);
    }

    private void collectBlocks(Node parent, List<Block> out, int indent, int barX) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNext()) {
            collectBlock(n, out, indent, barX);
        }
    }

    private void collectBlock(Node n, List<Block> out, int indent, int barX) {
            if (n instanceof Heading h) {
                int level = Math.max(1, Math.min(6, h.getLevel()));
                float size = switch (level) {
                    case 1 -> 19f;
                    case 2 -> 17f;
                    case 3 -> 15.5f;
                    default -> 14.5f;
                };
                List<Run> runs = new ArrayList<>();
                collectInline(h, new RunStyle(Theme.uiBold(size), Theme.TEXT, null, false, false), runs);
                trimTrailingSpaces(runs);
                if (!runs.isEmpty()) {
                    out.add(new ParaBlock(runs, indent, null, out.isEmpty() ? 0 : 8, 5, barX));
                }
            } else if (n instanceof Paragraph p) {
                List<Run> runs = new ArrayList<>();
                collectInline(p, bodyStyle(), runs);
                trimTrailingSpaces(runs);
                if (!runs.isEmpty()) {
                    out.add(new ParaBlock(runs, indent, null, 0, 7, barX));
                }
            } else if (n instanceof FencedCodeBlock f) {
                String info = f.getInfo() == null ? "" : f.getInfo().trim();
                out.add(new CodeBlock(f.getLiteral() == null ? "" : f.getLiteral(), indent, info, 7, 8, barX));
            } else if (n instanceof IndentedCodeBlock c) {
                out.add(new CodeBlock(c.getLiteral() == null ? "" : c.getLiteral(), indent, "", 7, 8, barX));
            } else if (n instanceof BlockQuote bq) {
                collectBlocks(bq, out, indent + 14, indent + 2);
            } else if (n instanceof BulletList bl) {
                collectList(bl, out, indent, barX, false, 1);
            } else if (n instanceof OrderedList ol) {
                int start = ol.getMarkerStartNumber() == null ? 1 : ol.getMarkerStartNumber();
                collectList(ol, out, indent, barX, true, start);
            } else if (n instanceof ThematicBreak) {
                out.add(new RuleBlock(indent, barX));
            } else if (n instanceof HtmlBlock html) {
                out.add(new CodeBlock(html.getLiteral() == null ? "" : html.getLiteral(), indent, "html", 7, 8, barX));
            } else if (n instanceof TableBlock table) {
                out.add(new CodeBlock(tableToText(table), indent, "table", 7, 8, barX));
            } else {
                collectBlocks(n, out, indent, barX);
            }
    }

    private void collectList(Node list, List<Block> out, int indent, int barX, boolean ordered, int start) {
        int index = start;
        for (Node n = list.getFirstChild(); n != null; n = n.getNext()) {
            if (!(n instanceof ListItem)) {
                continue;
            }
            String marker = ordered ? index + "." : "•";
            int itemIndent = indent + 16;
            int before = out.size();
            boolean first = true;
            for (Node child = n.getFirstChild(); child != null; child = child.getNext()) {
                List<Block> temp = new ArrayList<>();
                collectBlock(child, temp, itemIndent, barX);
                for (Block b : temp) {
                    if (first && b instanceof ParaBlock pb && pb.marker() == null) {
                        b = pb.withMarker(marker);
                    }
                    out.add(b);
                    first = false;
                }
            }
            if (out.size() == before) {
                List<Run> runs = new ArrayList<>();
                out.add(new ParaBlock(runs, itemIndent, marker, 0, 4, barX));
            }
            index++;
        }
    }

    private void collectInline(Node parent, RunStyle style, List<Run> out) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNext()) {
            if (n instanceof Text t) {
                addRun(out, t.getLiteral(), style);
            } else if (n instanceof Code c) {
                RunStyle codeStyle = new RunStyle(Theme.mono(CODE_SIZE), INLINE_CODE_FG, INLINE_CODE_BG, false, false);
                addRun(out, c.getLiteral(), codeStyle);
            } else if (n instanceof Emphasis e) {
                collectInline(e, style.withFont(style.font.deriveFont(style.font.getStyle() | Font.ITALIC)), out);
            } else if (n instanceof StrongEmphasis s) {
                Font bold = style.font.deriveFont(style.font.getStyle() | Font.BOLD);
                collectInline(s, style.withFont(bold), out);
            } else if (n instanceof Strikethrough s) {
                collectInline(s, style.withStrike(true), out);
            } else if (n instanceof Link link) {
                RunStyle linkStyle = new RunStyle(style.font, LINK_COLOR, style.bg, true, style.strike);
                int before = out.size();
                collectInline(link, linkStyle, out);
                String dest = link.getDestination();
                if (dest != null && !dest.isBlank() && !dest.equals(plainText(out, before))) {
                    addRun(out, " (" + dest + ")", style.withColor(Theme.TEXT_FAINT));
                }
            } else if (n instanceof Image image) {
                StringBuilder alt = new StringBuilder();
                collectPlainText(image, alt);
                addRun(out, alt.isEmpty() ? "[图片]" : "[图片: " + alt + "]", style.withColor(Theme.TEXT_MUTED));
            } else if (n instanceof SoftLineBreak) {
                addRun(out, " ", style);
            } else if (n instanceof HardLineBreak) {
                addRun(out, "\n", style);
            } else if (n instanceof HtmlInline html) {
                addRun(out, html.getLiteral(), style);
            } else {
                collectInline(n, style, out);
            }
        }
    }

    private static String plainText(List<Run> runs, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < runs.size(); i++) {
            sb.append(runs.get(i).text());
        }
        return sb.toString();
    }

    private void collectPlainText(Node node, StringBuilder sb) {
        for (Node n = node.getFirstChild(); n != null; n = n.getNext()) {
            if (n instanceof Text t) {
                sb.append(t.getLiteral());
            } else if (n instanceof Code c) {
                sb.append(c.getLiteral());
            } else {
                collectPlainText(n, sb);
            }
        }
    }

    private static void addRun(List<Run> out, String text, RunStyle style) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (!out.isEmpty()) {
            Run last = out.get(out.size() - 1);
            if (last.style.equals(style)) {
                out.set(out.size() - 1, new Run(last.text + text, style));
                return;
            }
        }
        out.add(new Run(text, style));
    }

    private static void trimTrailingSpaces(List<Run> runs) {
        while (!runs.isEmpty()) {
            Run last = runs.get(runs.size() - 1);
            String t = last.text;
            int end = t.length();
            while (end > 0 && Character.isWhitespace(t.charAt(end - 1))) {
                end--;
            }
            if (end == t.length()) {
                return;
            }
            if (end == 0) {
                runs.remove(runs.size() - 1);
            } else {
                runs.set(runs.size() - 1, new Run(t.substring(0, end), last.style));
                return;
            }
        }
    }

    private String tableToText(TableBlock table) {
        List<List<String>> rows = new ArrayList<>();
        collectTableRows(table, rows);
        if (rows.isEmpty()) {
            return "";
        }
        int cols = rows.stream().mapToInt(List::size).max().orElse(0);
        int[] widths = new int[cols];
        for (List<String> row : rows) {
            for (int c = 0; c < row.size(); c++) {
                widths[c] = Math.max(widths[c], displayWidth(row.get(c)));
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            StringBuilder line = new StringBuilder();
            for (int c = 0; c < cols; c++) {
                String cell = c < row.size() ? row.get(c) : "";
                line.append(" ").append(cell).append(" ".repeat(Math.max(1, widths[c] - displayWidth(cell) + 1)));
                if (c < cols - 1) {
                    line.append("│");
                }
            }
            sb.append(line.toString().stripTrailing()).append('\n');
            if (r == 0 && rows.size() > 1) {
                StringBuilder sep = new StringBuilder();
                for (int c = 0; c < cols; c++) {
                    sep.append("─".repeat(widths[c] + 2));
                    if (c < cols - 1) {
                        sep.append("┼");
                    }
                }
                sb.append(sep).append('\n');
            }
        }
        return sb.toString();
    }

    private static int displayWidth(String s) {
        if (s == null) {
            return 0;
        }
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            w += (c > 0x2E80) ? 2 : 1;
        }
        return w;
    }

    private void collectTableRows(Node node, List<List<String>> rows) {
        for (Node n = node.getFirstChild(); n != null; n = n.getNext()) {
            if (n instanceof TableRow row) {
                List<String> cells = new ArrayList<>();
                for (Node c = row.getFirstChild(); c != null; c = c.getNext()) {
                    if (c instanceof TableCell cell) {
                        StringBuilder sb = new StringBuilder();
                        collectPlainText(cell, sb);
                        cells.add(sb.toString().replaceAll("\\s+", " ").trim());
                    }
                }
                rows.add(cells);
            } else {
                collectTableRows(n, rows);
            }
        }
    }

    // ---- Layout ----------------------------------------------------------------------------

    private synchronized void layoutTo(int width) {
        int safeWidth = Math.max(140, width);
        if (safeWidth == laidOutWidth) {
            return;
        }
        laidOutWidth = safeWidth;
        lines.clear();
        codeBoxes.clear();
        rules.clear();
        bars.clear();
        markers.clear();
        selectableRows.clear();
        for (JButton button : codeActionButtons) {
            remove(button);
        }
        codeActionButtons.clear();

        int contentWidth = safeWidth - 2;
        int y = 2;
        boolean any = false;
        FontMetrics monoFm = getFontMetrics(Theme.mono(CODE_SIZE));

        for (Block block : blocks) {
            int blockStart = y;
            if (block instanceof ParaBlock pb) {
                if (pb.runs().isEmpty()) {
                    if (pb.marker() != null) {
                        // Empty list item: still draw its marker on a blank line.
                        int lineH = getFontMetrics(Theme.ui(BODY_SIZE)).getHeight() + 4;
                        markers.add(new VisualMarker(pb.marker(), 3 + pb.indent() - 14,
                                y + 2 + getFontMetrics(Theme.uiBold(12)).getAscent(), Theme.uiBold(12), MARKER_COLOR));
                        y += lineH + pb.spaceAfter();
                    }
                    continue;
                }
                if (any && pb.spaceBefore() > 0) {
                    y += pb.spaceBefore();
                }
                int maxTextWidth = Math.max(60, contentWidth - pb.indent() - 8);
                Wrapped wrapped = wrap(pb.runs(), maxTextWidth);
                int lineTop = y;
                boolean newBlockStart = any;
                // Align the marker with the first visual line.
                if (pb.marker() != null && !wrapped.lines.isEmpty()) {
                    Line first = wrapped.lines.get(0);
                    int baseline = first.y + first.topPad + first.ascent;
                    markers.add(new VisualMarker(pb.marker(), 3 + pb.indent() - 14, baseline,
                            Theme.uiBold(12), MARKER_COLOR));
                }
                for (int lineIndex = 0; lineIndex < wrapped.lines.size(); lineIndex++) {
                    Line l = wrapped.lines.get(lineIndex);
                    int lineY = lineTop + l.y;
                    VisualLine visual = new VisualLine(lineY, 3 + pb.indent(), l.topPad,
                            l.ascent, l.height, l.runs);
                    lines.add(visual);
                    StringBuilder lineText = new StringBuilder();
                    for (PlacedRun pr : l.runs) {
                        lineText.append(pr.run.text());
                    }
                    selectableRows.add(SelectableRow.paragraph(lineY, visual.x, l.ascent, l.height,
                            lineText.toString(), l.runs, lineIndex == 0 && newBlockStart,
                            lineIndex > 0 && wrapped.lines.get(lineIndex - 1).forcedBreak,
                            lineIndex > 0 && wrapped.lines.get(lineIndex - 1).softSpace));
                }
                y += wrapped.height;
                if (pb.barX() >= 0) {
                    bars.add(new VisualBar(3 + pb.barX(), blockStart, y - Math.min(3, pb.spaceAfter())));
                }
                y += pb.spaceAfter();
                any = true;
            } else if (block instanceof CodeBlock cb) {
                if (any) {
                    y += cb.spaceBefore();
                }
                int boxX = 3 + cb.indent();
                int boxW = Math.max(80, contentWidth - cb.indent() - 4);
                int textWidth = boxW - 22;
                List<CodeVisualLine> codeLines = wrapCode(cb.text(), monoFm, Math.max(20, textWidth));
                int lineH = monoFm.getHeight() + 2;
                int boxH = Math.max(lineH + 24, 28 + codeLines.size() * lineH + 6);
                List<String> displayLines = codeLines.stream().map(CodeVisualLine::text).toList();
                codeBoxes.add(new VisualCodeBox(boxX, y, boxW, boxH, displayLines));
                for (int i = 0; i < codeLines.size(); i++) {
                    CodeVisualLine codeLine = codeLines.get(i);
                    int baseline = y + 25 + i * lineH;
                    selectableRows.add(SelectableRow.code(baseline - monoFm.getAscent(), boxX + 11,
                            monoFm.getAscent(), lineH, codeLine.text(), monoFm,
                            any && i == 0, codeLine.sourceLineStart()));
                }
                String normalizedCode = normalizeCodeForCopy(cb.text());
                JButton copyCode = smallCodeButton("复制代码", 70);
                JButton uploadCode = smallCodeButton("上传为脚本", 82);
                int actionWidth = codeBlockAction == null ? 70 : 160;
                int actionX = boxX + boxW - actionWidth - 8;
                copyCode.setBounds(actionX + (codeBlockAction == null ? 0 : 90), y + 4, 70, 20);
                copyCode.addActionListener(e -> {
                    copyText(normalizedCode);
                    copyCode.setText("已复制");
                    Timer reset = new Timer(1200, event -> copyCode.setText("复制代码"));
                    reset.setRepeats(false);
                    reset.start();
                });
                add(copyCode);
                codeActionButtons.add(copyCode);
                if (codeBlockAction != null) {
                    uploadCode.setBounds(actionX, y + 4, 82, 20);
                    uploadCode.setToolTipText("打开上传预览；不会自动执行脚本");
                    uploadCode.addActionListener(e -> codeBlockAction.act(normalizedCode, cb.lang()));
                    add(uploadCode);
                    codeActionButtons.add(uploadCode);
                }
                if (cb.barX() >= 0) {
                    bars.add(new VisualBar(3 + cb.barX(), blockStart, y + boxH));
                }
                y += boxH + cb.spaceAfter();
                any = true;
            } else if (block instanceof RuleBlock rb) {
                if (any) {
                    y += 6;
                }
                rules.add(new VisualRule(3 + rb.indent(), y + 4, Math.max(10, contentWidth - rb.indent() - 8)));
                if (rb.barX() >= 0) {
                    bars.add(new VisualBar(3 + rb.barX(), blockStart, y + 10));
                }
                y += 14;
                any = true;
            }
        }
        int textPosition = 0;
        for (SelectableRow row : selectableRows) {
            if (row != selectableRows.get(0)) {
                textPosition += separatorFor(row).length();
            }
            row.globalStart = textPosition;
            textPosition += row.length();
        }
        contentHeight = Math.max(8, y + 2);
    }

    static String normalizeCodeForCopy(String text) {
        String normalized = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        while (normalized.endsWith("\n")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static JButton smallCodeButton(String text, int width) {
        JButton button = new JButton(text);
        button.setFont(Theme.ui(10.5f));
        button.setForeground(Theme.TEXT_MUTED);
        button.setFocusable(false);
        button.setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 6));
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setPreferredSize(new Dimension(width, 20));
        button.setToolTipText("复制原始代码，不包含按钮或行号");
        return button;
    }

    private static List<CodeVisualLine> wrapCode(String text, FontMetrics fm, int maxWidth) {
        List<CodeVisualLine> result = new ArrayList<>();
        String normalized = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n')
                .replace("\t", "    ");
        if (normalized.isEmpty()) {
            result.add(new CodeVisualLine("", true));
            return result;
        }
        for (String raw : normalized.split("\n", -1)) {
            String line = raw;
            if (line.isEmpty()) {
                result.add(new CodeVisualLine("", true));
                continue;
            }
            if (fm.stringWidth(line) <= maxWidth) {
                result.add(new CodeVisualLine(line, true));
                continue;
            }
            StringBuilder current = new StringBuilder();
            boolean sourceStart = true;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (current.length() > 0 && fm.stringWidth(current.toString() + c) > maxWidth) {
                    result.add(new CodeVisualLine(current.toString(), sourceStart));
                    sourceStart = false;

                    current.setLength(0);
                }
                current.append(c);
            }
            if (current.length() > 0) {
                result.add(new CodeVisualLine(current.toString(), sourceStart));
            }
        }
        return result;
    }

    private record CodeVisualLine(String text, boolean sourceLineStart) {
    }

    private static final class Line {
        final int y;
        final int topPad;
        final int ascent;
        final int height;
        final List<PlacedRun> runs;
        boolean forcedBreak;
        boolean softSpace;

        Line(int y, int topPad, int ascent, int height, List<PlacedRun> runs, boolean forcedBreak) {
            this.y = y;
            this.topPad = topPad;
            this.ascent = ascent;
            this.height = height;
            this.runs = runs;
            this.forcedBreak = forcedBreak;
        }
    }

    private static final class Wrapped {
        final List<Line> lines = new ArrayList<>();
        int height;
    }

    private static final class LineBuilder {
        final List<PlacedRun> runs = new ArrayList<>();
        int width;
        int ascent;
        int descent;
        int height;
        boolean forcedBreak;

        boolean isEmpty() {
            return runs.isEmpty();
        }

        void add(String text, RunStyle style, FontMetrics fm) {
            int w = fm.stringWidth(text);
            runs.add(new PlacedRun(new Run(text, style), width, w, fm.getAscent(), fm.getHeight(), fm));
            width += w;
            ascent = Math.max(ascent, fm.getAscent());
            descent = Math.max(descent, fm.getDescent());
            height = Math.max(height, fm.getHeight());
        }
    }

    private Wrapped wrap(List<Run> runs, int maxWidth) {
        Wrapped wrapped = new Wrapped();
        List<Atom> atoms = new ArrayList<>();
        for (Run run : runs) {
            tokenize(run, atoms);
        }
        java.util.Map<Font, FontMetrics> fmCache = new java.util.HashMap<>();
        FontMetrics bodyFm = getFontMetrics(Theme.ui(BODY_SIZE));
        int y = 0;
        LineBuilder lb = new LineBuilder();
        for (Atom atom : atoms) {
            if (atom.forcedBreak) {
                y = flushLine(wrapped, lb, y, bodyFm);
                wrapped.lines.get(wrapped.lines.size() - 1).forcedBreak = true;
                lb = new LineBuilder();
                y += bodyFm.getHeight() + 2;
                continue;
            }
            FontMetrics fm = fmCache.computeIfAbsent(atom.style.font, font -> getFontMetrics(font));
            int w = fm.stringWidth(atom.text);
            if (atom.space) {
                if (lb.isEmpty()) {
                    continue;
                }
                if (lb.width + w > maxWidth + 1) {
                    y = flushLine(wrapped, lb, y, bodyFm);
                    if (!wrapped.lines.isEmpty()) {
                        wrapped.lines.get(wrapped.lines.size() - 1).softSpace = true;
                    }
                    lb = new LineBuilder();
                    continue;
                }
                lb.add(atom.text, atom.style, fm);
                continue;
            }
            if (!lb.isEmpty() && lb.width + w > maxWidth) {
                boolean softWrap = lb.runs.get(lb.runs.size() - 1).run.text.isBlank();
                y = flushLine(wrapped, lb, y, bodyFm);
                if (softWrap) {
                    wrapped.lines.get(wrapped.lines.size() - 1).softSpace = true;
                }
                lb = new LineBuilder();
            }
            if (w > maxWidth) {
                // Very long token (path, URL): hard-wrap by character.
                StringBuilder chunk = new StringBuilder();
                for (int i = 0; i < atom.text.length(); i++) {
                    char c = atom.text.charAt(i);
                    if (chunk.length() > 0 && fm.stringWidth(chunk.toString() + c) > maxWidth) {
                        lb.add(chunk.toString(), atom.style, fm);
                        y = flushLine(wrapped, lb, y, bodyFm);
                        lb = new LineBuilder();
                        chunk.setLength(0);
                    }
                    chunk.append(c);
                }
                if (chunk.length() > 0) {
                    lb.add(chunk.toString(), atom.style, fm);
                }
            } else {
                lb.add(atom.text, atom.style, fm);
            }
        }
        if (!lb.isEmpty()) {
            y = flushLine(wrapped, lb, y, bodyFm);
        }
        if (wrapped.lines.isEmpty()) {
            y = flushLine(wrapped, new LineBuilder(), y, bodyFm);
        }
        wrapped.height = y;
        return wrapped;
    }

    private static final class Atom {
        final String text;
        final RunStyle style;
        final boolean space;
        final boolean forcedBreak;

        Atom(String text, RunStyle style, boolean space, boolean forcedBreak) {
            this.text = text;
            this.style = style;
            this.space = space;
            this.forcedBreak = forcedBreak;
        }
    }

    private static void tokenize(Run run, List<Atom> atoms) {
        String text = run.text;
        RunStyle style = run.style;
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                flushWord(word, style, atoms);
                atoms.add(new Atom("", style, false, true));
            } else if (Character.isWhitespace(c)) {
                flushWord(word, style, atoms);
                atoms.add(new Atom(" ", style, true, false));
            } else if (isCjk(c)) {
                flushWord(word, style, atoms);
                atoms.add(new Atom(String.valueOf(c), style, false, false));
            } else {
                word.append(c);
            }
        }
        flushWord(word, style, atoms);
    }

    private static void flushWord(StringBuilder word, RunStyle style, List<Atom> atoms) {
        if (word.length() > 0) {
            atoms.add(new Atom(word.toString(), style, false, false));
            word.setLength(0);
        }
    }

    private static boolean isCjk(char c) {
        return (c >= 0x2E80 && c <= 0x9FFF) || (c >= 0xF900 && c <= 0xFAFF) || (c >= 0xFF00 && c <= 0xFFEF);
    }

    private int flushLine(Wrapped wrapped, LineBuilder lb, int y, FontMetrics bodyFm) {
        int ascent = Math.max(lb.ascent, 1);
        int descent = lb.descent;
        int topPad = Math.max(2, (bodyFm.getHeight() - (ascent + descent)) / 2 + 1);
        int lineHeight = Math.max(bodyFm.getHeight() + 3, ascent + descent + topPad + 2);
        int end = lb.runs.size();
        while (end > 0 && lb.runs.get(end - 1).run.text.isBlank()) {
            end--;
        }
        List<PlacedRun> trimmed = new ArrayList<>(lb.runs.subList(0, end));
        wrapped.lines.add(new Line(y, topPad, ascent, lineHeight, trimmed, lb.forcedBreak));
        return y + lineHeight;
    }

    // ---- Text selection --------------------------------------------------------------------

    private static final class SelectableRow {
        final int y;
        final int x;
        final int ascent;
        final int height;
        final String text;
        final List<PlacedRun> runs;
        final FontMetrics codeMetrics;
        final boolean blockStart;
        final boolean forcedBreak;
        final boolean softSpace;
        final boolean code;
        final boolean sourceLineStart;
        int globalStart;

        private SelectableRow(int y, int x, int ascent, int height, String text,
                              List<PlacedRun> runs, FontMetrics codeMetrics,
                              boolean blockStart, boolean forcedBreak, boolean softSpace, boolean code,
                              boolean sourceLineStart) {
            this.y = y;
            this.x = x;
            this.ascent = ascent;
            this.height = height;
            this.text = text;
            this.runs = runs;
            this.codeMetrics = codeMetrics;
            this.blockStart = blockStart;
            this.forcedBreak = forcedBreak;
            this.softSpace = softSpace;
            this.code = code;
            this.sourceLineStart = sourceLineStart;
        }

        static SelectableRow paragraph(int y, int x, int ascent, int height, String text,
                                       List<PlacedRun> runs, boolean blockStart,
                                       boolean forcedBreak, boolean softSpace) {
            return new SelectableRow(y, x, ascent, height, text, runs, null,
                    blockStart, forcedBreak, softSpace, false, true);
        }

        static SelectableRow code(int y, int x, int ascent, int lineHeight, String text,
                                  FontMetrics fm, boolean blockStart, boolean sourceLineStart) {
            return new SelectableRow(y, x, ascent, lineHeight, text, List.of(), fm,
                    blockStart, false, false, true, sourceLineStart);
        }

        int length() {
            return text.length();
        }

        int indexAt(int mouseX) {
            if (mouseX <= x) {
                return 0;
            }
            if (code) {
                if (codeMetrics == null || text.isEmpty()) {
                    return text.length();
                }
                int charWidth = Math.max(1, codeMetrics.stringWidth("M"));
                return Math.min(text.length(), (mouseX - x + charWidth / 2) / charWidth);
            }
            int offset = 0;
            for (PlacedRun run : runs) {
                int localX = mouseX - x - run.x;
                if (localX <= run.width) {
                    return offset + charIndex(run.run.text, run.metrics, localX);
                }
                offset += run.run.text.length();
            }
            return text.length();
        }

        int xForIndex(int index) {
            if (code) {
                return x + (codeMetrics == null ? 0
                        : codeMetrics.stringWidth(text.substring(0, Math.min(index, text.length()))));
            }
            int offset = 0;
            for (PlacedRun run : runs) {
                int end = offset + run.run.text.length();
                if (index <= end || run == runs.get(runs.size() - 1)) {
                    int local = Math.max(0, Math.min(run.run.text.length(), index - offset));
                    return x + run.x + run.metrics.stringWidth(run.run.text.substring(0, local));
                }
                offset = end;
            }
            return x;
        }

        private static int charIndex(String value, FontMetrics fm, int localX) {
            if (fm == null) {
                return value.length();
            }
            int best = 0;
            for (int i = 1; i <= value.length(); i++) {
                if (Character.isLowSurrogate(value.charAt(i - 1))) {
                    continue;
                }
                int width = fm.stringWidth(value.substring(0, i));
                if (width <= localX) {
                    best = i;
                }
                if (width >= localX) {
                    break;
                }
            }
            return best;
        }
    }

    // ---- Visual records --------------------------------------------------------------------

    private static final class VisualLine {
        final int y;
        final int x;
        final int topPad;
        final int ascent;
        final int height;
        final List<PlacedRun> runs;

        VisualLine(int y, int x, int topPad, int ascent, int height, List<PlacedRun> runs) {
            this.y = y;
            this.x = x;
            this.topPad = topPad;
            this.ascent = ascent;
            this.height = height;
            this.runs = runs;
        }
    }

    private record PlacedRun(Run run, int x, int width, int ascent, int height, FontMetrics metrics) {
    }

    private record VisualCodeBox(int x, int y, int width, int height, List<String> lines) {
    }

    private record VisualRule(int x, int y, int width) {
    }

    private record VisualBar(int x, int y, int y2) {
    }

    private record VisualMarker(String text, int x, int baseline, Font font, Color color) {
    }
}

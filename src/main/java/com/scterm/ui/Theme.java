package com.scterm.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;

import javax.swing.BorderFactory;
import javax.swing.UIManager;
import javax.swing.border.Border;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Central palette, fonts and FlatLaf setup for the desktop client.
 */
public final class Theme {

    public static final Color BG_ROOT = new Color(0x070b14);
    public static final Color BG_SIDEBAR = new Color(0x0a101d);
    public static final Color BG_PANEL = new Color(0x0d1526);
    public static final Color BG_CARD = new Color(0x101a2e);
    public static final Color BG_CARD_HOVER = new Color(0x142139);
    public static final Color BG_INPUT = new Color(0x0b1322);
    public static final Color BG_ELEVATED = new Color(0x15223a);
    public static final Color BG_CODE = new Color(0x080e1a);

    public static final Color BORDER = new Color(0x1e2b42);
    public static final Color BORDER_STRONG = new Color(0x2b3d5a);
    public static final Color BORDER_FOCUS = new Color(0x22d3ee);

    public static final Color TEXT = new Color(0xe6edf8);
    public static final Color TEXT_SOFT = new Color(0xb9c6da);
    public static final Color TEXT_MUTED = new Color(0x8fa1bb);
    public static final Color TEXT_FAINT = new Color(0x62748f);

    public static final Color ACCENT = new Color(0x22d3ee);
    public static final Color ACCENT_BRIGHT = new Color(0x67e8f9);
    public static final Color ACCENT_DARK = new Color(0x0e7490);
    public static final Color INDIGO = new Color(0x818cf8);
    public static final Color VIOLET = new Color(0xa78bfa);
    public static final Color GREEN = new Color(0x34d399);
    public static final Color AMBER = new Color(0xfbbf24);
    public static final Color ORANGE = new Color(0xfb923c);
    public static final Color RED = new Color(0xf87171);
    public static final Color RED_SOFT = new Color(0x2a141a);

    public static final Font UI_FONT;
    public static final Font UI_BOLD;
    public static final Font MONO_FONT;
    private static final String MONO_FAMILY;
    private static final String NERD_FAMILY;
    private static final boolean NERD_AVAILABLE;

    static {
        // Bundle JetBrainsMono Nerd Font Mono so zsh/powerline glyphs render out
        // of the box on machines that do not have a Nerd Font installed.
        registerBundledFont("/fonts/JetBrainsMonoNerdFontMono-Regular.ttf");
        registerBundledFont("/fonts/JetBrainsMonoNerdFontMono-Bold.ttf");
        Set<String> families = new HashSet<>(Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        String ui = firstAvailable(families, "Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC",
                "Noto Sans CJK SC", "Source Han Sans SC", "Segoe UI", "Dialog");
        UI_FONT = new Font(ui, Font.PLAIN, 13);
        UI_BOLD = new Font(ui, Font.BOLD, 13);
        MONO_FAMILY = firstAvailableMono(families, "JetBrains Mono", "Sarasa Mono SC",
                "Noto Sans Mono CJK SC", "Source Han Mono SC", "NSimSun", "SimSun", "MS Gothic", "Monospaced");
        MONO_FONT = new Font(MONO_FAMILY, Font.PLAIN, 12);
        // "JetBrainsMono NFM" is the internal family name of the bundled
        // JetBrainsMonoNerdFontMono-*.ttf files; the longer names cover system installs.
        String nerd = firstAvailable(families, "JetBrainsMono NFM", "JetBrainsMono Nerd Font Mono",
                "JetBrainsMonoNL NFM", "JetBrainsMonoNL Nerd Font Mono");
        NERD_AVAILABLE = families.contains(nerd);
        NERD_FAMILY = NERD_AVAILABLE ? nerd : MONO_FAMILY;
    }

    private static void registerBundledFont(String resourcePath) {
        try (InputStream in = Theme.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return;
            }
            Font font = Font.createFont(Font.TRUETYPE_FONT, in);
            GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(font);
        } catch (Exception ignored) {
            // Missing/invalid bundled font simply falls back to system monospace fonts.
        }
    }

    private Theme() {
    }

    private static String firstAvailable(Set<String> families, String... candidates) {
        for (String candidate : candidates) {
            if (families.contains(candidate)) {
                return candidate;
            }
        }
        return candidates[candidates.length - 1];
    }

    /**
     * Picks a monospace family that can also render Chinese, so terminal
     * output, code blocks and the command input never fall back to tofu boxes.
     */
    private static String firstAvailableMono(Set<String> families, String... candidates) {
        String sample = "中文命令";
        for (String candidate : candidates) {
            Font probe = new Font(candidate, Font.PLAIN, 12);
            boolean resolved = families.contains(candidate) || !"Dialog".equals(probe.getFamily());
            if (resolved && probe.canDisplayUpTo(sample) == -1) {
                return candidate;
            }
        }
        return "Monospaced";
    }

    public static Font ui(float size) {
        return UI_FONT.deriveFont(size);
    }

    public static Font uiBold(float size) {
        return UI_BOLD.deriveFont(size);
    }

    public static Font mono(float size) {
        return MONO_FONT.deriveFont(size);
    }

    public static String monoFamily() {
        return MONO_FAMILY;
    }

    /**
     * Terminal font: bundled Nerd Font Mono (ASCII + Powerline/Nerd glyphs) when
     * available, otherwise the regular CJK-friendly monospace family.
     */
    public static Font terminalFont(float size) {
        if (NERD_AVAILABLE) {
            return new Font(NERD_FAMILY, Font.PLAIN, 14).deriveFont(size);
        }
        return mono(size);
    }

    public static boolean nerdFontAvailable() {
        return NERD_AVAILABLE;
    }

    /**
     * Finds a fallback font able to render the characters (e.g. the emoji used
     * by some zsh prompts) that the bundled Nerd Font does not cover.
     */
    public static Font displayFallback(char[] chars, int start, int end, float size, int style) {
        String[] candidates = {"Segoe UI Emoji", "Segoe UI Symbol", "Noto Color Emoji", "Noto Emoji",
                "Apple Color Emoji", "Dialog", "SansSerif"};
        for (String family : candidates) {
            Font probe = new Font(family, style, 12).deriveFont(size);
            if (probe.canDisplayUpTo(chars, start, end) == -1) {
                return probe;
            }
        }
        return null;
    }

    public static Color alpha(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), Math.max(0, Math.min(255, alpha)));
    }

    public static Border padding(int top, int left, int bottom, int right) {
        return BorderFactory.createEmptyBorder(top, left, bottom, right);
    }

    /** Installs the FlatLaf dark look and feel with the Scterm palette. */
    public static void install() {
        FlatDarkLaf.setup();
        FlatLaf.setGlobalExtraDefaults(java.util.Map.of(
                "@accentColor", "#22d3ee",
                "@background", "#0d1526",
                "@foreground", "#e6edf8"
        ));
        UIManager.put("defaultFont", ui(13));
        UIManager.put("Panel.background", BG_ROOT);
        UIManager.put("Viewport.background", BG_ROOT);
        UIManager.put("Component.arc", 10);
        UIManager.put("Component.borderColor", BORDER_STRONG);
        UIManager.put("Component.disabledBorderColor", BORDER);
        UIManager.put("Component.focusedBorderColor", BORDER_FOCUS);
        UIManager.put("Component.accentColor", ACCENT);
        UIManager.put("Component.innerFocusWidth", 0);
        UIManager.put("Component.focusWidth", 1);

        UIManager.put("TextComponent.arc", 10);
        UIManager.put("TextComponent.selectionBackground", new Color(0x1d4ed8));
        UIManager.put("TextComponent.selectionForeground", Color.WHITE);
        UIManager.put("TextComponent.placeholderForeground", TEXT_FAINT);
        UIManager.put("TextField.background", BG_INPUT);
        UIManager.put("TextField.foreground", TEXT);
        UIManager.put("TextField.caretForeground", TEXT);
        UIManager.put("TextField.inactiveBackground", BG_INPUT);
        UIManager.put("TextField.disabledBackground", new Color(0x0c1424));
        UIManager.put("TextField.disabledForeground", TEXT_FAINT);
        UIManager.put("PasswordField.background", BG_INPUT);
        UIManager.put("PasswordField.foreground", TEXT);
        UIManager.put("PasswordField.caretForeground", TEXT);
        UIManager.put("PasswordField.inactiveBackground", BG_INPUT);
        UIManager.put("PasswordField.disabledBackground", new Color(0x0c1424));
        UIManager.put("TextArea.background", BG_INPUT);
        UIManager.put("TextArea.foreground", TEXT);
        UIManager.put("TextArea.caretForeground", TEXT);
        UIManager.put("TextArea.inactiveBackground", BG_INPUT);
        UIManager.put("TextPane.background", BG_ROOT);
        UIManager.put("EditorPane.background", BG_ROOT);

        UIManager.put("ComboBox.background", BG_INPUT);
        UIManager.put("ComboBox.foreground", TEXT);
        UIManager.put("ComboBox.buttonBackground", BG_INPUT);
        UIManager.put("ComboBox.buttonArrowColor", TEXT_MUTED);
        UIManager.put("ComboBox.buttonEditableBackground", BG_INPUT);
        UIManager.put("ComboBox.selectionBackground", BG_ELEVATED);
        UIManager.put("ComboBox.selectionForeground", TEXT);
        UIManager.put("ComboBox.disabledBackground", new Color(0x0c1424));
        UIManager.put("ComboBox.disabledForeground", TEXT_FAINT);
        UIManager.put("ComboBox.arc", 10);
        UIManager.put("PopupMenu.background", BG_CARD);
        UIManager.put("PopupMenu.borderColor", BORDER_STRONG);
        UIManager.put("PopupMenu.foreground", TEXT);
        UIManager.put("MenuItem.background", BG_CARD);
        UIManager.put("MenuItem.foreground", TEXT);
        UIManager.put("MenuItem.selectionBackground", BG_ELEVATED);
        UIManager.put("MenuItem.selectionForeground", TEXT);
        UIManager.put("List.background", BG_PANEL);
        UIManager.put("List.foreground", TEXT);
        UIManager.put("List.selectionBackground", BG_ELEVATED);
        UIManager.put("List.selectionForeground", TEXT);
        UIManager.put("List.selectionInactiveBackground", BG_ELEVATED);
        UIManager.put("List.selectionInactiveForeground", TEXT);
        UIManager.put("ScrollPane.background", BG_ROOT);
        UIManager.put("ScrollPane.borderColor", BORDER);
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ScrollBar.thumbArc", 10);
        UIManager.put("ScrollBar.thumbInsets", new Insets(2, 2, 2, 2));
        UIManager.put("ScrollBar.track", BG_ROOT);
        UIManager.put("ScrollBar.thumb", new Color(0x2a3a54));
        UIManager.put("ScrollBar.hoverThumbColor", new Color(0x3b5174));
        UIManager.put("ScrollBar.pressedThumbColor", new Color(0x4d678f));
        UIManager.put("ScrollBar.showButtons", false);
        UIManager.put("CheckBox.background", BG_ROOT);
        UIManager.put("CheckBox.foreground", TEXT_SOFT);
        UIManager.put("CheckBox.icon.background", BG_INPUT);
        UIManager.put("CheckBox.icon.borderColor", BORDER_STRONG);
        UIManager.put("CheckBox.icon.selectedBackground", ACCENT);
        UIManager.put("CheckBox.icon.selectedBorderColor", ACCENT);
        UIManager.put("CheckBox.icon.checkmarkColor", new Color(0x04121f));
        UIManager.put("ToolTip.background", BG_ELEVATED);
        UIManager.put("ToolTip.foreground", TEXT);
        UIManager.put("ToolTip.borderColor", BORDER_STRONG);
        UIManager.put("OptionPane.background", BG_PANEL);
        UIManager.put("OptionPane.messageForeground", TEXT);
        UIManager.put("FileChooser.background", BG_PANEL);
        UIManager.put("Label.foreground", TEXT);
        UIManager.put("Label.disabledForeground", TEXT_FAINT);
    }
}

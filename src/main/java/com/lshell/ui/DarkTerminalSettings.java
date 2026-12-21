package com.lshell.ui;

import com.jediterm.core.Color;
import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.emulator.ColorPalette;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;
import org.jetbrains.annotations.NotNull;

import java.awt.Font;

/** JediTerm settings tuned for the Lshell dark slate terminal. */
public class DarkTerminalSettings extends DefaultSettingsProvider {

    private static final int FG = 0xe6edf8;
    private static final int BG = 0x080e1a;

    public static final float DEFAULT_FONT_SIZE = 14f;
    public static final float MIN_FONT_SIZE = 8f;
    public static final float MAX_FONT_SIZE = 32f;

    private float fontSize;

    public DarkTerminalSettings() {
        this(DEFAULT_FONT_SIZE);
    }

    public DarkTerminalSettings(float fontSize) {
        this.fontSize = clampFontSize(fontSize);
    }

    public void setFontSize(float fontSize) {
        this.fontSize = clampFontSize(fontSize);
    }

    public static float clampFontSize(float size) {
        if (Float.isNaN(size)) {
            return DEFAULT_FONT_SIZE;
        }
        return Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, size));
    }

    @Override
    public Font getTerminalFont() {
        return Theme.terminalFont(fontSize);
    }

    @Override
    public float getTerminalFontSize() {
        return fontSize;
    }

    @Override
    public float getLineSpacing() {
        return 1.05f;
    }

    @Override
    public @NotNull TerminalColor getDefaultForeground() {
        return TerminalColor.rgb(r(FG), g(FG), b(FG));
    }

    @Override
    public @NotNull TerminalColor getDefaultBackground() {
        return TerminalColor.rgb(r(BG), g(BG), b(BG));
    }

    @Override
    public @NotNull TextStyle getDefaultStyle() {
        return new TextStyle(getDefaultForeground(), getDefaultBackground());
    }

    @Override
    public @NotNull TextStyle getSelectionColor() {
        return new TextStyle(TerminalColor.rgb(0xf0, 0xf6, 0xff), TerminalColor.rgb(0x1f, 0x4e, 0x8f));
    }

    @Override
    public @NotNull TextStyle getFoundPatternColor() {
        return new TextStyle(TerminalColor.rgb(0x04, 0x12, 0x1f), TerminalColor.rgb(0xfb, 0xbf, 0x24));
    }

    @Override
    public TextStyle getHyperlinkColor() {
        return new TextStyle(TerminalColor.rgb(0x22, 0xd3, 0xee), getDefaultBackground());
    }

    @Override
    public boolean useInverseSelectionColor() {
        return false;
    }

    @Override
    public boolean audibleBell() {
        return false;
    }

    @Override
    public int getBufferMaxLinesCount() {
        return 5000;
    }

    @Override
    public int maxRefreshRate() {
        return 60;
    }

    @Override
    public @NotNull ColorPalette getTerminalColorPalette() {
        return Palette.INSTANCE;
    }

    private static int r(int rgb) {
        return (rgb >> 16) & 0xff;
    }

    private static int g(int rgb) {
        return (rgb >> 8) & 0xff;
    }

    private static int b(int rgb) {
        return rgb & 0xff;
    }

    /** Calm, high-contrast palette that sits well on the dark navy background. */
    private static final class Palette extends ColorPalette {
        private static final Palette INSTANCE = new Palette();
        private static final Color[] COLORS = {
                new Color(0x0c1424), new Color(0xf87171), new Color(0x34d399), new Color(0xfbbf24),
                new Color(0x60a5fa), new Color(0xc084fc), new Color(0x22d3ee), new Color(0xcbd5e1),
                new Color(0x475569), new Color(0xfca5a5), new Color(0x6ee7b7), new Color(0xfde68a),
                new Color(0x93c5fd), new Color(0xd8b4fe), new Color(0x67e8f9), new Color(0xffffff)
        };

        @Override
        protected @NotNull Color getForegroundByColorIndex(int colorIndex) {
            return COLORS[Math.floorMod(colorIndex, COLORS.length)];
        }

        @Override
        protected @NotNull Color getBackgroundByColorIndex(int colorIndex) {
            return COLORS[Math.floorMod(colorIndex, COLORS.length)];
        }
    }
}

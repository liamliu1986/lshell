package com.lshell.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DarkTerminalSettingsTest {

    @Test
    void clampsZoomFontSizeToSupportedRange() {
        assertEquals(DarkTerminalSettings.MIN_FONT_SIZE, DarkTerminalSettings.clampFontSize(1f));
        assertEquals(DarkTerminalSettings.MAX_FONT_SIZE, DarkTerminalSettings.clampFontSize(200f));
        assertEquals(18f, DarkTerminalSettings.clampFontSize(18f));
        assertEquals(DarkTerminalSettings.DEFAULT_FONT_SIZE, DarkTerminalSettings.clampFontSize(Float.NaN));
    }

    @Test
    void setFontSizeClampsAndKeepsFontSizeConsistent() {
        DarkTerminalSettings settings = new DarkTerminalSettings();
        settings.setFontSize(20f);
        assertEquals(20f, settings.getTerminalFontSize());
        settings.setFontSize(0f);
        assertEquals(DarkTerminalSettings.MIN_FONT_SIZE, settings.getTerminalFontSize());
        settings.setFontSize(99f);
        assertEquals(DarkTerminalSettings.MAX_FONT_SIZE, settings.getTerminalFontSize());
    }
}

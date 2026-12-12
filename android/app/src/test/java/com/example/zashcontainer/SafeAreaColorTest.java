package com.example.zashcontainer;

import org.junit.Test;

import static org.junit.Assert.*;

public class SafeAreaColorTest {

    @Test
    public void translucentDangerBannerCompositesToSoftPinkInsteadOfSolidRed() {
        // MBot --status-danger-soft rgba(217, 31, 55, 0.12) over --bg-surface #f2f2ed (242, 242, 237)
        int[] rgb = SafeAreaController.parseCssColorRgb("\"rgba(217, 31, 55, 0.12)\"", 242, 242, 237);
        assertNotNull(rgb);
        assertEquals(239, rgb[0]);
        assertEquals(217, rgb[1]);
        assertEquals(215, rgb[2]);
        assertTrue("Composited soft pink banner must keep status bar icons dark",
                SafeAreaController.isLightRgb(rgb[0], rgb[1], rgb[2]));
    }

    @Test
    public void translucentScrimNeverTurnsPureBlackWhenComposited() {
        int[] rgb = SafeAreaController.parseCssColorRgb("rgba(0, 0, 0, 0.5)", 242, 242, 237);
        assertNotNull(rgb);
        assertEquals(121, rgb[0]);
        assertEquals(121, rgb[1]);
        assertEquals(119, rgb[2]);
    }

    @Test
    public void opaqueRgbAndHexParseCleanly() {
        int[] surface = SafeAreaController.parseCssColorRgb("rgb(242, 242, 237)", 0, 0, 0);
        assertArrayEquals(new int[]{ 242, 242, 237 }, surface);
        assertTrue(SafeAreaController.isLightRgb(surface[0], surface[1], surface[2]));

        int[] dark = SafeAreaController.parseCssColorRgb("#181818", 255, 255, 255);
        assertArrayEquals(new int[]{ 24, 24, 24 }, dark);
        assertFalse(SafeAreaController.isLightRgb(dark[0], dark[1], dark[2]));

        assertNull(SafeAreaController.parseCssColorRgb("rgba(0, 0, 0, 0)", 255, 255, 255));
    }
}

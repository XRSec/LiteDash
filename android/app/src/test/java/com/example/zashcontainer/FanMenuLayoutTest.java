package com.example.zashcontainer;

import org.junit.Test;

import static org.junit.Assert.*;

public class FanMenuLayoutTest {

    private void assertKaleidoscopeValid(
            String label,
            float fabCx, float fabCy, boolean rightDock,
            float minX, float maxX, float minY, float maxY
    ) {
        float d = 3f; // 3x density (1080x2400 -> 360x800dp)
        float innerSize = 40f * d;
        float outerSize = 36f * d;
        float fabRadius = 22f * d;

        FloatingBallController.KaleidoscopeLayout layout = FloatingBallController.computeKaleidoscopeLayout(
                fabCx, fabCy, rightDock,
                3, 4,
                innerSize, outerSize,
                10f * d, 16f * d,
                minX, maxX, minY, maxY,
                78f * d, 134f * d, 168f * d
        );

        assertEquals(3, layout.innerPositions.length);
        assertEquals(4, layout.outerPositions.length);

        // Bounds check for inner ring
        for (int i = 0; i < layout.innerPositions.length; i++) {
            float x = layout.innerPositions[i][0];
            float y = layout.innerPositions[i][1];
            assertTrue(label + " inner[" + i + "] left out: " + x, x >= minX - 0.5f);
            assertTrue(label + " inner[" + i + "] right out: " + (x + innerSize), x + innerSize <= maxX + 0.5f);
            assertTrue(label + " inner[" + i + "] top out: " + y, y >= minY - 0.5f);
            assertTrue(label + " inner[" + i + "] bottom out: " + (y + innerSize), y + innerSize <= maxY + 0.5f);

            float cx = x + innerSize / 2f;
            float cy = y + innerSize / 2f;
            float distFab = (float) Math.hypot(cx - fabCx, cy - fabCy);
            assertTrue(label + " inner[" + i + "] too close to FAB: " + distFab,
                    distFab >= fabRadius + innerSize / 2f + 10f * d);
        }

        // Bounds check for outer ring
        for (int i = 0; i < layout.outerPositions.length; i++) {
            float x = layout.outerPositions[i][0];
            float y = layout.outerPositions[i][1];
            assertTrue(label + " outer[" + i + "] left out: " + x, x >= minX - 0.5f);
            assertTrue(label + " outer[" + i + "] right out: " + (x + outerSize), x + outerSize <= maxX + 0.5f);
            assertTrue(label + " outer[" + i + "] top out: " + y, y >= minY - 0.5f);
            assertTrue(label + " outer[" + i + "] bottom out: " + (y + outerSize), y + outerSize <= maxY + 0.5f);
        }

        // Pairwise non-overlap inside inner ring
        for (int i = 0; i < layout.innerPositions.length; i++) {
            for (int j = i + 1; j < layout.innerPositions.length; j++) {
                float dist = (float) Math.hypot(
                        layout.innerPositions[i][0] - layout.innerPositions[j][0],
                        layout.innerPositions[i][1] - layout.innerPositions[j][1]
                );
                assertTrue(label + " inner overlap " + i + "," + j + " dist=" + dist,
                        dist >= innerSize + 8f * d);
            }
        }

        // Pairwise non-overlap inside outer ring
        for (int i = 0; i < layout.outerPositions.length; i++) {
            for (int j = i + 1; j < layout.outerPositions.length; j++) {
                float dist = (float) Math.hypot(
                        layout.outerPositions[i][0] - layout.outerPositions[j][0],
                        layout.outerPositions[i][1] - layout.outerPositions[j][1]
                );
                assertTrue(label + " outer overlap " + i + "," + j + " dist=" + dist,
                        dist >= outerSize + 8f * d);
            }
        }

        // Cross-ring non-overlap (inner vs outer)
        float minCrossDist = (innerSize + outerSize) / 2f + 14f * d;
        for (int i = 0; i < layout.innerPositions.length; i++) {
            float icx = layout.innerPositions[i][0] + innerSize / 2f;
            float icy = layout.innerPositions[i][1] + innerSize / 2f;
            for (int j = 0; j < layout.outerPositions.length; j++) {
                float ocx = layout.outerPositions[j][0] + outerSize / 2f;
                float ocy = layout.outerPositions[j][1] + outerSize / 2f;
                float dist = (float) Math.hypot(icx - ocx, icy - ocy);
                assertTrue(label + " cross-ring overlap inner[" + i + "] vs outer[" + j + "] dist=" + dist,
                        dist >= minCrossDist);
            }
        }
    }

    @Test
    public void doubleRingKaleidoscopeNeverOverlapsAtAnyDockPosition() {
        float minX = 30f, maxX = 1050f, minY = 150f, maxY = 2310f;

        // Bottom-left (user screenshot dock) & extreme corner
        assertKaleidoscopeValid("bottom-left", 96f, 2080f, false, minX, maxX, minY, maxY);
        assertKaleidoscopeValid("extreme-bottom-left", 96f, 2240f, false, minX, maxX, minY, maxY);
        // Bottom-right & extreme corner
        assertKaleidoscopeValid("bottom-right", 984f, 2080f, true, minX, maxX, minY, maxY);
        assertKaleidoscopeValid("extreme-bottom-right", 984f, 2240f, true, minX, maxX, minY, maxY);
        // Top-left & top-right
        assertKaleidoscopeValid("top-left", 96f, 230f, false, minX, maxX, minY, maxY);
        assertKaleidoscopeValid("top-right", 984f, 230f, true, minX, maxX, minY, maxY);
        // Middle-left & middle-right
        assertKaleidoscopeValid("middle-left", 96f, 1200f, false, minX, maxX, minY, maxY);
        assertKaleidoscopeValid("middle-right", 984f, 1200f, true, minX, maxX, minY, maxY);
    }
}

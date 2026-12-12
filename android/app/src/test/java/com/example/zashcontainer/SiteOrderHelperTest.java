package com.example.zashcontainer;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class SiteOrderHelperTest {

    private SiteItem makeSite(String id, String name) {
        SiteItem s = new SiteItem(name, "https://example.test/" + id);
        s.setId(id);
        return s;
    }

    @Test
    public void controlCenterPrioritizesCurrentThenKeepAliveMruAndPreservesOriginalIndices() {
        List<SiteItem> all = Arrays.asList(
                makeSite("s0", "CPA"),
                makeSite("s1", "PiWeb"),
                makeSite("s2", "OpenWrt"),
                makeSite("s3", "ZashBoard"),
                makeSite("s4", "CEM"),
                makeSite("s5", "MBot")
        );
        List<SiteOrderHelper.IndexedSite> sorted = SiteOrderHelper.sortForControlCenter(
                all, "s5", Arrays.asList("s5", "s2", "s3")
        );

        assertEquals(6, sorted.size());
        assertEquals("s5", sorted.get(0).site.getId());
        assertEquals(5, sorted.get(0).originalIndex);
        assertTrue(sorted.get(0).isCurrent);
        assertTrue(sorted.get(0).isAlive);

        assertEquals("s2", sorted.get(1).site.getId());
        assertEquals(2, sorted.get(1).originalIndex);
        assertTrue(sorted.get(1).isAlive);

        assertEquals("s3", sorted.get(2).site.getId());
        assertEquals(3, sorted.get(2).originalIndex);
        assertTrue(sorted.get(2).isAlive);

        assertEquals("s0", sorted.get(3).site.getId());
        assertEquals(0, sorted.get(3).originalIndex);
        assertFalse(sorted.get(3).isAlive);
    }

    @Test
    public void openedOnlySwitchExcludesUnopenedSitesAndCentersActiveSession() {
        List<SiteItem> all = Arrays.asList(
                makeSite("s0", "CPA"),
                makeSite("s1", "PiWeb"),
                makeSite("s2", "OpenWrt"),
                makeSite("s3", "ZashBoard"),
                makeSite("s4", "CEM"),
                makeSite("s5", "MBot")
        );
        SiteItem eph = makeSite("ephemeral:https://demo.local", "TempDoc");

        // Only 4 sessions opened: MBot (active), OpenWrt, ZashBoard, TempDoc; CPA/PiWeb/CEM are unopened
        List<SiteItem> strip = SiteOrderHelper.buildOpenedOnlyBilateralOrder(
                all,
                Collections.singletonList(eph),
                "s5",
                Arrays.asList("s5", "s2", "s3", "ephemeral:https://demo.local")
        );

        assertEquals(4, strip.size());
        // Center is s5 at index 2: [ephemeral, s2, s5, s3]
        assertEquals("ephemeral:https://demo.local", strip.get(0).getId());
        assertEquals("s2", strip.get(1).getId());
        assertEquals("s5", strip.get(2).getId());
        assertEquals("s3", strip.get(3).getId());
    }

    @Test
    public void openedOnlySwitchReturnsSingleItemWhenOnlyOneSessionOpen() {
        List<SiteItem> all = Arrays.asList(makeSite("s0", "CPA"), makeSite("s1", "MBot"));
        List<SiteItem> strip = SiteOrderHelper.buildOpenedOnlyBilateralOrder(
                all, Collections.emptyList(), "s1", Collections.singletonList("s1")
        );
        assertEquals(1, strip.size());
        assertEquals("s1", strip.get(0).getId());
    }

    @Test
    public void bilateralAllSitesSwitchPlacesRecentActiveSitesImmediatelyOnLeftAndRight() {
        List<SiteItem> all = Arrays.asList(
                makeSite("s0", "CPA"),
                makeSite("s1", "PiWeb"),
                makeSite("s2", "OpenWrt"),
                makeSite("s3", "ZashBoard"),
                makeSite("s4", "CEM"),
                makeSite("s5", "MBot")
        );
        List<SiteItem> strip = SiteOrderHelper.buildBilateralSwitchOrder(
                all, "s5", Arrays.asList("s5", "s2", "s3", "s0")
        );

        assertEquals(6, strip.size());
        assertEquals("s5", strip.get(3).getId());
        assertEquals("s2", strip.get(2).getId());
        assertEquals("s3", strip.get(4).getId());
        assertEquals("s0", strip.get(1).getId());
    }
}

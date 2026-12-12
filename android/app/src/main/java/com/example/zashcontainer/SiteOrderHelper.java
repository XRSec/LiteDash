package com.example.zashcontainer;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java site ordering helper for:
 * 1. Long-press Quick-Switch HUD: defaults to showing ONLY currently opened/keep-alive sessions,
 *    centering the active session and placing the most recently active sessions immediately on its
 *    left and right sides.
 * 2. Control Center list: prioritizes current active session -> other keep-alive MRU sessions ->
 *    remaining inactive sites while preserving each site's original SiteManager index.
 */
public final class SiteOrderHelper {

    public static final int SWITCH_ORDER_OPENED_ONLY = 0;
    public static final int SWITCH_ORDER_ACTIVE_BILATERAL = 1;
    public static final int SWITCH_ORDER_LIST = 2;

    private SiteOrderHelper() {}

    public static final class IndexedSite {
        public final SiteItem site;
        public final int originalIndex;
        public final boolean isCurrent;
        public final boolean isAlive;

        public IndexedSite(@NonNull SiteItem site, int originalIndex, boolean isCurrent, boolean isAlive) {
            this.site = site;
            this.originalIndex = originalIndex;
            this.isCurrent = isCurrent;
            this.isAlive = isAlive;
        }
    }

    /**
     * Builds the Control Center display list:
     * 1. Current active site first (if present in saved list).
     * 2. Other keep-alive active sites ordered by MRU (most recently used first).
     * 3. Remaining inactive sites in their original saved order.
     */
    @NonNull
    public static List<IndexedSite> sortForControlCenter(
            @Nullable List<SiteItem> allSites,
            @Nullable String activeSiteId,
            @Nullable List<String> mruAliveSiteIds
    ) {
        if (allSites == null || allSites.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, Integer> idToOrigIndex = new LinkedHashMap<>();
        for (int i = 0; i < allSites.size(); i++) {
            SiteItem s = allSites.get(i);
            if (s != null && s.getId() != null && !idToOrigIndex.containsKey(s.getId())) {
                idToOrigIndex.put(s.getId(), i);
            }
        }

        Set<String> aliveSet = new HashSet<>();
        if (mruAliveSiteIds != null) {
            aliveSet.addAll(mruAliveSiteIds);
        }

        List<IndexedSite> result = new ArrayList<>(allSites.size());
        Set<Integer> addedIndices = new HashSet<>();

        // 1. Current active site first
        if (activeSiteId != null && idToOrigIndex.containsKey(activeSiteId)) {
            int idx = idToOrigIndex.get(activeSiteId);
            addedIndices.add(idx);
            result.add(new IndexedSite(allSites.get(idx), idx, true, true));
        }

        // 2. Other keep-alive MRU sites in recency order
        if (mruAliveSiteIds != null) {
            for (String id : mruAliveSiteIds) {
                if (id == null || id.equals(activeSiteId)) continue;
                Integer idx = idToOrigIndex.get(id);
                if (idx != null && addedIndices.add(idx)) {
                    result.add(new IndexedSite(allSites.get(idx), idx, false, true));
                }
            }
        }

        // 3. Remaining inactive sites in original user order
        for (int i = 0; i < allSites.size(); i++) {
            if (addedIndices.add(i)) {
                SiteItem s = allSites.get(i);
                boolean alive = s != null && s.getId() != null && aliveSet.contains(s.getId());
                result.add(new IndexedSite(s, i, false, alive));
            }
        }

        return result;
    }

    /**
     * Builds the bilateral opened-sessions-only candidate list for Long-Press Quick-Switch HUD.
     * Includes ONLY tabs currently open in WebTabPoolManager (both saved sites and ephemeral URLs),
     * centered on the active tab with most recent opened tabs alternating immediately Left (-1),
     * Right (+1), Left (-2), Right (+2)...
     */
    @NonNull
    public static List<SiteItem> buildOpenedOnlyBilateralOrder(
            @Nullable List<SiteItem> allSites,
            @Nullable List<SiteItem> ephemeralOpenSites,
            @Nullable String activeTabKey,
            @Nullable List<String> mruAliveTabKeys
    ) {
        Map<String, SiteItem> lookup = new LinkedHashMap<>();
        if (allSites != null) {
            for (SiteItem s : allSites) {
                if (s != null && s.getId() != null) {
                    lookup.put(s.getId(), s);
                }
            }
        }
        if (ephemeralOpenSites != null) {
            for (SiteItem s : ephemeralOpenSites) {
                if (s != null && s.getId() != null && !lookup.containsKey(s.getId())) {
                    lookup.put(s.getId(), s);
                }
            }
        }

        List<SiteItem> prioritized = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        if (activeTabKey != null && lookup.containsKey(activeTabKey) && seen.add(activeTabKey)) {
            prioritized.add(lookup.get(activeTabKey));
        }
        if (mruAliveTabKeys != null) {
            for (String key : mruAliveTabKeys) {
                if (key != null && lookup.containsKey(key) && seen.add(key)) {
                    prioritized.add(lookup.get(key));
                }
            }
        }

        return arrangeBilaterally(prioritized);
    }

    /**
     * Builds the bilateral active-first candidate list across ALL saved sites.
     */
    @NonNull
    public static List<SiteItem> buildBilateralSwitchOrder(
            @Nullable List<SiteItem> allSites,
            @Nullable String activeSiteId,
            @Nullable List<String> mruAliveSiteIds
    ) {
        if (allSites == null || allSites.isEmpty()) {
            return Collections.emptyList();
        }
        List<IndexedSite> sorted = sortForControlCenter(allSites, activeSiteId, mruAliveSiteIds);
        List<SiteItem> prioritized = new ArrayList<>(sorted.size());
        for (IndexedSite item : sorted) {
            prioritized.add(item.site);
        }
        return arrangeBilaterally(prioritized);
    }

    @NonNull
    private static List<SiteItem> arrangeBilaterally(@NonNull List<SiteItem> prioritized) {
        if (prioritized.size() <= 2) {
            return new ArrayList<>(prioritized);
        }
        LinkedList<SiteItem> deque = new LinkedList<>();
        deque.add(prioritized.get(0));
        for (int i = 1; i < prioritized.size(); i++) {
            SiteItem candidate = prioritized.get(i);
            if ((i - 1) % 2 == 0) {
                deque.addFirst(candidate);
            } else {
                deque.addLast(candidate);
            }
        }
        return new ArrayList<>(deque);
    }
}

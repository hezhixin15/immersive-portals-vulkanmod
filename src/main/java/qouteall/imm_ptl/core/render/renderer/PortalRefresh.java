// Part of the unofficial VulkanMod fork of Immersive Portals.
// Licensed under the Apache License, Version 2.0. See LICENSE and NOTICE.
package qouteall.imm_ptl.core.render.renderer;

/** Schedule destination passes, while compositing every visible opening every frame. */
final class PortalRefresh {
    private static final long PRIMARY_INTERVAL = 1_000_000_000L / 240;
    private static final long SMALL_INTERVAL = 1_000_000_000L / 60;

    private PortalRefresh() {}

    static long priority(long age, boolean viewChanged, boolean primary, float screenFraction) {
        long interval = primary || screenFraction > 0.125f ? PRIMARY_INTERVAL : SMALL_INTERVAL;
        return viewChanged || age >= interval ? age : -1;
    }

    static int select(boolean[] live, long[] priorities, int count, int largest, int budget) {
        // Mandatory refreshes (new, invalid or stale images) can exceed the soft budget.
        if (priorities[largest] >= 0) live[largest] = true;
        int selected = 0;
        for (int i = 0; i < count; i++) {
            if (live[i]) selected++;
        }
        while (selected < budget) {
            int oldest = -1;
            for (int i = 0; i < count; i++) {
                if (!live[i] && priorities[i] >= 0
                    && (oldest < 0 || priorities[i] > priorities[oldest])) {
                    oldest = i;
                }
            }
            if (oldest < 0) break;
            live[oldest] = true;
            selected++;
        }
        return selected;
    }
}

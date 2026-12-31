package qouteall.imm_ptl.core.render.renderer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortalRefreshTest {
    @Test
    void rapidRoundTripsDoNotResizeTheSameAttachmentRepeatedly() {
        PortalTargetScale target = new PortalTargetScale();
        target.request(.01f, 0, false);
        assertEquals(.35f, target.scale());
        target.request(.7f, 1, true);
        assertEquals(1f, target.scale());
        for (long now = 2; now < 1_500_000_000L; now += 500_000) {
            target.request(.1f, now, true);
            assertEquals(1f, target.scale());
        }
        target.request(.6f, 1_500_000_000L, true);
        target.request(.01f, 1_700_000_000L, true);
        target.request(.01f, 3_600_000_000L, true);
        assertEquals(1f, target.scale());
        target.request(.01f, 3_700_000_000L, true);
        assertEquals(.35f, target.scale());
        target.request(.25f, 4_000_000_000L, true);
        assertEquals(.5f, target.scale());
    }

    @Test
    void stationaryPrimaryWaitsAtMostOneHighRefreshInterval() {
        assertEquals(-1, PortalRefresh.priority(4_000_000, false, true, .01f));
        assertEquals(4_200_000, PortalRefresh.priority(4_200_000, false, true, .01f));
        assertEquals(4_200_000, PortalRefresh.priority(4_200_000, false, false, .25f));
        assertEquals(-1, PortalRefresh.priority(4_200_000, false, false, .01f));
        assertEquals(17_000_000, PortalRefresh.priority(17_000_000, false, false, .01f));
        assertEquals(1, PortalRefresh.priority(1, true, true, .01f));
        assertEquals(1, PortalRefresh.priority(1, true, false, .01f));
    }

    @Test
    void noPassWhenAllFreshButInvalidAndDueSecondaryStillUpdate() {
        boolean[] live = new boolean[4];
        assertEquals(0, PortalRefresh.select(live, new long[]{-1,-1,-1,-1}, 3, 1, 2));
        live[2] = true;
        assertEquals(2, PortalRefresh.select(live, new long[]{10,-1,-1,-1}, 3, 1, 2));
        assertArrayEquals(new boolean[]{true,false,true,false}, live);
    }

    @Test
    void largestAndOldestRefreshWithoutStarvingInvalidImages() {
        boolean[] live = new boolean[4];
        assertEquals(2, PortalRefresh.select(live, new long[]{20,30,40,50}, 4, 1, 2));
        assertArrayEquals(new boolean[]{false,true,false,true}, live);
        assertEquals(3, PortalRefresh.select(live, new long[4], 4, 0, 2));
        assertArrayEquals(new boolean[]{true,true,false,true}, live);
    }
}

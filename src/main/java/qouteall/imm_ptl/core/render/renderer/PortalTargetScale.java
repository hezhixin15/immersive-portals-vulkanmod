// Part of the unofficial VulkanMod fork of Immersive Portals.
// Licensed under the Apache License, Version 2.0. See LICENSE and NOTICE.
package qouteall.imm_ptl.core.render.renderer;

/** Quantized resolution of a secondary Vulkan render target. */
final class PortalTargetScale {
    private static final float MIN_SCALE = 0.35f;
    private static final long SHRINK_DELAY_NANOS = 2_000_000_000L;
    private float scale = 1;
    private boolean shrinking;
    private long shrinkStart;

    float scale() {
        return scale;
    }

    void cancelShrink() {
        shrinking = false;
    }

    void request(float fraction, long now, boolean allocated) {
        float desired = fraction <= MIN_SCALE * MIN_SCALE ? MIN_SCALE
            : fraction <= 0.25f ? 0.5f : fraction < 0.5f ? 0.75f : 1.0f;
        // At high frame rates a frame-count delay can expire mid-step. Keep larger attachments
        // through a short round trip, but grow immediately when the camera approaches a portal.
        if (allocated && desired < scale) {
            if (!shrinking) {
                shrinkStart = now;
                shrinking = true;
            }
            if (now - shrinkStart < SHRINK_DELAY_NANOS) return;
        }
        scale = desired;
        cancelShrink();
    }
}

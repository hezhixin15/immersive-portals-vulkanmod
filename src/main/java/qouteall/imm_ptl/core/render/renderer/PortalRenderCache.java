// Part of the unofficial VulkanMod fork of Immersive Portals.
// Licensed under the Apache License, Version 2.0. See LICENSE and NOTICE.
package qouteall.imm_ptl.core.render.renderer;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import qouteall.imm_ptl.core.CHelper;
import qouteall.imm_ptl.core.compat.RenderBackendCompat;
import qouteall.imm_ptl.core.portal.Mirror;
import qouteall.imm_ptl.core.portal.Portal;
import qouteall.imm_ptl.core.render.GuiPortalRendering;
import qouteall.imm_ptl.core.render.SecondaryFrameBuffer;
import qouteall.q_misc_util.Helper;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * One off-screen image per portal, so a frame can render a few portals live and paste the rest
 * from their previous image. A cached image is only a short-lived placeholder, made for the camera
 * pose of the frame it was rendered in, and is refreshed after {@link #MAX_AGE_NANOS} at the latest.
 */
public class PortalRenderCache {
    
    /**
     * Soft budget for normal refreshes. Invalid images must always be rendered.
     */
    public static final int LIVE_BUDGET = 2;
    
    private static final int MAX_SLOTS = PortalProjection.MAX_PORTALS;

    /*
     * A portal image is sampled only inside the portal opening.  Allocating every cache slot at
     * the window resolution made four 1080p slots consume roughly the same colour/depth memory as
     * four extra frames. Secondary slots can use smaller targets for small openings.
     * Slot zero always stays at full resolution for the shared rendering path.
     */
    private static final int TARGET_ALIGNMENT = 8;
    
    private static final long MAX_AGE_NANOS = 100_000_000L;

    private static final int STATS_SAMPLES = 200;
    private static final boolean LOG_STATS = Boolean.getBoolean("imm_ptl.cacheStats");
    
    // cross-portal view and GUI portal view render a world that is not the one this cache belongs
    // to, with its own camera; they keep using the old single-target behaviour
    private static boolean customViewActive = false;
    
    public static void beginCustomView() {
        customViewActive = true;
    }
    
    public static void endCustomView() {
        customViewActive = false;
    }
    
    public static final class Plan {
        public Portal portal;
        public RenderTarget target;
        public boolean live;
        
        private Slot slot;
        private int stateHash;
        private boolean customView;
        
        private Plan() {}

        private void set(
            Portal portal, RenderTarget target, boolean live,
            Slot slot, int stateHash, boolean customView
        ) {
            this.portal = portal;
            this.target = target;
            this.live = live;
            this.slot = slot;
            this.stateHash = stateHash;
            this.customView = customView;
        }
    }
    
    private static final class Slot {
        final int index;
        final SecondaryFrameBuffer framebuffer = new SecondaryFrameBuffer();
        WeakReference<Portal> portalRef;
        int stateHash;
        boolean hasImage;
        long lastLiveNanos;
        long lastView;
        int lastSeenFrame;
        final PortalTargetScale target = new PortalTargetScale();
        
        Slot(int index) {
            this.index = index;
        }
    }
    
    private final Slot[] slots = new Slot[MAX_SLOTS];
    private int slotCount = 1;
    private int preparedWidth;
    private int preparedHeight;
    private int frameSerial;
    private boolean enabled;
    
    private int statsSamples;
    private long statsVisible;
    private long statsSkipped;
    private long statsLive;
    private long statsCached;

    // The cached path is bounded. Overflow views use the shared full-size target.
    private final float[] areaScratch = new float[MAX_SLOTS];
    private final Slot[] assignedScratch = new Slot[MAX_SLOTS];
    private final boolean[] takenScratch = new boolean[MAX_SLOTS];
    private final int[] byAreaScratch = new int[MAX_SLOTS];
    private final boolean[] liveScratch = new boolean[MAX_SLOTS];
    private final int[] hashScratch = new int[MAX_SLOTS];
    private final Matrix4f mvpScratch = new Matrix4f();
    private final Matrix4f lastMvp = new Matrix4f();
    private Vec3 lastCamera;
    private long viewSerial;
    private long planTime;
    private final PortalProjection projection = new PortalProjection();
    private final long[] ageScratch = new long[MAX_SLOTS];
    private final double[] boundsScratch = new double[MAX_SLOTS * 6];
    private final ArrayList<Plan> planScratch = new ArrayList<>(MAX_SLOTS);
    private final ArrayList<Plan> planOutput = new ArrayList<>(MAX_SLOTS);
    
    public PortalRenderCache() {
        if (RenderBackendCompat.IS_NON_GL_RENDERER && !org.joml.Options.USE_MATH_FMA) {
            RustPortalMath.preload();
        }
        for (int i = 0; i < MAX_SLOTS; i++) {
            slots[i] = new Slot(i);
            planScratch.add(new Plan());
        }
    }
    
    /**
     * Called once per outer frame, before the world is rendered, so that creating or resizing the
     * targets never happens in the middle of a render pass.
     */
    public void prepare() {
        if (GuiPortalRendering.isRendering()) {
            return;
        }
        
        frameSerial++;
        enabled = RenderBackendCompat.IS_NON_GL_RENDERER;
        
        RenderTarget mainFrameBuffer = Minecraft.getInstance().getMainRenderTarget();
        if (mainFrameBuffer == null || mainFrameBuffer.viewWidth <= 0 || mainFrameBuffer.viewHeight <= 0) {
            preparedWidth = preparedHeight = 0;
            return;
        }
        int width = mainFrameBuffer.viewWidth;
        int height = mainFrameBuffer.viewHeight;
        
        if (width != preparedWidth || height != preparedHeight) {
            boolean resized = preparedWidth > 0;
            preparedWidth = width;
            preparedHeight = height;
            for (Slot slot : slots) {
                slot.hasImage = false;
                slot.stateHash = 0;
                slot.target.cancelShrink();
            }
            Helper.log("[IP-VK-CACHE] portal targets "
                + (resized ? "resized to " : "sized ") + width + "x" + height);
        }
        
        // Allocation changes the bound framebuffer. Apply last frame's size requests here,
        // before drawing any world geometry. Slot zero also serves custom and overflow views.
        boolean changed = false;
        try {
            for (int i = 0; i < slotCount; i++) {
                Slot slot = slots[i];
                float scale = i == 0 ? 1.0f : slot.target.scale();
                int w = alignTargetSize(Math.round(width * scale), width);
                int h = alignTargetSize(Math.round(height * scale), height);
                RenderTarget target = slot.framebuffer.fb;
                if (target == null || target.viewWidth != w || target.viewHeight != h) {
                    slot.hasImage = false;
                    changed = true;
                    slot.framebuffer.prepare(w, h);
                }
            }
        }
        finally {
            if (changed) {
                mainFrameBuffer.bindWrite(true);
            }
        }
    }
    
    public List<Plan> plan(List<Portal> portals, Matrix4f modelView) {
        if (portals.isEmpty() || preparedWidth <= 0 || preparedHeight <= 0) {
            return List.of();
        }
        
        if (customViewActive || GuiPortalRendering.isRendering()) {
            return planCustomView(portals);
        }
        
        if (!enabled) {
            return planAllLive(portals, slots[0], 0);
        }
        
        return planCached(portals, modelView);
    }
    
    private List<Plan> planCached(List<Portal> portals, Matrix4f modelView) {
        Vec3 cameraPos = CHelper.getCurrentCameraPos();
        List<Portal> renderPortals = portals.size() <= MAX_SLOTS
            ? PortalOcclusionCuller.cull(portals, cameraPos)
            : portals;
        int skipped = portals.size() - renderPortals.size();
        int visible = renderPortals.size();
        if (visible == 0) {
            return List.of();
        }
        if (visible > MAX_SLOTS) {
            // the pool cannot hold every portal, so there is no image to paste: play safe and use
            // the pre-cache single-target path for this frame
            invalidateSlot(slots[0]);
            return planAllLive(renderPortals, slots[0], skipped);
        }
        
        slotCount = Math.max(slotCount, visible);
        int width = preparedWidth;
        int height = preparedHeight;
        
        Matrix4f mvp = mvpScratch.set(RenderSystem.getProjectionMatrix()).mul(modelView);
        if (!cameraPos.equals(lastCamera) || !mvp.equals(lastMvp)) {
            lastCamera = cameraPos;
            lastMvp.set(mvp);
            viewSerial++;
        }
        // Measure from pass start, so the cost of drawing does not throttle a slow client.
        long now = planTime = System.nanoTime();
        if (visible == 1) {
            // The only opening always gets the full-size attachment, even when it previously
            // occupied a small secondary slot. It needs no projection, sorting or arbitration.
            Portal portal = renderPortals.get(0);
            Slot slot = slots[0];
            if (slotPortal(slot) != portal) {
                for (int i = 1; i < slotCount; i++) {
                    if (slotPortal(slots[i]) == portal) invalidateSlot(slots[i]);
                }
                slot.portalRef = new WeakReference<>(portal);
                slot.hasImage = false;
            }
            int hash = computeStateHash(portal);
            boolean live = needsRefresh(slot, hash, now)
                || PortalRefresh.priority(now - slot.lastLiveNanos, slot.lastView != viewSerial, true, 1) >= 0;
            slot.lastSeenFrame = frameSerial;
            Plan plan = planScratch.get(0);
            plan.set(portal, slot.framebuffer.fb, live, slot, hash, false);
            planOutput.clear();
            planOutput.add(plan);
            recordStats(portals.size(), skipped, live ? 1 : 0, live ? 0 : 1);
            return planOutput;
        }
        computeScreenAreas(renderPortals, mvp, width, height, cameraPos, visible);
        
        Slot[] assigned = assignedScratch;
        boolean[] taken = takenScratch;
        for (int i = 0; i < slotCount; i++) {
            taken[i] = false;
        }
        
        for (int i = 0; i < visible; i++) {
            assigned[i] = null;
            Portal portal = renderPortals.get(i);
            for (int s = 0; s < slotCount; s++) {
                if (taken[s]) {
                    continue;
                }
                if (slotPortal(slots[s]) == portal) {
                    assigned[i] = slots[s];
                    taken[s] = true;
                    break;
                }
            }
        }
        
        int[] byArea = byAreaScratch;
        for (int i = 0; i < visible; i++) {
            byArea[i] = i;
        }
        sortByAreaDescending(byArea, visible, areaScratch);
        
        for (int rank = 0; rank < visible; rank++) {
            int index = byArea[rank];
            if (assigned[index] != null) {
                continue;
            }
            int slotIndex = findAssignableSlot(taken, renderPortals);
            if (slotIndex < 0) {
                invalidateSlot(slots[0]);
                return planAllLive(renderPortals, slots[0], skipped);
            }
            Slot slot = slots[slotIndex];
            assigned[index] = slot;
            taken[slotIndex] = true;
            slot.portalRef = new WeakReference<>(renderPortals.get(index));
            slot.hasImage = false;
            slot.stateHash = 0;
            slot.target.cancelShrink();
            slot.lastSeenFrame = frameSerial;
        }
        
        long fullScreenArea = (long) width * height;
        boolean[] live = liveScratch;
        int[] hashes = hashScratch;
        boolean needsTarget = false;
        
        for (int i = 0; i < visible; i++) {
            Slot slot = assigned[i];
            float fraction = areaScratch[i] / fullScreenArea;
            if (slot.index != 0) {
                slot.target.request(fraction, now, slot.framebuffer.fb != null);
            }
            needsTarget |= slot.framebuffer.fb == null;
            hashes[i] = computeStateHash(renderPortals.get(i));
            long age = now - slot.lastLiveNanos;
            boolean moved = slot.lastView != viewSerial;
            live[i] = needsRefresh(slot, hashes[i], now) || (moved && fraction >= 0.5f);
            slot.lastSeenFrame = frameSerial;
            ageScratch[i] = PortalRefresh.priority(
                age, moved, i == byArea[0], fraction
            );
        }

        if (needsTarget) {
            // A newly visible portal needs a slot. Draw it immediately using the full-size
            // shared target until prepare() can allocate the additional attachments.
            invalidateSlot(slots[0]);
            return planAllLive(renderPortals, slots[0], skipped);
        }
        
        int liveCount = PortalRefresh.select(live, ageScratch, visible, byArea[0], LIVE_BUDGET);

        // Do not retain a strong reference to a portal (and its world) between frames.
        List<Plan> plans = planOutput;
        plans.clear();
        int cachedCount = 0;
        for (int i = 0; i < visible; i++) {
            Plan plan = getPlanScratch(i);
            plan.set(
                renderPortals.get(i), assigned[i].framebuffer.fb, live[i],
                assigned[i], hashes[i], false
            );
            plans.add(plan);
            if (!live[i]) {
                cachedCount++;
            }
        }
        
        recordStats(portals.size(), skipped, liveCount, cachedCount);
        return plans;
    }
    
    private boolean needsRefresh(Slot slot, int hash, long now) {
        return !slot.hasImage || slot.stateHash != hash || slot.lastSeenFrame != frameSerial - 1
            || now - slot.lastLiveNanos >= MAX_AGE_NANOS;
    }

    private List<Plan> planAllLive(List<Portal> portals, Slot slot, int skipped) {
        if (slot.framebuffer.fb == null) {
            return List.of();
        }
        List<Plan> plans = planOutput;
        plans.clear();
        for (Portal portal : portals) {
            Plan plan = getPlanScratch(plans.size());
            plan.set(portal, slot.framebuffer.fb, true, null, 0, false);
            plans.add(plan);
        }
        recordStats(portals.size() + skipped, skipped, portals.size(), 0);
        return plans;
    }
    
    private List<Plan> planCustomView(List<Portal> portals) {
        Slot slot = slots[0];
        if (slot.framebuffer.fb == null) {
            return List.of();
        }
        // the custom view overwrites this texture, so its portal image is gone
        invalidateSlot(slot);
        List<Plan> plans = planOutput;
        plans.clear();
        for (Portal portal : portals) {
            Plan plan = getPlanScratch(plans.size());
            plan.set(portal, slot.framebuffer.fb, true, null, 0, true);
            plans.add(plan);
        }
        return plans;
    }

    private Plan getPlanScratch(int index) {
        return index < MAX_SLOTS ? planScratch.get(index) : new Plan();
    }

    void releasePlans() {
        for (int i = 0; i < planOutput.size(); i++) {
            planOutput.get(i).set(null, null, false, null, 0, false);
        }
        planOutput.clear();
    }
    
    public void markRendered(Plan plan) {
        if (plan.customView || plan.slot == null) {
            return;
        }
        plan.slot.hasImage = true;
        plan.slot.stateHash = plan.stateHash;
        plan.slot.lastLiveNanos = planTime;
        plan.slot.lastView = viewSerial;
        plan.slot.lastSeenFrame = frameSerial;
    }
    
    private static Portal slotPortal(Slot slot) {
        return slot.portalRef == null ? null : slot.portalRef.get();
    }
    
    private void invalidateSlot(Slot slot) {
        slot.portalRef = null;
        slot.hasImage = false;
        slot.stateHash = 0;
    }
    
    private int findAssignableSlot(boolean[] taken, List<Portal> visiblePortals) {
        int free = -1;
        int evict = -1;
        int evictSeenFrame = Integer.MAX_VALUE;
        
        for (int s = 0; s < slotCount; s++) {
            if (taken[s]) {
                continue;
            }
            Portal slotPortal = slotPortal(slots[s]);
            if (slotPortal == null) {
                if (free < 0) {
                    free = s;
                }
            }
            else if (!containsIdentity(visiblePortals, slotPortal)
                && slots[s].lastSeenFrame < evictSeenFrame
            ) {
                evictSeenFrame = slots[s].lastSeenFrame;
                evict = s;
            }
        }
        
        return free >= 0 ? free : evict;
    }
    
    private static boolean containsIdentity(List<Portal> portals, Portal portal) {
        for (Portal candidate : portals) {
            if (candidate == portal) {
                return true;
            }
        }
        return false;
    }
    
    private static int computeStateHash(Portal portal) {
        int hash = 1;
        hash = 31 * hash + hashObject(portal.getDestDim());
        hash = 31 * hash + hashObject(portal.getOriginPos());
        hash = 31 * hash + hashObject(portal.getDestPos());
        hash = 31 * hash + Double.hashCode(portal.getScale());
        hash = 31 * hash + Double.hashCode(portal.getWidth());
        hash = 31 * hash + Double.hashCode(portal.getHeight());
        hash = 31 * hash + hashObject(portal.getRotation());
        // getOrientationRotation() reconstructs a DQuaternion on every call. The two axis vectors
        // are the authoritative orientation state and are already stored by the portal.
        hash = 31 * hash + hashObject(portal.getAxisW());
        hash = 31 * hash + hashObject(portal.getAxisH());
        hash = 31 * hash + (portal.isFuseView() ? 1 : 0);
        return 31 * hash + (portal instanceof Mirror ? 1 : 0);
    }

    private static int hashObject(Object value) {
        return value == null ? 0 : value.hashCode();
    }

    private static void sortByAreaDescending(int[] indices, int length, float[] areas) {
        // At most four entries are sorted. Insertion sort avoids Integer[] boxing and a comparator
        // allocation on the hot path.
        for (int i = 1; i < length; i++) {
            int value = indices[i];
            float valueArea = areas[value];
            int j = i - 1;
            while (j >= 0 && areas[indices[j]] < valueArea) {
                indices[j + 1] = indices[j];
                j--;
            }
            indices[j + 1] = value;
        }
    }

    private static int alignTargetSize(int value, int maximum) {
        int aligned = (value + TARGET_ALIGNMENT - 1) / TARGET_ALIGNMENT * TARGET_ALIGNMENT;
        return Math.min(maximum, Math.max(TARGET_ALIGNMENT, aligned));
    }

    private void computeScreenAreas(
        List<Portal> portals, Matrix4f mvp, int width, int height, Vec3 cameraPos, int count
    ) {
        for (int i = 0; i < count; i++) {
            AABB box = portals.get(i).getThinBoundingBox();
            int offset = i * 6;
            boundsScratch[offset] = box.minX;
            boundsScratch[offset + 1] = box.minY;
            boundsScratch[offset + 2] = box.minZ;
            boundsScratch[offset + 3] = box.maxX;
            boundsScratch[offset + 4] = box.maxY;
            boundsScratch[offset + 5] = box.maxZ;
        }
        projection.compute(mvp, boundsScratch, count, cameraPos.x, cameraPos.y, cameraPos.z,
            width, height, areaScratch);
    }

    private void recordStats(int requested, int skipped, int live, int cached) {
        if (!LOG_STATS || !enabled) {
            return;
        }
        statsSamples++;
        statsVisible += requested;
        statsSkipped += skipped;
        statsLive += live;
        statsCached += cached;
        
        if (statsSamples >= STATS_SAMPLES) {
            Helper.log(String.format(
                "[IP-VK-CACHE] samples=%d avgVisible=%.2f avgSkipped=%.2f avgLive=%.2f"
                    + " avgCached=%.2f slots=%d",
                statsSamples,
                statsVisible / (double) statsSamples,
                statsSkipped / (double) statsSamples,
                statsLive / (double) statsSamples,
                statsCached / (double) statsSamples,
                slotCount
            ));
            statsSamples = 0;
            statsVisible = 0;
            statsSkipped = 0;
            statsLive = 0;
            statsCached = 0;
        }
    }
}

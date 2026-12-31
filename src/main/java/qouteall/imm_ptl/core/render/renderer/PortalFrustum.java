// Part of the unofficial VulkanMod fork of Immersive Portals.
// Licensed under the Apache License, Version 2.0. See LICENSE and NOTICE.
package qouteall.imm_ptl.core.render.renderer;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

/** The four screen edges, in the same camera-relative space as the compositing shader. */
final class PortalFrustum {
    private static final int SIDES = FrustumIntersection.PLANE_MASK_NX | FrustumIntersection.PLANE_MASK_PX
        | FrustumIntersection.PLANE_MASK_NY | FrustumIntersection.PLANE_MASK_PY;
    // Include the 0.01 block mirror offset and leave a margin for rounding at a screen edge.
    private static final double MARGIN = 0.02;
    private final Matrix4f combined = new Matrix4f();
    private final FrustumIntersection planes = new FrustumIntersection();

    void prepare(Matrix4f projection, Matrix4f modelView) {
        planes.set(combined.set(projection).mul(modelView), false);
    }

    boolean visible(AABB box, Vec3 camera) {
        // Never reject against the near plane. A portal being crossed may straddle it.
        return planes.intersectAab(
            (float) (box.minX - camera.x - MARGIN), (float) (box.minY - camera.y - MARGIN),
            (float) (box.minZ - camera.z - MARGIN), (float) (box.maxX - camera.x + MARGIN),
            (float) (box.maxY - camera.y + MARGIN), (float) (box.maxZ - camera.z + MARGIN), SIDES
        ) < 0;
    }
}

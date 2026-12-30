// Part of the unofficial VulkanMod fork of Immersive Portals.
// Licensed under the Apache License, Version 2.0. See LICENSE and NOTICE.
package qouteall.imm_ptl.core.render.renderer;

import org.joml.Matrix4f;
import org.joml.Options;
import org.joml.Vector4f;

/** Screen bounds of at most four portals. All scratch storage belongs to one renderer. */
final class PortalProjection {
    static final int MAX_PORTALS = 4;
    private final Vector4f pointScratch = new Vector4f();
    private final float[] matrixScratch = new float[16];

    // JNI costs more than two JOML projections. Single portals bypass projection altogether.
    boolean compute(Matrix4f mvp, double[] bounds, int count, double cx, double cy, double cz,
                    int width, int height, float[] areas) {
        if (count >= 3 && !Options.USE_MATH_FMA && RustPortalMath.isAvailable()
            && RustPortalMath.computeAreas(mvp.get(matrixScratch), bounds, count,
                cx, cy, cz, width, height, areas)
            && valid(areas, count, (float) width * height)) {
            return true;
        }
        for (int i = 0; i < count; i++) {
            int j = i * 6;
            areas[i] = project(bounds[j], bounds[j + 1], bounds[j + 2],
                bounds[j + 3], bounds[j + 4], bounds[j + 5], mvp, width, height, cx, cy, cz);
        }
        return false;
    }

    private static boolean valid(float[] areas, int count, float maximum) {
        for (int i = 0; i < count; i++) {
            if (!Float.isFinite(areas[i]) || areas[i] < 0 || areas[i] > maximum) {
                return false;
            }
        }
        return true;
    }

    private float project(
        double minBoxX, double minBoxY, double minBoxZ,
        double maxBoxX, double maxBoxY, double maxBoxZ,
        Matrix4f mvp, int width, int height, double cx, double cy, double cz
    ) {
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;

        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? minBoxX : maxBoxX;
            double y = (corner & 2) == 0 ? minBoxY : maxBoxY;
            double z = (corner & 4) == 0 ? minBoxZ : maxBoxZ;

            pointScratch.set(
                (float) (x - cx),
                (float) (y - cy),
                (float) (z - cz),
                1.0f
            );
            mvp.transform(pointScratch);

            if (pointScratch.w <= 1.0e-4f) {
                // behind the near plane: the portal can cover any part of the screen
                return (float) width * height;
            }

            float screenX = (pointScratch.x / pointScratch.w * 0.5f + 0.5f) * width;
            float screenY = (pointScratch.y / pointScratch.w * 0.5f + 0.5f) * height;
            minX = Math.min(minX, screenX);
            minY = Math.min(minY, screenY);
            maxX = Math.max(maxX, screenX);
            maxY = Math.max(maxY, screenY);
        }

        minX = Math.max(minX, 0);
        minY = Math.max(minY, 0);
        maxX = Math.min(maxX, width);
        maxY = Math.min(maxY, height);

        if (maxX <= minX || maxY <= minY) {
            return 0;
        }
        return (maxX - minX) * (maxY - minY);
    }
}

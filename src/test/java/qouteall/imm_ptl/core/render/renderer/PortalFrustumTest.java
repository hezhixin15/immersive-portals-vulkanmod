package qouteall.imm_ptl.core.render.renderer;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortalFrustumTest {
    private final PortalFrustum frustum = new PortalFrustum();
    private final Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(90), 1, .1f, 256);

    @Test
    void sideDoorsDisappearOnlyWhenCompletelyOffScreen() {
        Vec3 camera = new Vec3(10_000_000, 70, 10);
        frustum.prepare(projection, new Matrix4f());
        AABB side = new AABB(2.35, -1.8, -1.501, 5.65, 1.8, -1.499).move(camera);
        assertFalse(frustum.visible(side, camera));
        assertTrue(frustum.visible(side.move(-1, 0, 0), camera));
        assertTrue(frustum.visible(side.move(0, 0, -8.5), camera));
        assertFalse(frustum.visible(side.move(-4, 0, 4), camera));
        frustum.prepare(projection, new Matrix4f().rotationY((float) Math.PI));
        assertTrue(frustum.visible(side.move(-4, 0, 4), camera));
    }

    @Test
    void keepCrossingsAndBorderlineCases() {
        frustum.prepare(projection, new Matrix4f());
        assertTrue(frustum.visible(new AABB(-1,-1,-.01,1,1,.01), Vec3.ZERO));
        assertTrue(frustum.visible(new AABB(-1,-1,-.02,1,1,-.01), Vec3.ZERO));
        assertTrue(frustum.visible(new AABB(1.01,-1,-1,3,1,-1), Vec3.ZERO));
        assertFalse(frustum.visible(new AABB(-1,2,-1,1,5,-1), Vec3.ZERO));
    }
}

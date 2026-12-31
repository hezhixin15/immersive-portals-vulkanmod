// Modified for the unofficial VulkanMod fork of Immersive Portals (see NOTICE).
package qouteall.imm_ptl.core.render.renderer;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import qouteall.imm_ptl.core.CHelper;
import qouteall.imm_ptl.core.ClientWorldLoader;
import qouteall.imm_ptl.core.IPCGlobal;
import qouteall.imm_ptl.core.IPGlobal;
import qouteall.imm_ptl.core.compat.IPModInfoChecking;
import qouteall.imm_ptl.core.compat.RenderBackendCompat;
import qouteall.imm_ptl.core.compat.iris_compatibility.ExperimentalIrisPortalRenderer;
import qouteall.imm_ptl.core.compat.iris_compatibility.IrisCompatibilityPortalRenderer;
import qouteall.imm_ptl.core.compat.iris_compatibility.IrisInterface;
import qouteall.imm_ptl.core.compat.iris_compatibility.IrisPortalRenderer;
import qouteall.imm_ptl.core.compat.vulkanmod_compatibility.VulkanTerrainBridge;
import qouteall.imm_ptl.core.portal.Mirror;
import qouteall.imm_ptl.core.portal.Portal;
import qouteall.imm_ptl.core.portal.global_portals.GlobalPortalStorage;
import qouteall.imm_ptl.core.render.MyGameRenderer;
import qouteall.imm_ptl.core.render.MyRenderHelper;
import qouteall.imm_ptl.core.render.TransformationManager;
import qouteall.imm_ptl.core.render.context_management.PortalRendering;
import qouteall.imm_ptl.core.render.context_management.RenderStates;
import qouteall.imm_ptl.core.render.context_management.WorldRenderInfo;
import qouteall.q_misc_util.Helper;

import java.util.List;
import java.util.function.Predicate;

public abstract class PortalRenderer {
    
    /**
     * An event for filtering whether a portal should render.
     * All listeners' results are ANDed.
     */
    public static final Event<Predicate<Portal>> PORTAL_RENDERING_PREDICATE =
        EventFactory.createArrayBacked(
            Predicate.class,
            (listeners) -> (portal) -> {
                for (Predicate<Portal> listener : listeners) {
                    if (!listener.test(portal)) {
                        return false;
                    }
                }
                return true;
            }
        );
    
    public static final Minecraft client = Minecraft.getInstance();
    private final PortalFrustum portalFrustum = new PortalFrustum();
    
    public abstract void onBeforeTranslucentRendering(Matrix4f modelView);
    
    public abstract void onAfterTranslucentRendering(Matrix4f modelView);
    
    // will be called when rendering portal
    public abstract void onHandRenderingEnded();
    
    // will be called when rendering portal
    public void onBeforeHandRendering(Matrix4f modelView) {}
    
    // this will NOT be called when rendering portal
    public abstract void prepareRendering();
    
    // this will NOT be called when rendering portal
    public abstract void finishRendering();
    
    // this will be called when rendering portal entities
    public abstract void renderPortalInEntityRenderer(Portal portal);
    
    // return true to skip framebuffer clear
    // this will also be called in outer world rendering
    public abstract boolean replaceFrameBufferClearing();
    
    protected List<Portal> getPortalsToRender(Matrix4f modelView) {
        ClientLevel world = client.level;
        assert world != null;
        ObjectArrayList<Portal> renderables = new ObjectArrayList<>();
        renderables.addAll(GlobalPortalStorage.getGlobalPortals(world));
        for (var entity : world.entitiesForRendering()) {
            if (entity instanceof Portal portal) renderables.add(portal);
        }
        if (renderables.isEmpty()) return renderables;

        Frustum frustum = null;
        // VulkanMod 0.6.7 cancels vanilla calculateFrustum and fills its own terrain frustum.
        // Vanilla isVisible() then tests uninitialised planes and accepts off-screen portals.
        Vec3 screenCamera = null;
        if (IPCGlobal.earlyFrustumCullingPortal && RenderBackendCompat.IS_NON_GL_RENDERER) {
            if (!TransformationManager.isIsometricView) {
                portalFrustum.prepare(RenderSystem.getProjectionMatrix(), modelView);
                screenCamera = CHelper.getCurrentCameraPos();
            }
        }
        else if (IPCGlobal.earlyFrustumCullingPortal) {
            frustum = new Frustum(
                modelView,
                RenderSystem.getProjectionMatrix()
            );
            
            Vec3 frustumCameraPos = client.gameRenderer.getMainCamera().getPosition();
            frustum.prepare(frustumCameraPos.x, frustumCameraPos.y, frustumCameraPos.z);
        }

        Vec3 cameraPos = TransformationManager.getIsometricAdjustedCameraPos();
        boolean renderingPortal = PortalRendering.isRendering();
        Portal outerPortal = renderingPortal ? PortalRendering.getRenderingPortal() : null;
        double renderRange = getRenderRange();
        Predicate<Portal> renderingPredicate = PORTAL_RENDERING_PREDICATE.invoker();
        int kept = 0;
        for (int i = 0; i < renderables.size(); i++) {
            Portal portal = renderables.get(i);
            if (!shouldSkipRenderingPortal(portal, frustum, cameraPos, renderingPortal,
                outerPortal, renderRange, renderingPredicate)
                && (screenCamera == null || portal.getIsGlobal()
                    || portalFrustum.visible(portal.getThinBoundingBox(), screenCamera))) {
                renderables.set(kept++, portal);
            }
        }
        if (kept < renderables.size()) renderables.removeElements(kept, renderables.size());
        if (kept < 2) return renderables;

        Vec3 sortCameraPos = CHelper.getCurrentCameraPos();
        renderables.sort((a, b) -> Double.compare(
            a.getDistanceToNearestPointInPortal(sortCameraPos),
            b.getDistanceToNearestPointInPortal(sortCameraPos)
        ));
        return renderables;
    }
    
    private static boolean shouldSkipRenderingPortal(
        Portal portal,
        Frustum frustum,
        Vec3 cameraPos,
        boolean renderingPortal,
        Portal outerPortal,
        double renderRange,
        Predicate<Portal> renderingPredicate
    ) {
        if (!portal.isPortalValid()) {
            return true;
        }
        
        // if max portal layer is 0, the invisible portals will be force rendered
        if (!portal.isVisible() && IPGlobal.maxPortalLayer != 0) {
            return true;
        }
        
        if (RenderStates.getRenderedPortalNum() >= IPGlobal.portalRenderLimit) {
            return true;
        }
        
        if (!portal.isRoughlyVisibleTo(cameraPos)) {
            return true;
        }
        
        if (renderingPortal) {
            if (outerPortal.cannotRenderInMe(portal)) {
                return true;
            }
        }
        
        double distance = portal.getDistanceToNearestPointInPortal(cameraPos);
        if (distance > renderRange) {
            return true;
        }
        
        if (frustum != null) {
            // frustum culling does not work when portal is very close
            if (distance > 0.1) {
                if (!frustum.isVisible(portal.getThinBoundingBox())) {
                    return true;
                }
            }
        }
        
        if (PortalRendering.isInvalidRecursionRendering(portal)) {
            return true;
        }
        
        if (!renderingPredicate.test(portal)) {
            return true;
        }
        
        return false;
    }
    
    public static double getRenderRange() {
        double range = client.options.getEffectiveRenderDistance() * 16;
        if (RenderStates.isLaggy || IPGlobal.reducedPortalRendering) {
            range = 16;
        }
        if (PortalRendering.getPortalLayer() > 1) {
            //do not render deep layers of mirror when far away
            range /= (PortalRendering.getPortalLayer());
        }
        if (PortalRendering.getPortalLayer() >= 1) {
            double outerPortalScale = PortalRendering.getRenderingPortal().getScale();
            if (outerPortalScale > 2) {
                range *= outerPortalScale;
                range = Math.min(range, 32 * 16);
            }
        }
        return range;
    }
    
    protected final void renderPortalContent(
        Portal portal
    ) {
        if (PortalRendering.getPortalLayer() > PortalRendering.getMaxPortalLayer()) {
            return;
        }
        
        ClientLevel newWorld = ClientWorldLoader.getWorld(portal.getDestDim());
        
        PortalRendering.onBeginPortalWorldRendering();
        
        int renderDistance = getPortalRenderDistance(portal);
        
        invokeWorldRendering(
            new WorldRenderInfo.Builder()
                .setWorld(newWorld)
                .setCameraPos(PortalRendering.getRenderingCameraPos())
                .setCameraTransformation(portal.getAdditionalCameraTransformation())
                .setOverwriteCameraTransformation(false)
                .setDescription(portal.getDiscriminator())
                .setRenderDistance(renderDistance)
                .setDoRenderHand(false)
                .setEnableViewBobbing(true)
                .setDoRenderSky(!portal.isFuseView())
                .build()
        );
        
        PortalRendering.onEndPortalWorldRendering();
        
        GlStateManager._enableDepthTest();
        
        MyRenderHelper.restoreViewPort();
        
        
    }
    
    private static int getPortalRenderDistance(Portal portal) {
        int mcRenderDistance = client.options.getEffectiveRenderDistance();
        
        if (portal.getScale() > 2) {
            double radiusBlocks = portal.getDestAreaRadiusEstimation() * 1.4;
            
            radiusBlocks = Math.min(radiusBlocks, 32 * 16);
            
            return Math.max((int) (radiusBlocks / 16), mcRenderDistance);
        }
        if (IPGlobal.reducedPortalRendering) {
            return mcRenderDistance / 3;
        }
        return mcRenderDistance;
    }
    
    public void invokeWorldRendering(
        WorldRenderInfo worldRenderInfo
    ) {
        MyGameRenderer.renderWorldNew(
            worldRenderInfo,
            Runnable::run
        );
    }
    
    @Nullable
    public static Matrix4f getPortalTransformation(Portal portal) {
        Matrix4f rot = getPortalRotationMatrix(portal);
        
        Matrix4f mirror = portal instanceof Mirror ?
            TransformationManager.getMirrorTransformation(portal.getNormal()) : null;
        
        Matrix4f scale = getPortalScaleMatrix(portal);
        
        return combineNullable(rot, combineNullable(mirror, scale));
    }
    
    @Nullable
    public static Matrix4f getPortalRotationMatrix(Portal portal) {
        if (portal.getRotation() == null) {
            return null;
        }
        
        Quaternionf rot = portal.getRotation().toMcQuaternion();
        rot.conjugate();
        return rot.get(new Matrix4f());
    }
    
    @Nullable
    public static Matrix4f combineNullable(@Nullable Matrix4f a, @Nullable Matrix4f b) {
        return Helper.combineNullable(a, b, (m1, m2) -> {
            m1.mul(m2);
            return m1;
        });
    }
    
    @Nullable
    public static Matrix4f getPortalScaleMatrix(Portal portal) {
        // if it's not a fuseView portal
        // whether to apply scale transformation to camera does not change triangle position
        // to avoid abrupt fog change, do not apply for non-fuse-view portal
        // for fuse-view portal, the depth value should be correct so the scale should be applied
        if (shouldApplyScaleToModelView(portal)) {
            float v = (float) (1.0 / portal.getScale());
            return new Matrix4f().scale(v, v, v);
        }
        return null;
    }
    
    public static boolean shouldApplyScaleToModelView(Portal portal) {
        return portal.hasScaling() && portal.isFuseView();
    }
    
    public void onBeginIrisTranslucentRendering(Matrix4f modelView) {}
    
    private static boolean fabulousWarned = false;
    
    public static void switchToCorrectRenderer() {
        if (PortalRendering.isRendering()) {
            //do not switch when rendering
            return;
        }
        
        if (Minecraft.getInstance().options.graphicsMode().get() == GraphicsStatus.FABULOUS) {
            if (!fabulousWarned) {
                fabulousWarned = true;
                CHelper.printChat(Component.translatable("imm_ptl.fabulous_warning"));
            }
        }
        
        IPModInfoChecking.checkShaderpack();
        
        if (RenderBackendCompat.IS_NON_GL_RENDERER) {
            // There is no stencil buffer to mask a portal with on this backend, so the content of
            // the world behind a portal is drawn into a second framebuffer and composited. That
            // only works once the terrain bridge resolved VulkanMod's internals; without it the
            // other dimension cannot be drawn at all and rendering it would corrupt this one.
            if (IPGlobal.renderMode == IPGlobal.RenderMode.none) {
                switchRenderer(IPCGlobal.rendererDummy);
            }
            else if (VulkanTerrainBridge.isReady()) {
                switchRenderer(IPCGlobal.rendererUsingFrameBuffer);
            }
            else {
                switchRenderer(IPCGlobal.rendererDummy);
            }
            return;
        }
        
        if (IrisInterface.invoker.isIrisPresent()) {
            if (IrisInterface.invoker.isShaders()) {
                if (IPCGlobal.experimentalIrisPortalRenderer) {
                    switchRenderer(ExperimentalIrisPortalRenderer.instance);
                    return;
                }
                
                switch (IPGlobal.renderMode) {
                    case normal -> switchRenderer(IrisPortalRenderer.instance);
                    case compatibility -> switchRenderer(IrisCompatibilityPortalRenderer.instance);
                    case debug -> switchRenderer(IrisCompatibilityPortalRenderer.debugModeInstance);
                    case none -> switchRenderer(IPCGlobal.rendererDummy);
                }
                return;
            }
        }
        
        switch (IPGlobal.renderMode) {
            case normal -> switchRenderer(IPCGlobal.rendererUsingStencil);
            case compatibility -> switchRenderer(IPCGlobal.rendererUsingFrameBuffer);
            case debug -> switchRenderer(IPCGlobal.rendererDebug);
            case none -> switchRenderer(IPCGlobal.rendererDummy);
        }
    }
    
    private static void switchRenderer(PortalRenderer renderer) {
        if (IPCGlobal.renderer != renderer) {
            Helper.log("switched to renderer " + renderer.getClass());
            IPCGlobal.renderer = renderer;
            
            if (IrisInterface.invoker.isShaders()) {
                IrisInterface.invoker.reloadPipelines();
            }
        }
    }
}

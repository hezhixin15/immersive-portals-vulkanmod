// Modified for the unofficial VulkanMod fork of Immersive Portals (see NOTICE).
package qouteall.imm_ptl.core.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import net.minecraft.client.Minecraft;
import qouteall.q_misc_util.Helper;

// Defaults to the main framebuffer size. Portal image slots can request a smaller target.
public class SecondaryFrameBuffer {
    public TextureTarget fb;
    
    public void prepare() {
        RenderTarget mainFrameBuffer = Minecraft.getInstance().getMainRenderTarget();
        int width = mainFrameBuffer.viewWidth;
        int height = mainFrameBuffer.viewHeight;
        prepare(width, height);
    }
    
    public void prepare(int width, int height) {
        if (fb == null) {
            fb = new TextureTarget(
                width, height,
                true,//has depth attachment
                Minecraft.ON_OSX
            );
            fb.checkStatus();
            Helper.log("Secondary Framebuffer init");
        }
        if (width != fb.viewWidth ||
            height != fb.viewHeight
        ) {
            fb.resize(
                width, height, Minecraft.ON_OSX
            );
            fb.checkStatus();
            Helper.log("Secondary Framebuffer resized");
        }
    }
    
    
}

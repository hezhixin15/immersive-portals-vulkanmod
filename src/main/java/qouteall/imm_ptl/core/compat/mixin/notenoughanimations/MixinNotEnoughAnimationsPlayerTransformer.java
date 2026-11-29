package qouteall.imm_ptl.core.compat.mixin.notenoughanimations;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import qouteall.imm_ptl.core.ClientWorldLoader;

@Pseudo
@Mixin(
    targets = "dev.tr7zw.notenoughanimations.logic.PlayerTransformer",
    remap = false
)
public class MixinNotEnoughAnimationsPlayerTransformer {
    @Inject(method = "nextTick", at = @At("HEAD"), cancellable = true)
    private static void onNextTick(CallbackInfo ci) {
        if (ClientWorldLoader.isClientRemoteTicking) {
            ci.cancel();
        }
    }
}

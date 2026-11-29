package qouteall.imm_ptl.core.compat.mixin.notenoughanimations;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import qouteall.imm_ptl.core.ClientWorldLoader;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class MixinNotEnoughAnimationsPlayerTransformerTest {
    private static final String MIXIN_CLASS =
        "qouteall.imm_ptl.core.compat.mixin.notenoughanimations.MixinNotEnoughAnimationsPlayerTransformer";

    @AfterEach
    public void resetRemoteTicking() {
        ClientWorldLoader.isClientRemoteTicking = false;
    }

    @Test
    public void suppressesAnimationTickForRemoteWorld() throws Exception {
        ClientWorldLoader.isClientRemoteTicking = true;
        CallbackInfo callback = new CallbackInfo("nextTick", true);

        invokeNextTickHook(callback);

        assertTrue(callback.isCancelled());
    }

    @Test
    public void preservesAnimationTickForForegroundWorld() throws Exception {
        ClientWorldLoader.isClientRemoteTicking = false;
        CallbackInfo callback = new CallbackInfo("nextTick", true);

        invokeNextTickHook(callback);

        assertFalse(callback.isCancelled());
    }

    private static void invokeNextTickHook(CallbackInfo callback) throws Exception {
        Class<?> mixin;
        try {
            mixin = Class.forName(MIXIN_CLASS);
        }
        catch (ClassNotFoundException e) {
            fail("NotEnoughAnimations compatibility hook is missing");
            return;
        }
        Method hook = mixin.getDeclaredMethod("onNextTick", CallbackInfo.class);
        hook.setAccessible(true);
        hook.invoke(null, callback);
    }
}

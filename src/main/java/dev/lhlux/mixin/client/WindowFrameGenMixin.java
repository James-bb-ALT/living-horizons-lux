package dev.lhlux.mixin.client;

import com.mojang.blaze3d.platform.Window;
import dev.lhlux.framegen.FrameGenSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Window.class)
public abstract class WindowFrameGenMixin {
    @Inject(method = "updateDisplay()V", at = @At("HEAD"))
    private void lhlux$presentGeneratedBeforeMinecraft(CallbackInfo ci) {
        FrameGenSystem.get().beforeRealSwap(((Window) (Object) this).getWindow());
    }

    @Inject(method = "updateDisplay()V", at = @At("RETURN"))
    private void lhlux$observeMinecraftSwap(CallbackInfo ci) {
        FrameGenSystem.get().afterRealSwap();
    }
}

package dev.lhlux.mixin.client;

import dev.lhlux.compat.DhAtmosphere;
import net.minecraft.client.renderer.EffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EffectInstance.class)
abstract class EffectInstanceAtmosphereMixin {
    @Inject(method = "apply", at = @At("RETURN"))
    private void lhlux$bindDhDepth(CallbackInfo ci) {
        DhAtmosphere.bindEffect();
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private void lhlux$restoreDhDepth(CallbackInfo ci) {
        DhAtmosphere.endEffect();
    }
}

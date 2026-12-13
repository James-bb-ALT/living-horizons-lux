package dev.lhlux.mixin.compat;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.lhlux.post.SpatialResolutionScaler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Ensures Distant Horizons renders its LODs into the active scaled world RenderTarget
 * whenever Living Horizons: Lux spatial/temporal upscaling is active, so vanilla terrain
 * and DH LODs share the exact same resolution and depth buffer before upscaling to native.
 */
@Pseudo
@Mixin(
        targets = {
                "com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper",
                "com.seibel.distanthorizons.common.wrappers.minecraft.MinecraftRenderWrapper_neoforge"
        },
        remap = false
)
public class DhRenderWrapperLuxMixin {

    @Inject(method = "getRenderTarget", at = @At("HEAD"), cancellable = true, require = 0)
    private void lhlux$useScaledTargetForDh(CallbackInfoReturnable<RenderTarget> cir) {
        RenderTarget scaled = SpatialResolutionScaler.get().activeScaledTarget();
        if (scaled != null) {
            cir.setReturnValue(scaled);
        }
    }
}

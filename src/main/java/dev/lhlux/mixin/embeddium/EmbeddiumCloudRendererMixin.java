package dev.lhlux.mixin.embeddium;

import dev.lhlux.clouds.CloudStyle;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import me.jellysquid.mods.sodium.client.render.immediate.CloudRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses Embeddium's duplicate vanilla cloud layer when Living Horizons: Lux GPU clouds are active.
 */
@Pseudo
@Mixin(value = CloudRenderer.class, remap = false)
public abstract class EmbeddiumCloudRendererMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 0)
    private void lhlux$suppressEmbeddiumCloudsWhenGpuActive(CallbackInfo ci) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (cfg.getCloudStyleEnum() != CloudStyle.OFF && !ModCompat.isExternalShaderPackActive()) {
            ci.cancel();
        }
    }
}

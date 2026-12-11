package dev.lhlux.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.lhlux.cloud.CloudRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Earlier than ordinary Embeddium cloud replacement; only cancels when Lux owns the pass. */
@Mixin(value = LevelRenderer.class, priority = 1500)
abstract class LuxCloudSlotMixin {
    @Inject(method = "renderClouds(Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;FDDD)V",
            at = @At("HEAD"), cancellable = true)
    private void lhlux$clouds(PoseStack pose, Matrix4f projection, float tick,
                              double x, double y, double z, CallbackInfo ci) {
        if (CloudRenderer.render(pose.last().pose(), projection, tick, x, y, z)) ci.cancel();
    }
}

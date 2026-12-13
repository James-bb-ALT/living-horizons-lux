package dev.lhlux.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.lhlux.coloredlight.ColoredLightEngine;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Fallback per-block RGB colored lighting for Vanilla rendering when Embeddium is absent.
 */
@Mixin(ModelBlockRenderer.class)
public abstract class VanillaColorLightMixin {
    @Unique
    private static final ThreadLocal<float[]> lhlux$tintScratch = ThreadLocal.withInitial(() -> new float[3]);

    @Redirect(
            method = "putQuadData",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFF[IIZ)V")
    )
    private void lhlux$tintQuad(
            VertexConsumer receiver,
            PoseStack.Pose facePose, BakedQuad face, float[] brightness,
            float red, float green, float blue, int[] lights, int faceOverlay, boolean readExistingColor,
            BlockAndTintGetter level,
            BlockState state,
            BlockPos pos,
            VertexConsumer consumer,
            PoseStack.Pose pose,
            BakedQuad quad,
            float b0, float b1, float b2, float b3,
            int l0, int l1, int l2, int l3,
            int overlay
    ) {
        if (ColoredLightEngine.get().isActive()) {
            int blockLight = Math.max(
                    Math.max((l0 >>> 4) & 0xF, (l1 >>> 4) & 0xF),
                    Math.max((l2 >>> 4) & 0xF, (l3 >>> 4) & 0xF)
            );
            if (blockLight != 0) {
                int skyLight = Math.max(
                        Math.max((l0 >>> 20) & 0xF, (l1 >>> 20) & 0xF),
                        Math.max((l2 >>> 20) & 0xF, (l3 >>> 20) & 0xF)
                );
                float[] tint = lhlux$tintScratch.get();
                ColoredLightEngine.get().sampleTintMultiplier(pos, face.getDirection(), blockLight, skyLight, tint);
                red *= tint[0];
                green *= tint[1];
                blue *= tint[2];
            }
        }
        receiver.putBulkData(facePose, face, brightness, red, green, blue, lights, faceOverlay, readExistingColor);
    }
}

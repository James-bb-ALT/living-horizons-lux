package dev.lhlux.mixin.embeddium;

import dev.lhlux.coloredlight.ColoredLightEngine;
import dev.lhlux.coloredlight.ColoredLightVolume;
import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.quad.BakedQuadView;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderContext;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.material.Material;
import me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tint Embeddium terrain vertices before encoding, preserving Living Horizons' alpha markers. */
@Pseudo
@Mixin(targets = "me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false, priority = 1200)
public abstract class EmbeddiumColorLightMixin {
    @Shadow @Final private ChunkVertexEncoder.Vertex[] vertices;

    @Inject(method = "writeGeometry", at = @At(
            value = "INVOKE",
            target = "Lme/jellysquid/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;push([Lme/jellysquid/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;Lme/jellysquid/mods/sodium/client/render/chunk/terrain/material/Material;)V"
    ), require = 0)
    private void lhlux$tintVertices(BlockRenderContext ctx, ChunkModelBuilder builder, Vec3 offset, Material material,
                                    BakedQuadView quad, int[] colors, QuadLightData lightData, CallbackInfo ci) {
        ColoredLightEngine engine = ColoredLightEngine.get();
        if (ColoredLightVolume.get().isActive() || !engine.isActive()) {
            return;
        }
        int count = Math.min(vertices.length, 4);
        int blockLight = 0;
        for (int i = 0; i < count; i++) {
            blockLight |= vertices[i].light & 0xF0;
        }
        if (blockLight == 0) {
            return;
        }
        int rgb4 = engine.samplePackedTint(ctx.pos(), quad.getLightFace());
        if (rgb4 == 0) {
            return;
        }
        for (int i = 0; i < count; i++) {
            ChunkVertexEncoder.Vertex vertex = vertices[i];
            vertex.color = ColoredLightEngine.packClientBlockTint(rgb4, vertex.light, vertex.color);
        }
    }
}

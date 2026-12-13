package dev.lhlux.mixin.embeddium;

import dev.lhlux.coloredlight.ColoredLightEngine;
import dev.lhlux.coloredlight.ColoredLightVolume;
import me.jellysquid.mods.sodium.client.model.light.data.QuadLightData;
import me.jellysquid.mods.sodium.client.model.quad.BakedQuadView;
import me.jellysquid.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder;
import me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderContext;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.material.Material;
import me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies face-aware, smooth RGB colored lighting to Embeddium chunk vertices while preserving
 * the alpha byte (which Living Horizons uses for plant/water sway markers).
 */
@Pseudo
@Mixin(targets = "me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false, priority = 1200)
public abstract class EmbeddiumColorLightMixin {
    @Unique
    private BlockRenderContext lhlux$context;
    @Unique
    private Direction lhlux$quadFace;

    @Inject(
            method = "renderModel(Lme/jellysquid/mods/sodium/client/render/chunk/compile/pipeline/BlockRenderContext;Lme/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuildBuffers;)V",
            at = @At("HEAD"),
            require = 0
    )
    private void lhlux$captureContext(BlockRenderContext context, ChunkBuildBuffers buffers, CallbackInfo ci) {
        this.lhlux$context = context;
        this.lhlux$quadFace = null;
    }

    @Inject(
            method = "writeGeometry",
            at = @At("HEAD"),
            require = 0
    )
    private void lhlux$captureQuadFace(
            BlockRenderContext ctx,
            ChunkModelBuilder builder,
            Vec3 offset,
            Material material,
            BakedQuadView quad,
            int[] colors,
            QuadLightData light,
            CallbackInfo ci
    ) {
        this.lhlux$quadFace = quad != null ? quad.getLightFace() : null;
    }

    @ModifyArg(
            method = "writeGeometry",
            at = @At(
                    value = "INVOKE",
                    target = "Lme/jellysquid/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;push([Lme/jellysquid/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;Lme/jellysquid/mods/sodium/client/render/chunk/terrain/material/Material;)V"
            ),
            index = 0,
            require = 0
    )
    private ChunkVertexEncoder.Vertex[] lhlux$tintVertices(ChunkVertexEncoder.Vertex[] vertices) {
        BlockRenderContext ctx = this.lhlux$context;
        if (ctx == null || ColoredLightVolume.get().isActive() || !ColoredLightEngine.get().isActive()) {
            return vertices;
        }
        Direction face = this.lhlux$quadFace;
        boolean solidBlock = ctx.state() != null && ctx.state().canOcclude();
        int count = Math.min(vertices.length, 4);
        for (int i = 0; i < count; i++) {
            ChunkVertexEncoder.Vertex v = vertices[i];
            int origAlpha = v.color & 0xFF000000;
            int tinted = ColoredLightEngine.packClientBlockTint(ctx.localSlice(), ctx.pos(), solidBlock, face, v.light, v.color);
            v.color = origAlpha | (tinted & 0x00FFFFFF);
        }
        return vertices;
    }
}

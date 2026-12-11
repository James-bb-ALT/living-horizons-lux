package dev.lhlux.post;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/** Conservative water mask: real exposed water and a continuous column, never a guessed sea plane. */
public final class SunlitWater {
    static final int MAX_DEPTH = 14;
    static final float NO_SURFACE = Float.NEGATIVE_INFINITY;

    private SunlitWater() {}

    static float surfaceBlock(ClientLevel level, int x, int z, BlockPos.MutableBlockPos pos) {
        if (!level.hasChunk(x >> 4, z >> 4)) return NO_SURFACE;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
        if (y < level.getMinBuildHeight() || !level.canSeeSky(pos.set(x, y + 1, z))
                || level.getBrightness(LightLayer.SKY, pos) <= 0) return NO_SURFACE;
        BlockState state = level.getBlockState(pos.set(x, y, z));
        FluidState water = state.getFluidState();
        if (!water.is(FluidTags.WATER) || !state.getCollisionShape(level, pos).isEmpty()) return NO_SURFACE;
        return y + water.getHeight(level, pos);
    }

    static float floor(ClientLevel level, int x, int z, float surface, BlockPos.MutableBlockPos pos) {
        int top = (int) Math.ceil(surface) - 1;
        int lowest = Math.max(level.getMinBuildHeight(), top - MAX_DEPTH + 1);
        for (int y = top - 1; y >= lowest; y--) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (!state.getFluidState().is(FluidTags.WATER) || !state.getCollisionShape(level, pos).isEmpty()) {
                return y + 1f;
            }
        }
        return lowest;
    }

    /** If an underwater camera isn't connected to open water, LH's modulo-Y table cannot light this cave. */
    public static boolean cameraCanSeeSun(ClientLevel level, double x, double y, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        var pos = new BlockPos.MutableBlockPos();
        float surface = surfaceBlock(level, bx, bz, pos);
        return surface != NO_SURFACE && surface - y <= MAX_DEPTH && y <= surface + .05
                && y >= floor(level, bx, bz, surface, pos) - .05;
    }
}

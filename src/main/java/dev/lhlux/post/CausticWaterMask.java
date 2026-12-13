package dev.lhlux.post;

import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.util.Arrays;

/** Rolling, bounded cache; missing and unloaded columns intentionally get no projection. */
final class CausticWaterMask {
    static final int SIZE = 64;
    private static final int CELLS = SIZE * SIZE;
    private static final int TICK_BUDGET = 384;

    private final FloatBuffer data = BufferUtils.createFloatBuffer(CELLS * 2);
    private final int[] sampledX = new int[CELLS], sampledZ = new int[CELLS];
    private final float[] surfaces = new float[CELLS], floors = new float[CELLS];
    private final boolean[] loaded = new boolean[25]; // 64 blocks spans at most 5 chunks per axis
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private ClientLevel world;
    private long lastTick = Long.MIN_VALUE;
    private int texture, cursor, baseX, baseZ;
    private boolean valid, hasWater;

    void update(ClientLevel level, int eyeX, int eyeZ) {
        if (level != world) {
            clearCache();
            world = level;
        }
        int x0 = eyeX - SIZE / 2, z0 = eyeZ - SIZE / 2;
        long tick = level.getGameTime();
        if (valid && lastTick == tick && baseX == x0 && baseZ == z0) return;
        boolean sample = !valid || tick != lastTick;
        valid = true;
        lastTick = tick;
        baseX = x0; baseZ = z0;
        if (sample) {
            // Use an absolute toroidal partition; camera movement won't skip world coordinates.
            // Prioritize the immediate footprint, then refresh every column in about half a second.
            for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) sample(level, eyeX + dx, eyeZ + dz);
            for (int i = 0; i < TICK_BUDGET; i++) {
                int p = cursor++ & (CELLS - 1);
                int x = baseX + ((p - baseX) & (SIZE - 1));
                int z = baseZ + (((p / SIZE) - baseZ) & (SIZE - 1));
                sample(level, x, z);
            }
        }
        int startChunkX = baseX >> 4, startChunkZ = baseZ >> 4;
        for (int z = 0; z < 5; z++) for (int x = 0; x < 5; x++) {
            loaded[z * 5 + x] = level.hasChunk(startChunkX + x, startChunkZ + z);
        }
        hasWater = false;
        for (int tz = 0; tz < SIZE; tz++) for (int tx = 0; tx < SIZE; tx++) {
            int x = baseX + tx, z = baseZ + tz, p = slot(x, z);
            boolean matches = sampledX[p] == x && sampledZ[p] == z
                    && loaded[((z >> 4) - startChunkZ) * 5 + (x >> 4) - startChunkX];
            float surface = matches ? surfaces[p] : SunlitWater.NO_SURFACE;
            data.put((tz * SIZE + tx) * 2, surface);
            data.put((tz * SIZE + tx) * 2 + 1, matches ? floors[p] : 0);
            hasWater |= surface != SunlitWater.NO_SURFACE;
        }
        if (!hasWater) return;
        data.position(0);
        GlStateManager._activeTexture(GL13.GL_TEXTURE2);
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int prevRowLen = GL11.glGetInteger(GL12.GL_UNPACK_ROW_LENGTH);
        int prevSkipPix = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_PIXELS);
        int prevSkipRows = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_ROWS);
        try {
            if (prevPbo != 0) {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            }
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL12.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_ROWS, 0);
            if (texture == 0) {
                texture = GlStateManager._genTexture();
                GlStateManager._bindTexture(texture);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG32F, SIZE, SIZE, 0, GL30.GL_RG, GL11.GL_FLOAT, data);
            } else {
                GlStateManager._bindTexture(texture);
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, SIZE, SIZE, GL30.GL_RG, GL11.GL_FLOAT, data);
            }
        } finally {
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign);
            GL11.glPixelStorei(GL12.GL_UNPACK_ROW_LENGTH, prevRowLen);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_PIXELS, prevSkipPix);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            if (prevPbo != 0) {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
            }
        }
    }

    private void sample(ClientLevel level, int x, int z) {
        int i = slot(x, z);
        float surface = SunlitWater.surfaceBlock(level, x, z, pos);
        sampledX[i] = x;
        sampledZ[i] = z;
        surfaces[i] = surface;
        floors[i] = surface == SunlitWater.NO_SURFACE ? 0 : SunlitWater.floor(level, x, z, surface, pos);
    }

    private static int slot(int x, int z) {
        return ((z & (SIZE - 1)) * SIZE) + (x & (SIZE - 1));
    }

    private void clearCache() {
        Arrays.fill(sampledX, Integer.MIN_VALUE);
        world = null;
        lastTick = Long.MIN_VALUE;
        cursor = 0;
        valid = false;
        hasWater = false;
    }

    boolean hasWater() { return hasWater; }
    int texture() { return texture; }
    int baseX() { return baseX; }
    int baseZ() { return baseZ; }

    void destroy() {
        if (texture != 0) GlStateManager._deleteTexture(texture);
        texture = 0;
        clearCache();
    }
}

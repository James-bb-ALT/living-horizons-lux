package dev.lhlux.coloredlight;

import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.render.FrameMatrixCache;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.render.GlStateGuard;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

/**
 * Clean-room 3D Colored Light Volume packed into a double-buffered 2D GL_RGBA8 atlas (768x576 = 8x6 tiles of 96x96)
 * for hardware trilinear interpolation directly inside Embeddium terrain shaders.
 * Zero chunk mesh rebuilds on torch placement/removal and zero screen-space wall-bleeding.
 */
public final class ColoredLightVolume {
    public static final int SIZE_XZ = 96;
    public static final int SIZE_Y = 48;
    public static final int TILES_X = 8;
    public static final int ATLAS_W = SIZE_XZ * TILES_X; // 768
    public static final int ATLAS_H = SIZE_XZ * (SIZE_Y / TILES_X); // 576
    public static final int CELL_COUNT = SIZE_XZ * SIZE_Y * SIZE_XZ; // 442,368

    private static final int MAX_LEVEL = 15;
    private static final int REBUILD_MOVE_DIST_SQ = 64; // rebuild when camera moves >= 8 blocks
    private static final long FADE_NANOS = 85_000_000L;
    private final VolumeCompute compute = new VolumeCompute();
    private volatile boolean computeReady;
    private boolean computeFailed;
    private boolean pendingCompute;
    private boolean terrainBound;
    private boolean loggedBackend;

    public boolean terrainBound() { return terrainBound && isActive(); }
    public void confirmTerrainBinding() {
        if (!loggedTerrain) {
            LivingHorizonsLuxMod.LOGGER.info("Lux RGB volume bound to Embeddium terrain");
            loggedTerrain = true;
        }
        terrainBound = true;
    }

    private boolean loggedTerrain;

    private static final ColoredLightVolume INSTANCE = new ColoredLightVolume();

    // Flat worker scratch arrays (zero per-voxel heap allocations)
    private final byte[] opaque = new byte[CELL_COUNT];

    private final byte[] rVal = new byte[CELL_COUNT];
    private final byte[] gVal = new byte[CELL_COUNT];
    private final byte[] bVal = new byte[CELL_COUNT];
    private final byte[] filterR = new byte[CELL_COUNT];
    private final byte[] filterG = new byte[CELL_COUNT];
    private final byte[] filterB = new byte[CELL_COUNT];
    private final IntArrayList[] buckets = new IntArrayList[MAX_LEVEL + 1];

    // Double-buffered CPU->GPU upload staging
    private ByteBuffer staging = BufferUtils.createByteBuffer(CELL_COUNT * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    private ByteBuffer uploadBuf = BufferUtils.createByteBuffer(CELL_COUNT * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    private final Object uploadLock = new Object();
    private volatile boolean pendingUpload;
    private int pendingOriginX;
    private int pendingOriginY;
    private int pendingOriginZ;

    // GPU textures (A = current/fading-out, B = newest/fading-in)
    private int texA;
    private int texB;
    private int originAX;
    private int originAY;
    private int originAZ;
    private int originBX;
    private int originBY;
    private int originBZ;
    private boolean hasTexA;
    private boolean hasTexB;
    private long fadeStartNanos;

    // Worker coordination
    private final Semaphore wakeSignal = new Semaphore(0);
    private final AtomicInteger generation = new AtomicInteger();
    private volatile Thread workerThread;
    private volatile ClientLevel currentLevel;
    private volatile boolean dirtyRequested;
    private volatile int targetOriginX;
    private volatile int targetOriginY;
    private volatile int targetOriginZ;
    private volatile int lastBuiltOriginX = Integer.MIN_VALUE;
    private volatile int lastBuiltOriginY = Integer.MIN_VALUE;
    private volatile int lastBuiltOriginZ = Integer.MIN_VALUE;

    // Per-frame handheld light uniforms (camera-relative)
    private final float[] heldPosBuf = new float[4];
    private final float[] heldColBuf = new float[4];

    private ColoredLightVolume() {
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new IntArrayList(256);
        }
    }

    public static ColoredLightVolume get() {
        return INSTANCE;
    }

    public boolean isActive() {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        return cfg.coloredLightEnabled
                && currentLevel != null
                && (hasTexA || hasTexB)
                && ModCompat.isLivingHorizonsActive()
                && !ModCompat.isExternalShaderPackActive();
    }

    public int textureA() {
        return texA;
    }

    public int textureB() {
        return texB != 0 ? texB : texA;
    }

    public float blendWeight() {
        if (!hasTexA || !hasTexB) {
            return hasTexB ? 1.0f : 0.0f;
        }
        long elapsed = System.nanoTime() - fadeStartNanos;
        if (elapsed >= FADE_NANOS) {
            return 1.0f;
        }
        if (elapsed <= 0L) {
            return 0.0f;
        }
        return (float) elapsed / (float) FADE_NANOS;
    }

    public int originAX() { return originAX; }
    public int originAY() { return originAY; }
    public int originAZ() { return originAZ; }
    public int originBX() { return hasTexB ? originBX : originAX; }
    public int originBY() { return hasTexB ? originBY : originAY; }
    public int originBZ() { return hasTexB ? originBZ : originAZ; }

    public float[] heldPosUniform() { return heldPosBuf; }
    public float[] heldColUniform() { return heldColBuf; }

    public void markDirty() {
        // Coalesce bursts of block updates at the next client tick.
        dirtyRequested = true;
    }

    public void markDirty(int x, int y, int z) {
        if (currentLevel != null && x >= targetOriginX && x < targetOriginX + SIZE_XZ
                && y >= targetOriginY && y < targetOriginY + SIZE_Y
                && z >= targetOriginZ && z < targetOriginZ + SIZE_XZ) markDirty();
    }

    public void markChunkDirty(int cx, int cz) {
        if (cx >= (targetOriginX >> 4) && cx <= ((targetOriginX + SIZE_XZ - 1) >> 4)
                && cz >= (targetOriginZ >> 4) && cz <= ((targetOriginZ + SIZE_XZ - 1) >> 4)) markDirty();
    }

    public void tickClient(ClientLevel level, Vector3f camPos) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!ModCompat.isEmbeddiumLoaded() || !cfg.coloredLightEnabled || level == null || ModCompat.isExternalShaderPackActive()) {
            return;
        }
        if (currentLevel != level) {
            reset();
            currentLevel = level;
        }
        ensureWorkerStarted();

        int desiredX = ((int) Math.floor(camPos.x)) - (SIZE_XZ / 2);
        int desiredY = ((int) Math.floor(camPos.y)) - (SIZE_Y / 2);
        int desiredZ = ((int) Math.floor(camPos.z)) - (SIZE_XZ / 2);
        desiredY = Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - SIZE_Y, desiredY));

        int dx = desiredX - lastBuiltOriginX;
        int dy = desiredY - lastBuiltOriginY;
        int dz = desiredZ - lastBuiltOriginZ;
        if (lastBuiltOriginX == Integer.MIN_VALUE || (double) dx * dx + (double) dy * dy + (double) dz * dz >= REBUILD_MOVE_DIST_SQ) {
            targetOriginX = desiredX;
            targetOriginY = desiredY;
            targetOriginZ = desiredZ;
            dirtyRequested = true;
            signalWorker();
        } else if (dirtyRequested) {
            signalWorker();
        }
    }

    /**
     * Called on the Render thread before Embeddium draws terrain to upload any completed volume
     * and update camera-relative handheld light uniforms.
     */
    public void prepareForRender(Minecraft mc, float partialTick) {
        terrainBound = false;
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.coloredLightEnabled || !ModCompat.isEmbeddiumLoaded() || ModCompat.isExternalShaderPackActive()) return;
        boolean gpu = cfg.gpuComputeLightingEnabled && !computeFailed && compute.available();
        if (computeReady != gpu) {
            computeReady = gpu;
            markDirty();
        }
        updateHeldLightUniform(mc, partialTick);
        if (!pendingUpload) return;
        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNIT_0)) {
            GlStateManager._activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            ensureTextures();
            synchronized (uploadLock) {
                if (!pendingUpload) return;
                if (pendingCompute && !gpu) {
                    pendingUpload = false;
                    markDirty();
                    return;
                }
                // Promote the latest volume unconditionally. Frequent updates used to restart
                // the blend from the first atlas forever.
                if (hasTexB) {
                    int tmp = texA;
                    texA = texB;
                    texB = tmp;
                    originAX = originBX;
                    originAY = originBY;
                    originAZ = originBZ;
                    hasTexB = false;
                }
                int dst = hasTexA ? texB : texA;
                uploadTexture(dst, uploadBuf);
                if (pendingCompute) {
                    try {
                        compute.propagate(dst);
                    } catch (RuntimeException | LinkageError error) {
                        LivingHorizonsLuxMod.LOGGER.warn("RGB propagation failed, using CPU", error);
                        computeFailed = true;
                        computeReady = false;
                        pendingUpload = false;
                        markDirty();
                        return;
                    }
                }
                if (!loggedBackend || pendingCompute != lastGpu) {
                    loggedBackend = true;
                    lastGpu = pendingCompute;
                    LivingHorizonsLuxMod.LOGGER.info("Lux RGB volume uploaded via {}", pendingCompute ? "GPU compute" : "CPU");
                }
                if (!hasTexA) {
                    originAX = pendingOriginX;
                    originAY = pendingOriginY;
                    originAZ = pendingOriginZ;
                    hasTexA = true;
                } else {
                    originBX = pendingOriginX;
                    originBY = pendingOriginY;
                    originBZ = pendingOriginZ;
                    hasTexB = true;
                    fadeStartNanos = System.nanoTime();
                }
                pendingUpload = false;
            }
        }
    }

    private boolean lastGpu;

    private void updateHeldLightUniform(Minecraft mc, float partialTick) {
        Arrays.fill(heldPosBuf, 0.0f);
        Arrays.fill(heldColBuf, 0.0f);
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.coloredLightEnabled || !cfg.handheldColoredLight || mc == null || mc.player == null) {
            return;
        }
        Player player = mc.player;
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        int mainPacked = LightColorRegistry.getItemEmissionLevelAndRgb4(main);
        int offPacked = LightColorRegistry.getItemEmissionLevelAndRgb4(off);
        int chosen = (mainPacked >>> 12) >= (offPacked >>> 12) ? mainPacked : offPacked;
        if (chosen == 0) {
            return;
        }
        int level = (chosen >>> 12) & 0xF;
        int rgb4 = chosen & 0xFFF;
        int peak = Math.max(1, Rgb4Color.maxComponent(rgb4));

        FrameMatrixCache frame = FrameMatrixCache.get();
        Vector3f cam = frame.cameraPos();
        double px = player.xOld + (player.getX() - player.xOld) * partialTick;
        double py = player.yOld + (player.getY() - player.yOld) * partialTick + player.getEyeHeight() - 0.25;
        double pz = player.zOld + (player.getZ() - player.zOld) * partialTick;
        Vec3 look = player.getLookAngle();

        heldPosBuf[0] = (float) (px + look.x * 0.45 - cam.x);
        heldPosBuf[1] = (float) (py + look.y * 0.30 - cam.y);
        heldPosBuf[2] = (float) (pz + look.z * 0.45 - cam.z);
        heldPosBuf[3] = (3.0f + level * 0.60f) * cfg.coloredLightRadiusScale;

        heldColBuf[0] = Rgb4Color.red(rgb4) / (float) peak;
        heldColBuf[1] = Rgb4Color.green(rgb4) / (float) peak;
        heldColBuf[2] = Rgb4Color.blue(rgb4) / (float) peak;
        heldColBuf[3] = (0.45f + 0.55f * (level / 15.0f)) * cfg.coloredLightIntensity;
    }

    private void ensureWorkerStarted() {
        if (workerThread != null) {
            return;
        }
        synchronized (this) {
            if (workerThread != null) {
                return;
            }
            Thread t = new Thread(this::workerLoop, "LHLux-LightVolume-Worker");
            t.setDaemon(true);
            t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
            t.start();
            workerThread = t;
        }
    }

    private void signalWorker() {
        if (workerThread != null && wakeSignal.availablePermits() == 0) {
            wakeSignal.release();
        }
    }

    private void workerLoop() {
        while (true) {
            try {
                wakeSignal.acquire();
            } catch (InterruptedException ignored) {
                continue;
            }
            if (!dirtyRequested) continue;
            dirtyRequested = false;
            ClientLevel level = currentLevel;
            int gen = generation.get();
            LuxAddonConfig cfg = LuxAddonConfig.get();
            if (level == null || !cfg.coloredLightEnabled || ModCompat.isExternalShaderPackActive()) continue;
            try {
                buildVolume(level, gen, targetOriginX, targetOriginY, targetOriginZ);
            } catch (RuntimeException ex) {
                if (!scanFailed) LivingHorizonsLuxMod.LOGGER.warn("RGB scan interrupted, retaining previous atlas", ex);
                scanFailed = true;
                markDirty();
            }
        }
    }

    private boolean scanFailed;

    private void buildVolume(ClientLevel level, int gen, int ox, int oy, int oz) {
        Arrays.fill(opaque, (byte) 0);
        boolean gpu = computeReady;
        Arrays.fill(rVal, (byte) 0);
        Arrays.fill(gVal, (byte) 0);
        Arrays.fill(bVal, (byte) 0);
        Arrays.fill(filterR, (byte) 15);
        Arrays.fill(filterG, (byte) 15);
        Arrays.fill(filterB, (byte) 15);
        for (IntArrayList bucket : buckets) {
            bucket.clear();
        }

        int minCx = ox >> 4;
        int maxCx = (ox + SIZE_XZ - 1) >> 4;
        int minCz = oz >> 4;
        int maxCz = (oz + SIZE_XZ - 1) >> 4;
        int minSec = level.getMinSection();
        int minSy = Math.max(minSec, oy >> 4);
        int maxSy = Math.min(level.getMaxSection() - 1, (oy + SIZE_Y - 1) >> 4);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();


        for (int cz = minCz; cz <= maxCz; cz++) {
            for (int cx = minCx; cx <= maxCx; cx++) {
                if (generation.get() != gen || currentLevel != level) {
                    return;
                }
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                LevelChunkSection[] sections = chunk.getSections();
                int x0 = Math.max(ox, cx << 4);
                int x1 = Math.min(ox + SIZE_XZ, (cx + 1) << 4);
                int z0 = Math.max(oz, cz << 4);
                int z1 = Math.min(oz + SIZE_XZ, (cz + 1) << 4);


                for (int sy = minSy; sy <= maxSy; sy++) {
                    int sIdx = sy - minSec;
                    if (sIdx < 0 || sIdx >= sections.length) {
                        continue;
                    }
                    LevelChunkSection sec = sections[sIdx];
                    if (sec == null || sec.hasOnlyAir()) continue;
                    int y0 = Math.max(oy, sy << 4);
                    int y1 = Math.min(oy + SIZE_Y, (sy + 1) << 4);

                    for (int wy = y0; wy < y1; wy++) {
                        int ly = wy - oy;
                        int yBase = ly * SIZE_XZ * SIZE_XZ;
                        for (int wz = z0; wz < z1; wz++) {
                            int lz = wz - oz;
                            int rowBase = yBase + lz * SIZE_XZ;
                            for (int wx = x0; wx < x1; wx++) {
                                int idx = rowBase + (wx - ox);
                                mpos.set(wx, wy, wz);
                                BlockState state = sec.getBlockState(wx & 15, wy & 15, wz & 15);
                                if (state.isAir()) {
                                    continue;
                                }
                                if (state.canOcclude()) {
                                    try {
                                        if (state.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) >= 15) {
                                            opaque[idx] = 1;
                                        }
                                    } catch (Throwable ignored) {
                                        opaque[idx] = 1;
                                    }
                                }
                                int filter = LightColorRegistry.getFilterRgb4(state);
                                if (filter != 0xFFF) {
                                    filterR[idx] = (byte) Rgb4Color.red(filter);
                                    filterG[idx] = (byte) Rgb4Color.green(filter);
                                    filterB[idx] = (byte) Rgb4Color.blue(filter);
                                }
                                if (state.getLightEmission() > 0) {
                                    int emit = LightColorRegistry.getEmissionRgb4(state, EmptyBlockGetter.INSTANCE, mpos);
                                    if (emit != 0) {
                                        int er = Rgb4Color.red(emit);
                                        int eg = Rgb4Color.green(emit);
                                        int eb = Rgb4Color.blue(emit);
                                        int peak = Math.max(er, Math.max(eg, eb));
                                        if (peak > 0) {
                                            rVal[idx] = (byte) er;
                                            gVal[idx] = (byte) eg;
                                            bVal[idx] = (byte) eb;
                                            if (!gpu) buckets[peak].add(idx);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bucket-ordered flood fill (largest level -> 2)
        int strideY = SIZE_XZ * SIZE_XZ;
        for (int lvl = MAX_LEVEL; !gpu && lvl >= 2; lvl--) {
            IntArrayList list = buckets[lvl];
            for (int i = 0; i < list.size(); i++) {
                int idx = list.getInt(i);
                int cr = rVal[idx] & 0xFF;
                int cg = gVal[idx] & 0xFF;
                int cb = bVal[idx] & 0xFF;
                int cPeak = Math.max(cr, Math.max(cg, cb));
                if (cPeak != lvl) {
                    continue;
                }
                int ly = idx / strideY;
                int rem = idx - ly * strideY;
                int lz = rem / SIZE_XZ;
                int lx = rem - lz * SIZE_XZ;

                if (lx > 0) propagateNeighbor(idx - 1, cr, cg, cb);
                if (lx + 1 < SIZE_XZ) propagateNeighbor(idx + 1, cr, cg, cb);
                if (lz > 0) propagateNeighbor(idx - SIZE_XZ, cr, cg, cb);
                if (lz + 1 < SIZE_XZ) propagateNeighbor(idx + SIZE_XZ, cr, cg, cb);
                if (ly > 0) propagateNeighbor(idx - strideY, cr, cg, cb);
                if (ly + 1 < SIZE_Y) propagateNeighbor(idx + strideY, cr, cg, cb);
            }
        }

        if (generation.get() != gen || currentLevel != level) {
            return;
        }

        // Pack into 768x576 RGBA8 atlas buffer (8x6 tiles of 96x96)
        staging.clear();
        for (int ly = 0; ly < SIZE_Y; ly++) {
            int tile = (ly / TILES_X * ATLAS_W + ly % TILES_X) * SIZE_XZ;
            for (int z = 0; z < SIZE_XZ; z++) {
                int dst = (tile + z * ATLAS_W) * 4;
                int src = ly * strideY + z * SIZE_XZ;
                for (int x = 0; x < SIZE_XZ; x++) {
                    int i = src + x;
                    int r = rVal[i], g = gVal[i], b = bVal[i];
                    if (gpu && opaque[i] == 0) {
                        r |= filterR[i] << 4;
                        g |= filterG[i] << 4;
                        b |= filterB[i] << 4;
                    } else if (!gpu) {
                        r *= 17;
                        g *= 17;
                        b *= 17;
                    }
                    staging.putInt(dst + x * 4, r | (g << 8) | (b << 16) | 0xff000000);
                }
            }
        }
        synchronized (uploadLock) {
            if (generation.get() != gen || currentLevel != level) return;
            scanFailed = false;
            ByteBuffer old = uploadBuf;
            uploadBuf = staging;
            staging = old;
            pendingCompute = gpu;
            pendingOriginX = ox;
            pendingOriginY = oy;
            pendingOriginZ = oz;
            pendingUpload = true;
            lastBuiltOriginX = ox;
            lastBuiltOriginY = oy;
            lastBuiltOriginZ = oz;
        }
    }

    private void propagateNeighbor(int nIdx, int sr, int sg, int sb) {
        if (opaque[nIdx] != 0) {
            return;
        }
        int fr = filterR[nIdx] & 0xFF;
        int fg = filterG[nIdx] & 0xFF;
        int fb = filterB[nIdx] & 0xFF;

        int nr = Math.max(0, Math.min(sr - 1, fr));
        int ng = Math.max(0, Math.min(sg - 1, fg));
        int nb = Math.max(0, Math.min(sb - 1, fb));

        int er = rVal[nIdx] & 0xFF;
        int eg = gVal[nIdx] & 0xFF;
        int eb = bVal[nIdx] & 0xFF;

        int mr = Math.max(er, nr);
        int mg = Math.max(eg, ng);
        int mb = Math.max(eb, nb);
        if (mr == er && mg == eg && mb == eb) {
            return;
        }
        rVal[nIdx] = (byte) mr;
        gVal[nIdx] = (byte) mg;
        bVal[nIdx] = (byte) mb;
        int peak = Math.max(mr, Math.max(mg, mb));
        if (peak >= 2) {
            buckets[peak].add(nIdx);
        }
    }

    private void ensureTextures() {
        if (texA == 0) {
            texA = createAtlasTexture();
        }
        if (texB == 0) {
            texB = createAtlasTexture();
        }
    }

    static int createAtlasTexture() {
        int id = GL11.glGenTextures();
        GlStateManager._bindTexture(id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, ATLAS_W, ATLAS_H, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GlStateManager._bindTexture(0);
        return id;
    }

    private static void uploadTexture(int texId, ByteBuffer buf) {
        buf.position(0);
        buf.limit(CELL_COUNT * 4);
        int prevPbo = GL11.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int prevRowLen = GL11.glGetInteger(GL12.GL_UNPACK_ROW_LENGTH);
        int prevSkipPix = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_PIXELS);
        int prevSkipRows = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_ROWS);
        try {
            if (prevPbo != 0) {
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            }
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL12.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_ROWS, 0);
            GlStateManager._bindTexture(texId);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, ATLAS_W, ATLAS_H, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            GlStateManager._bindTexture(0);
        } finally {
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign);
            GL11.glPixelStorei(GL12.GL_UNPACK_ROW_LENGTH, prevRowLen);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_PIXELS, prevSkipPix);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            if (prevPbo != 0) {
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
            }
        }
    }

    public void reset() {
        currentLevel = null;
        generation.incrementAndGet();
        dirtyRequested = false;
        pendingUpload = false;
        hasTexA = false;
        hasTexB = false;
        lastBuiltOriginX = Integer.MIN_VALUE;
        lastBuiltOriginY = Integer.MIN_VALUE;
        lastBuiltOriginZ = Integer.MIN_VALUE;
    }

    public void releaseResources() {
        reset();
        compute.destroy();
        computeReady = false;
        computeFailed = false;
        loggedBackend = false;
        loggedTerrain = false;
        if (texA != 0) {
            GlStateManager._deleteTexture(texA);
            texA = 0;
        }
        if (texB != 0) {
            GlStateManager._deleteTexture(texB);
            texB = 0;
        }
    }
}

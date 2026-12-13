package dev.lhlux.coloredlight;

import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Coordinates background RGB colored block light propagation on a dedicated daemon worker thread
 * and lock-free/zero-allocation sampling during Embeddium chunk meshing.
 */
public final class ColoredLightEngine {
    private static final ColoredLightEngine INSTANCE = new ColoredLightEngine();
    private static final int MAX_PENDING_BLOCK_UPDATES = 16_384;
    private static final ThreadLocal<float[]> SCRATCH_RGB = ThreadLocal.withInitial(() -> new float[3]);

    private volatile ColoredLightStorage storage = new ColoredLightStorage();
    private final ColoredLightPropagator propagator = new ColoredLightPropagator();
    private final BlockUpdateBacklog pendingBlocks = new BlockUpdateBacklog(MAX_PENDING_BLOCK_UPDATES);
    private final Object pendingBlockLock = new Object();
    private final LongArrayFIFOQueue pendingChunkUnloads = new LongArrayFIFOQueue();
    private final ConcurrentLinkedQueue<LevelChunk> pendingChunkScans = new ConcurrentLinkedQueue<>();
    private final LongOpenHashSet workerDirty = new LongOpenHashSet();
    private final LongOpenHashSet dirtySectionsForRender = new LongOpenHashSet();
    // Retain the loaded-chunk index while the option is off so re-enabling can relight this world.
    private final ConcurrentHashMap<Long, LevelChunk> loadedChunks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long2IntOpenHashMap> chunkEmitters = new ConcurrentHashMap<>();
    private final Object dirtyLock = new Object();
    private final ReentrantLock propagatorLock = new ReentrantLock();
    private volatile boolean pendingResetClear;
    private boolean loggedWorkerFailure;
    private final Semaphore workSignal = new Semaphore(0);
    private final AtomicInteger levelGeneration = new AtomicInteger();

    private volatile ClientLevel currentLevel;
    private volatile boolean active;
    private volatile Thread workerThread;

    private boolean lastColoredLightEnabled;
    private float lastSaturation;
    private boolean lastStainedGlass;
    private float lastDaytimeBoost;
    private boolean lastAutoColors;

    private ColoredLightEngine() {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        this.lastColoredLightEnabled = cfg.coloredLightEnabled;
        this.lastSaturation = cfg.coloredLightSaturation;
        this.lastStainedGlass = cfg.stainedGlassFiltering;
        this.lastDaytimeBoost = cfg.coloredLightDaytimeBoost;
        this.lastAutoColors = cfg.autoModdedEmitterColors;
    }

    public static ColoredLightEngine get() {
        return INSTANCE;
    }

    public boolean isActive() {
        // A single tick-level decision, not reflective compatibility probes on every quad/vertex.
        return active;
    }

    public void onConfigChanged() {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        boolean propagationChanged = cfg.stainedGlassFiltering != lastStainedGlass
                || cfg.autoModdedEmitterColors != lastAutoColors;
        boolean meshChanged = cfg.coloredLightEnabled != lastColoredLightEnabled
                || Math.abs(cfg.coloredLightSaturation - lastSaturation) > 1e-4f
                || Math.abs(cfg.coloredLightDaytimeBoost - lastDaytimeBoost) > 1e-4f;
        lastColoredLightEnabled = cfg.coloredLightEnabled;
        lastSaturation = cfg.coloredLightSaturation;
        lastStainedGlass = cfg.stainedGlassFiltering;
        lastDaytimeBoost = cfg.coloredLightDaytimeBoost;
        lastAutoColors = cfg.autoModdedEmitterColors;
        if (currentLevel != null) {
            refreshActiveState(cfg, propagationChanged, meshChanged);
        }
    }

    public void onChunkLoaded(ClientLevel level, LevelChunk chunk) {
        if (level == null || chunk == null) {
            return;
        }
        ensureLevel(level);
        loadedChunks.put(chunk.getPos().toLong(), chunk);
        if (active) {
            pendingChunkScans.add(chunk);
        }
    }

    public void onChunkUnloaded(LevelChunk chunk, ClientLevel level) {
        if (currentLevel == level && loadedChunks.remove(chunk.getPos().toLong(), chunk) && active) {
            synchronized (pendingBlockLock) {
                pendingBlocks.forgetChunk(chunk.getPos().toLong());
                pendingChunkUnloads.enqueue(chunk.getPos().toLong());
            }
        }
        if (chunk != null) {
            chunkEmitters.remove(chunk.getPos().toLong());
        }
    }

    public void onBlockChanged(ClientLevel level, BlockPos pos) {
        if (!active || level != currentLevel || pos == null) {
            return;
        }
        synchronized (pendingBlockLock) {
            long chunk = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
            if (active && currentLevel == level && loadedChunks.containsKey(chunk)) {
                pendingBlocks.add(pos.asLong(), chunk);
            }
        }
    }

    public void tickClient(ClientLevel level) {
        ensureLevel(level);
        refreshActiveState(LuxAddonConfig.get(), false, false);
        if (!active) {
            return;
        }
        ensureWorkerStarted();
        if (hasAnyPendingWork()) {
            signalWorker();
        }

        flushDirtySections(Minecraft.getInstance(), 8);
    }

    private void refreshActiveState(LuxAddonConfig cfg, boolean repropagate, boolean rebuild) {
        // Baked vertex tint is independent of the deferred framebuffer pass. A shader pack that
        // uses terrain vertex RGB can retain static color without letting Lux touch its targets.
        boolean enabled = cfg.coloredLightEnabled && ModCompat.isLivingHorizonsActive()
                && (!ModCompat.isExternalShaderPackActive()
                    || (cfg.shaderPackStaticColoredLight && ModCompat.isEmbeddiumLoaded()));
        boolean changed = active != enabled;
        if (changed || repropagate) {
            clearLighting();
            active = enabled;
            if (enabled) {
                pendingChunkScans.addAll(loadedChunks.values());
            }
        }
        if ((changed && !enabled) || (!changed && enabled && (rebuild || repropagate))) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.levelRenderer != null) {
                mc.levelRenderer.allChanged();
            }
        }
    }

    private void ensureWorkerStarted() {
        if (workerThread != null) {
            return;
        }
        synchronized (this) {
            if (workerThread != null) {
                return;
            }
            Thread t = new Thread(this::runWorkerLoop, "LHLux-ColoredLight-Worker");
            t.setDaemon(true);
            t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
            t.start();
            workerThread = t;
        }
    }

    private void signalWorker() {
        if (workerThread != null && workSignal.availablePermits() == 0) {
            workSignal.release();
        }
    }

    private boolean hasAnyPendingWork() {
        if (!pendingChunkScans.isEmpty()) {
            return true;
        }
        synchronized (pendingBlockLock) {
            if (pendingBlocks.hasUpdates() || pendingBlocks.hasInvalidChunks() || !pendingChunkUnloads.isEmpty()) {
                return true;
            }
        }
        if (propagatorLock.tryLock()) {
            try {
                return propagator.hasPendingWork();
            } finally {
                propagatorLock.unlock();
            }
        }
        return true;
    }

    private void runWorkerLoop() {
        while (true) {
            try {
                workSignal.acquire();
            } catch (InterruptedException ignored) {
                continue;
            }
            int generation = levelGeneration.get();
            ClientLevel level = currentLevel;
            if (level != null && active) {
                processWorkerBatch(level, generation, LuxAddonConfig.get());
            }
        }
    }

    private void processWorkerBatch(ClientLevel level, int generation, LuxAddonConfig cfg) {
        // One bounded batch per client tick. Do not self-schedule while the CPU is meshing.
        // Recompute completed propagation before seeding more chunks to avoid flooding the queue.
        propagatorLock.lock();
        try {
            if (levelGeneration.get() != generation || currentLevel != level || !active) {
                return;
            }
            ColoredLightStorage batchStorage = storage;
            if (pendingResetClear) {
                propagator.clear();
                pendingResetClear = false;
            }
            workerDirty.clear();
            LevelBlockQuery query = new LevelBlockQuery(level);
            long deadline = System.nanoTime() + 3_000_000L;
            for (int i = 0; i < cfg.coloredLightUpdatesPerTick
                    && levelGeneration.get() == generation && System.nanoTime() < deadline; i++) {
                long packed;
                boolean unload;
                synchronized (pendingBlockLock) {
                    if (levelGeneration.get() != generation) {
                        return;
                    }
                    unload = !pendingChunkUnloads.isEmpty();
                    if (unload) {
                        packed = pendingChunkUnloads.dequeueLong();
                    } else if (!pendingBlocks.hasInvalidChunks() && pendingBlocks.hasUpdates()) {
                        packed = pendingBlocks.takeUpdate();
                    } else {
                        break;
                    }
                }
                if (unload) {
                    invalidateChunkLight(batchStorage, level, packed);
                } else if (level.getChunkSource().getChunkNow(BlockPos.getX(packed) >> 4, BlockPos.getZ(packed) >> 4) != null) {
                    handleBlockUpdateLocked(batchStorage, query, packed);
                }
            }

            // At most one recovery scan per batch. Drain old propagation before invalidating
            // another chunk so repeated bursts cannot grow a second unbounded work queue.
            if (!propagator.hasPendingWork() && System.nanoTime() < deadline) {
                LevelChunk invalidated = null;
                synchronized (pendingBlockLock) {
                    if (levelGeneration.get() != generation) {
                        return;
                    }
                    if (pendingBlocks.hasInvalidChunks()) {
                        invalidated = loadedChunks.get(pendingBlocks.takeInvalidChunk());
                    }
                }
                if (invalidated != null) {
                    long chunkKey = invalidated.getPos().toLong();
                    invalidateChunkLight(batchStorage, level, chunkKey);
                    if (loadedChunks.get(chunkKey) == invalidated) {
                        scanChunkEmitters(batchStorage, invalidated);
                        changeChunkBoundary(batchStorage, level, invalidated.getPos().x, invalidated.getPos().z, true);
                    }
                }
            }
            while (!propagator.hasPendingWork() && System.nanoTime() < deadline) {
                LevelChunk chunk;
                synchronized (pendingBlockLock) {
                    if (levelGeneration.get() != generation) {
                        return;
                    }
                    chunk = pendingChunkScans.poll();
                }
                if (chunk == null) {
                    break;
                }
                if (loadedChunks.get(chunk.getPos().toLong()) == chunk) {
                    scanChunkEmitters(batchStorage, chunk);
                    changeChunkBoundary(batchStorage, level, chunk.getPos().x, chunk.getPos().z, true);
                }
            }
            int remaining = Math.min(4096, cfg.coloredLightUpdatesPerTick * 32);
            while (remaining > 0 && propagator.hasPendingWork()
                    && levelGeneration.get() == generation && System.nanoTime() < deadline) {
                int steps = propagator.propagate(batchStorage, query, Math.min(remaining, 256), this::markDirty);
                remaining -= steps;
            }
            synchronized (dirtyLock) {
                if (levelGeneration.get() == generation) {
                    dirtySectionsForRender.addAll(workerDirty);
                }
            }
        } catch (RuntimeException e) {
            if (!loggedWorkerFailure) {
                loggedWorkerFailure = true;
                LivingHorizonsLuxMod.LOGGER.warn("Colored light propagation failed", e);
            }
        } finally {
            propagatorLock.unlock();
        }
    }

    private void invalidateChunkLight(ColoredLightStorage storage, ClientLevel level, long chunk) {
        int x = ChunkPos.getX(chunk), z = ChunkPos.getZ(chunk);
        changeChunkBoundary(storage, level, x, z, false);
        int minY = level.getMinSection(), maxY = level.getMaxSection();
        for (int sy = minY; sy < maxY; sy++) {
            if (storage.hasSection(SectionPos.asLong(x, sy, z))) {
                markDirty(x, sy, z);
                markDirty(x - 1, sy, z);
                markDirty(x + 1, sy, z);
                markDirty(x, sy, z - 1);
                markDirty(x, sy, z + 1);
            }
        }
        storage.removeChunk(x, z, minY, maxY - 1);
        chunkEmitters.remove(chunk);
    }

    private void markDirty(int sx, int sy, int sz) {
        workerDirty.add(SectionPos.asLong(sx, sy, sz));
    }

    private void scanChunkEmitters(ColoredLightStorage storage, LevelChunk chunk) {
        // Reuse Forge's palette-filtered light-source scan and contextual emission lookup.
        chunk.findBlockLightSources((pos, state) -> {
            int emit = LightColorRegistry.getEmissionRgb4(state, chunk, pos);
            if (emit == 0) {
                return;
            }
            putEmitter(pos.asLong(), emit);
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            int prev = storage.getLight(x, y, z);
            int merged = Rgb4Color.componentMax(prev, emit);
            if (merged != prev) {
                storage.setLight(x, y, z, merged);
                propagator.enqueueIncrease(x, y, z, merged);
                ColoredLightPropagator.markSectionAndBorders(this::markDirty, x, y, z);
            }
        });
    }

    private void changeChunkBoundary(ColoredLightStorage storage, ClientLevel level, int chunkX, int chunkZ,
                                     boolean entering) {
        // On load, introduce existing light from the neighboring face into the new chunk.
        // On unload, propagate darkness from the old face so neighbors don't retain ghost light.
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            int dx = direction.getStepX(), dz = direction.getStepZ();
            int sampleChunkX = chunkX + (entering ? dx : 0), sampleChunkZ = chunkZ + (entering ? dz : 0);
            int sideX = entering ? -dx : dx, sideZ = entering ? -dz : dz;
            int baseX = (sampleChunkX << 4) + (sideX > 0 ? 15 : 0);
            int baseZ = (sampleChunkZ << 4) + (sideZ > 0 ? 15 : 0);
            for (int sy = level.getMinSection(); sy < level.getMaxSection(); sy++) {
                if (!storage.hasSection(SectionPos.asLong(sampleChunkX, sy, sampleChunkZ))) {
                    continue;
                }
                for (int y = sy << 4; y < ((sy + 1) << 4); y++) {
                    for (int offset = 0; offset < 16; offset++) {
                        int x = baseX + (dx == 0 ? offset : 0), z = baseZ + (dz == 0 ? offset : 0);
                        int value = storage.getLight(x, y, z);
                        if (Rgb4Color.maxComponent(value) > 1) {
                            if (entering) {
                                propagator.enqueueIncrease(x, y, z, value);
                            } else {
                                propagator.enqueueDecrease(x, y, z, value);
                            }
                        }
                    }
                }
            }
        }
    }

    private void handleBlockUpdateLocked(ColoredLightStorage storage, LevelBlockQuery query, long packedPos) {
        int x = BlockPos.getX(packedPos);
        int y = BlockPos.getY(packedPos);
        int z = BlockPos.getZ(packedPos);
        int prev = storage.getLight(x, y, z);
        BlockState state = query.getState(x, y, z);
        int emit = query.getEmissionRgb4(x, y, z);

        if (prev != 0 && prev != emit) {
            storage.setLight(x, y, z, 0);
            propagator.enqueueDecrease(x, y, z, prev);
        }
        if (emit != 0) {
            putEmitter(packedPos, emit);
            storage.setLight(x, y, z, emit);
            propagator.enqueueIncrease(x, y, z, emit);
        } else {
            removeEmitter(packedPos);
            if (!state.canOcclude()) {
                // Re-seed from real source positions; queueing the newly empty position cannot
                // work because the propagator deliberately reads the current value from storage.
                propagator.reseedFromNeighbors(storage, x, y, z);
            }
        }
        if (prev != 0 || emit != 0) {
            ColoredLightPropagator.markSectionAndBorders(this::markDirty, x, y, z);
        }
    }

    private void flushDirtySections(Minecraft mc, int maxSections) {
        if (mc.levelRenderer == null) {
            return;
        }
        long[] toRebuild;
        synchronized (dirtyLock) {
            if (dirtySectionsForRender.isEmpty()) {
                return;
            }
            int count = Math.min(maxSections, dirtySectionsForRender.size());
            toRebuild = new long[count];
            var it = dirtySectionsForRender.iterator();
            for (int i = 0; i < count && it.hasNext(); i++) {
                toRebuild[i] = it.nextLong();
                it.remove();
            }
        }
        for (long key : toRebuild) {
            mc.levelRenderer.setSectionDirty(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key));
        }
    }

    /**
     * Samples the RGB color tint multiplier for a vertex/block position.
     * Safe to call from Embeddium chunk meshing worker threads.
     */
    public void sampleTintMultiplier(BlockPos pos, Direction face, int blockLight, int skyLight, float[] outRgb) {
        calculateTint(isActive() && blockLight > 0 ? samplePackedTint(pos, face) : 0,
                blockLight, skyLight, outRgb);
    }

    public int samplePackedTint(BlockPos pos, Direction face) {
        ColoredLightStorage current = storage;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        int packed = current.getLight(x, y, z);
        if (packed == 0 && face != null) {
            // Solid surfaces receive color from the adjacent air on the face's own side.
            return current.getLight(x + face.getStepX(), y + face.getStepY(), z + face.getStepZ());
        }
        return packed;
    }

    private static void calculateTint(int packed, int blockLight, int skyLight, float[] outRgb) {
        if (packed == 0 || blockLight <= 0) {
            outRgb[0] = outRgb[1] = outRgb[2] = 1.0f;
            return;
        }
        Rgb4Color.toNormalizedTint(packed, outRgb);
        // Weight tint by block-light share vs sky-light with user-configurable daytime boost
        LuxAddonConfig cfg = LuxAddonConfig.get();
        float bNorm = blockLight / 15.0f;
        float sNorm = skyLight / 15.0f;
        float skySuppression = 2.60f * (1.0f - cfg.coloredLightDaytimeBoost * 0.72f);
        float blockShare = Math.min(1.0f, (bNorm * bNorm) / (bNorm * bNorm + sNorm * sNorm * skySuppression + 0.03f));
        float mixAmount = Math.min(0.88f, cfg.coloredLightSaturation * blockShare);

        outRgb[0] = 1.0f + (outRgb[0] - 1.0f) * mixAmount;
        outRgb[1] = 1.0f + (outRgb[1] - 1.0f) * mixAmount;
        outRgb[2] = 1.0f + (outRgb[2] - 1.0f) * mixAmount;
    }

    @FunctionalInterface
    public interface EmitterConsumer {
        void accept(double wx, double wy, double wz, int rgb4, double distSq);
    }

    private void putEmitter(long packedPos, int emit) {
        long ck = ChunkPos.asLong(BlockPos.getX(packedPos) >> 4, BlockPos.getZ(packedPos) >> 4);
        Long2IntOpenHashMap bucket = chunkEmitters.computeIfAbsent(ck, k -> new Long2IntOpenHashMap());
        synchronized (bucket) {
            bucket.put(packedPos, emit);
        }
    }

    private void removeEmitter(long packedPos) {
        long ck = ChunkPos.asLong(BlockPos.getX(packedPos) >> 4, BlockPos.getZ(packedPos) >> 4);
        Long2IntOpenHashMap bucket = chunkEmitters.get(ck);
        if (bucket != null) {
            synchronized (bucket) {
                bucket.remove(packedPos);
            }
        }
    }

    public void collectNearbyEmitters(double camX, double camY, double camZ, double maxDistSq, EmitterConsumer consumer) {
        if (!isActive() || chunkEmitters.isEmpty()) {
            return;
        }
        double radius = Math.sqrt(maxDistSq);
        int minCx = ((int) Math.floor(camX - radius)) >> 4;
        int maxCx = ((int) Math.floor(camX + radius)) >> 4;
        int minCz = ((int) Math.floor(camZ - radius)) >> 4;
        int maxCz = ((int) Math.floor(camZ + radius)) >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                Long2IntOpenHashMap bucket = chunkEmitters.get(ChunkPos.asLong(cx, cz));
                if (bucket == null) {
                    continue;
                }
                synchronized (bucket) {
                    if (bucket.isEmpty()) {
                        continue;
                    }
                    for (Long2IntMap.Entry entry : bucket.long2IntEntrySet()) {
                        long packed = entry.getLongKey();
                        double wx = BlockPos.getX(packed) + 0.5;
                        double wy = BlockPos.getY(packed) + 0.5;
                        double wz = BlockPos.getZ(packed) + 0.5;
                        double dx = wx - camX;
                        double dy = wy - camY;
                        double dz = wz - camZ;
                        double distSq = dx * dx + dy * dy + dz * dz;
                        if (distSq <= maxDistSq) {
                            consumer.accept(wx, wy, wz, entry.getIntValue(), distSq);
                        }
                    }
                }
            }
        }
    }

    public static int multiplyAbgrColor(int abgr, float rMul, float gMul, float bMul) {
        int a = (abgr >>> 24) & 0xFF;
        int b = (abgr >>> 16) & 0xFF;
        int g = (abgr >>> 8) & 0xFF;
        int r = abgr & 0xFF;

        int nr = Math.min(255, Math.max(0, Math.round(r * rMul)));
        int ng = Math.min(255, Math.max(0, Math.round(g * gMul)));
        int nb = Math.min(255, Math.max(0, Math.round(b * bMul)));
        return (a << 24) | (nb << 16) | (ng << 8) | nr;
    }

    public static int packClientBlockTint(int rgb4, int packedLight, int abgrColor) {
        int blockLight = (packedLight >>> 4) & 0xF;
        int skyLight = (packedLight >>> 20) & 0xF;
        if (rgb4 == 0 || blockLight <= 0) {
            return abgrColor;
        }
        float[] mul = SCRATCH_RGB.get();
        calculateTint(rgb4, blockLight, skyLight, mul);
        return multiplyAbgrColor(abgrColor, mul[0], mul[1], mul[2]);
    }

    public ColoredLightStorage storageForTest() {
        return storage;
    }

    private void ensureLevel(ClientLevel level) {
        if (currentLevel != level) {
            reset();
            currentLevel = level;
        }
    }

    public void reset() {
        clearLighting();
        loadedChunks.clear();
        currentLevel = null;
    }

    private void clearLighting() {
        active = false;
        levelGeneration.incrementAndGet();
        storage = new ColoredLightStorage();
        if (propagatorLock.tryLock()) {
            try {
                propagator.clear();
                pendingResetClear = false;
            } finally {
                propagatorLock.unlock();
            }
        } else {
            // The old worker can finish on its previous storage; reset its queues before
            // consuming any of the new world's updates.
            pendingResetClear = true;
        }
        synchronized (pendingBlockLock) {
            pendingBlocks.clear();
            pendingChunkUnloads.clear();
            pendingChunkScans.clear();
        }
        synchronized (dirtyLock) {
            dirtySectionsForRender.clear();
        }
        chunkEmitters.clear();
    }

    /**
     * Thread-safe, section-cached BlockQuery operating directly on loaded {@link LevelChunkSection}s
     * without triggering chunk loads or main-thread level queries.
     */
    private static final class LevelBlockQuery implements ColoredLightPropagator.BlockQuery {
        private final ClientLevel level;
        private final int minBuildY;
        private final int maxBuildY;
        private final int minSection;
        private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        private int lastChunkX = Integer.MIN_VALUE;
        private int lastChunkZ = Integer.MIN_VALUE;
        private LevelChunk lastChunk;
        private int lastSecY = Integer.MIN_VALUE;
        private LevelChunkSection lastSection;
        private int lastBlockX = Integer.MIN_VALUE;
        private int lastBlockY = Integer.MIN_VALUE;
        private int lastBlockZ = Integer.MIN_VALUE;
        private BlockState lastState;

        private LevelBlockQuery(ClientLevel level) {
            this.level = level;
            this.minBuildY = level.getMinBuildHeight();
            this.maxBuildY = level.getMaxBuildHeight();
            this.minSection = level.getMinSection();
        }

        BlockState getState(int x, int y, int z) {
            if (lastState != null && x == lastBlockX && y == lastBlockY && z == lastBlockZ) {
                return lastState;
            }
            int cx = x >> 4;
            int cz = z >> 4;
            if (cx != lastChunkX || cz != lastChunkZ) {
                lastChunkX = cx;
                lastChunkZ = cz;
                lastChunk = level.getChunkSource().getChunkNow(cx, cz);
                lastSecY = Integer.MIN_VALUE;
                lastSection = null;
            }
            BlockState state;
            if (lastChunk == null) {
                state = Blocks.AIR.defaultBlockState();
            } else {
                int sy = y >> 4;
                if (sy != lastSecY) {
                    lastSecY = sy;
                    int idx = sy - minSection;
                    LevelChunkSection[] secs = lastChunk.getSections();
                    lastSection = (idx >= 0 && idx < secs.length) ? secs[idx] : null;
                }
                state = (lastSection == null || lastSection.hasOnlyAir())
                        ? Blocks.AIR.defaultBlockState()
                        : lastSection.getBlockState(x & 15, y & 15, z & 15);
            }
            lastBlockX = x;
            lastBlockY = y;
            lastBlockZ = z;
            lastState = state;
            return state;
        }

        @Override
        public boolean isOpaque(int x, int y, int z) {
            BlockState state = getState(x, y, z);
            if (lastChunk == null) {
                return true;
            }
            if (!state.canOcclude()) {
                return false;
            }
            try {
                return state.getLightBlock(level, mpos.set(x, y, z)) >= 15;
            } catch (Throwable ignored) {
                return true;
            }
        }

        @Override
        public int getEmissionRgb4(int x, int y, int z) {
            mpos.set(x, y, z);
            return LightColorRegistry.getEmissionRgb4(getState(x, y, z), level, mpos);
        }

        @Override
        public int getFilterRgb4(int x, int y, int z) {
            return LightColorRegistry.getFilterRgb4(getState(x, y, z));
        }

        @Override
        public int minY() {
            return minBuildY;
        }

        @Override
        public int maxY() {
            return maxBuildY;
        }
    }
}

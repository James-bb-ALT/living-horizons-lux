package dev.lhlux.particles;

import dev.lhlux.compat.WindIntegration;
import dev.lhlux.config.LuxAddonConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;

/**
 * Clean-room Visual Effects+ inspired ambient biome particle spawner.
 * Strictly restricted to lush caves, forests, jungles, swamps, and snowy regions
 * (zero particles in beaches, deserts, oceans, plains, or barren caves).
 */
public final class AmbientParticleSystem {

    private static final AmbientParticleSystem INSTANCE = new AmbientParticleSystem();

    private AmbientParticleSystem() {
    }

    public static AmbientParticleSystem get() {
        return INSTANCE;
    }

    public void tick(Minecraft mc) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.ambientParticlesEnabled) return;
        if (mc == null || mc.level == null || mc.player == null || mc.isPaused()) return;

        ClientLevel level = mc.level;
        RandomSource rng = level.getRandom();
        Vec3 playerPos = mc.player.position();
        boolean isNight = level.getDayTime() % 24000L > 13000L && level.getDayTime() % 24000L < 23000L;
        boolean raining = level.isRaining();

        int count = Math.max(1, Math.min(5, Math.round(cfg.ambientParticleDensity * 2.0f)));
        float wx = WindIntegration.getWindX() * WindIntegration.getWindStrength() * 0.04f;
        float wz = WindIntegration.getWindZ() * WindIntegration.getWindStrength() * 0.04f;

        for (int i = 0; i < count; i++) {
            double ox = (rng.nextDouble() - 0.5) * 26.0;
            double oy = (rng.nextDouble() - 0.35) * 12.0;
            double oz = (rng.nextDouble() - 0.5) * 26.0;
            double px = playerPos.x + ox;
            double py = playerPos.y + oy;
            double pz = playerPos.z + oz;

            BlockPos spawnPos = BlockPos.containing(px, py, pz);
            if (!level.getBlockState(spawnPos).isAir()) continue;

            Holder<Biome> biomeHolder = level.getBiome(spawnPos);
            Biome biome = biomeHolder.value();
            float temp = biome.getBaseTemperature();

            ParticleOptions particle = selectBiomeParticle(level, biomeHolder, temp, isNight, raining, rng);
            if (particle == null) continue;

            double vy = (temp < 0.15f) ? -0.025 : (rng.nextDouble() - 0.4) * 0.015;
            level.addParticle(particle, px, py, pz, wx, vy, wz);
        }
    }

    private static ParticleOptions selectBiomeParticle(
            ClientLevel level, Holder<Biome> biomeHolder, float temp, boolean isNight, boolean raining, RandomSource rng) {
        if (level.dimensionType().ultraWarm()) {
            return rng.nextFloat() < 0.65f ? ParticleTypes.ASH : ParticleTypes.WHITE_ASH;
        }

        // Exclude beaches, oceans, rivers, and arid biomes cleanly
        if (biomeHolder.is(BiomeTags.IS_BEACH)
                || biomeHolder.is(BiomeTags.IS_OCEAN)
                || biomeHolder.is(BiomeTags.IS_DEEP_OCEAN)
                || biomeHolder.is(BiomeTags.IS_RIVER)
                || biomeHolder.is(BiomeTags.IS_BADLANDS)) {
            return null;
        }

        String path = biomeHolder.unwrapKey()
                .map(k -> k.location().getPath())
                .orElse("");
        if (path.contains("desert") || path.contains("beach") || path.contains("stony_shore")) {
            return null;
        }

        // Lush caves: iconic floating spore/glow particles at any time
        if (path.contains("lush")) {
            return (isNight && rng.nextFloat() < 0.25f) ? ParticleTypes.GLOW : ParticleTypes.SPORE_BLOSSOM_AIR;
        }

        // Forests, jungles, swamps, mangrove, cherry groves
        boolean wooded = biomeHolder.is(BiomeTags.IS_FOREST)
                || biomeHolder.is(BiomeTags.IS_JUNGLE)
                || path.contains("swamp")
                || path.contains("mangrove")
                || path.contains("cherry")
                || path.contains("dark_forest")
                || path.contains("birch")
                || path.contains("oak");
        if (wooded) {
            if (isNight && !raining) {
                return rng.nextFloat() < 0.30f ? ParticleTypes.GLOW : ParticleTypes.SPORE_BLOSSOM_AIR;
            }
            if (!raining) {
                return rng.nextFloat() < 0.70f ? ParticleTypes.SPORE_BLOSSOM_AIR : ParticleTypes.MYCELIUM;
            }
            return null;
        }

        // Snowy cold peaks/tundra (excluding oceans/beaches above)
        if (temp < 0.15f && !path.contains("dripstone") && !path.contains("deep_dark")) {
            return ParticleTypes.SNOWFLAKE;
        }

        return null;
    }
}

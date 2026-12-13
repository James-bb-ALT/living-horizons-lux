package dev.lhlux.ambient;

import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Reinforces local biome ambience using vanilla particles. No worldgen overrides, mixins or post pass. */
public final class BiomeAmbientParticles {
    private static final RandomSource RANDOM = RandomSource.create();
    private static final BlockPos.MutableBlockPos PROBE = new BlockPos.MutableBlockPos();
    private static final DustParticleOptions PALE_POLLEN = dust(.92f, .80f, .43f, .55f);
    private static final DustParticleOptions PINK_POLLEN = dust(.91f, .55f, .68f, .53f);
    private static final DustParticleOptions EARTH_DUST = dust(.71f, .56f, .39f, .46f);
    private static final DustParticleOptions STONE_DUST = dust(.63f, .63f, .61f, .41f);
    private static final DustParticleOptions AUTUMN_FLECK = dust(.83f, .40f, .16f, .52f);

    private BiomeAmbientParticles() {}

    private static DustParticleOptions dust(float r, float g, float b, float scale) {
        return new DustParticleOptions(new Vector3f(r, g, b), scale);
    }

    public static void tick(Minecraft mc) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        ClientLevel level = mc.level;
        if (!cfg.biomeAmbientParticles || cfg.biomeAmbientDensity <= 0f || level == null || mc.isPaused()
                || mc.player == null || mc.player.isSpectator()
                || !level.dimensionType().hasSkyLight() || level.dimensionType().hasFixedTime()) return;
        ParticleStatus status = mc.options.particles().get();
        if (status == ParticleStatus.MINIMAL || RANDOM.nextFloat() >= BiomeParticleProfiles.ATTEMPT_CHANCE
                || !ModCompat.isLivingHorizonsActive()) return;

        Camera camera = mc.gameRenderer.getMainCamera();
        if (!camera.isInitialized()) return;
        Vec3 eye = camera.getPosition();
        double angle = RANDOM.nextDouble() * Math.PI * 2;
        double radius = Math.sqrt(4 + RANDOM.nextDouble() * 140);
        double x = eye.x + Math.cos(angle) * radius;
        double z = eye.z + Math.sin(angle) * radius;
        double y = eye.y - 1.8 + RANDOM.nextDouble() * 3.4;
        BlockPos pos = BlockPos.containing(x, y, z);
        if (level.isOutsideBuildHeight(pos) || !level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return;

        var state = level.getBlockState(pos);
        boolean underwater = state.getFluidState().is(FluidTags.WATER);
        if (!state.isAir() && (!underwater || !state.getCollisionShape(level, pos).isEmpty())) return;
        boolean surface = level.canSeeSky(pos);
        // A canopy can block line of sight without removing skylight; preserve surface ambience there.
        boolean underground = !surface && level.getBrightness(LightLayer.SKY, pos) == 0;
        boolean nearWater = underwater || level.getFluidState(PROBE.setWithOffset(pos, 0, -1, 0)).is(FluidTags.WATER)
                || level.getFluidState(PROBE.setWithOffset(pos, 0, -2, 0)).is(FluidTags.WATER);
        Holder<Biome> biome = level.getBiome(pos);
        var key = biome.unwrapKey();
        String path = key.isPresent() ? key.get().location().getPath() : "";
        Biome settings = biome.value();
        float temperature = settings.getBaseTemperature();
        boolean ocean = biome.is(BiomeTags.IS_OCEAN);
        boolean river = biome.is(BiomeTags.IS_RIVER);
        boolean beach = biome.is(BiomeTags.IS_BEACH);
        boolean mountain = biome.is(BiomeTags.IS_MOUNTAIN);
        boolean jungle = biome.is(BiomeTags.IS_JUNGLE);
        boolean forest = biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA);
        var style = BiomeParticleProfiles.choose(path, underground, underwater, nearWater, temperature < .15f,
                ocean, river, beach, mountain, jungle, forest, !settings.hasPrecipitation() && temperature > 1.0f);
        if (RANDOM.nextFloat() >= BiomeParticleProfiles.chance(style, cfg.biomeAmbientDensity,
                status == ParticleStatus.DECREASED, settings.getAmbientParticle().isPresent(),
                level.getRainLevel(1f), !underground && !underwater, nearWater)) return;

        boolean night = level.isNight();
        var effect = BiomeParticleProfiles.effect(style, night, nearWater,
                BiomeParticleProfiles.any(path, "sakura", "cherry", "pink"), RANDOM.nextFloat());
        if (effect == null) return;
        ParticleOptions particle = switch (effect) {
            case POLLEN -> PALE_POLLEN;
            case PINK_POLLEN -> PINK_POLLEN;
            case DUST -> style == BiomeParticleProfiles.Style.MINERAL_CAVE ? STONE_DUST : EARTH_DUST;
            case LEAF -> style == BiomeParticleProfiles.Style.AUTUMN ? AUTUMN_FLECK : ParticleTypes.FALLING_SPORE_BLOSSOM;
            case SPORE -> ParticleTypes.SPORE_BLOSSOM_AIR;
            case FIREFLY -> ParticleTypes.GLOW;
            case SNOW -> ParticleTypes.SNOWFLAKE;
            case ASH -> ParticleTypes.ASH;
            case UNDERWATER -> ParticleTypes.UNDERWATER;
            case BUBBLE -> ParticleTypes.BUBBLE;
            case GLINT -> ParticleTypes.GLOW;
        };
        level.addParticle(particle, x, y, z, (RANDOM.nextDouble() - .5) * .015, .006,
                (RANDOM.nextDouble() - .5) * .015);
    }
}

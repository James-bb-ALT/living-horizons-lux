package dev.lhlux.gui;

import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.config.LuxAddonConfig;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.io.File;

/**
 * Automated visual validation showcase runner.
 * Only active when JVM property -Dlhlux.showcase=true is explicitly passed.
 * Captures 11 HUD-free screenshots covering CSM shadows, all cloud styles (Cirrus, Volumetric 3D,
 * Blocky Rounded, Blocky Voxel Flat Low-Res, Multi-Layer Stratocloud), Biome Fog, Water Caustics,
 * AstroSky, and live colored light placement propagation timing.
 */
public final class LuxShowcaseRunner {

    private static final boolean ENABLED = Boolean.getBoolean("lhlux.showcase");
    private static boolean worldCreateTriggered = false;
    private static boolean arenaBuilt = false;
    private static int tickCounter = 0;
    private static int step = 0;
    private static boolean finished = false;
    private static long lightPlacedNanos = 0L;

    private LuxShowcaseRunner() {
    }

    public static boolean isEnabled() {
        return ENABLED;
    }

    public static void tick(Minecraft mc) {
        if (!ENABLED || finished || mc == null) {
            return;
        }
        if (mc.level == null) {
            if (!worldCreateTriggered && mc.screen instanceof TitleScreen) {
                worldCreateTriggered = true;
                LivingHorizonsLuxMod.LOGGER.info("[LH:Lux Showcase] Creating clean vanilla Creative world for visual showcase...");
                mc.createWorldOpenFlows().createFreshLevel(
                        "lhlux_showcase",
                        new LevelSettings("LH Lux Showcase", GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                        new WorldOptions(123456789L, true, false),
                        WorldPresets::createNormalWorldDimensions
                );
            }
            return;
        }
        if (mc.player == null) {
            return;
        }
        if (mc.screen != null) {
            mc.setScreen(null);
        }

        mc.options.tutorialStep = TutorialSteps.NONE;
        mc.getToasts().clear();
        mc.options.hideGui = true;
        mc.options.cloudStatus().set(CloudStatus.OFF);

        tickCounter++;
        if (tickCounter == 70 && !arenaBuilt) {
            arenaBuilt = true;
            buildShowcaseArena(mc.player);
            return;
        }
        if (tickCounter < 120) {
            return;
        }

        int stepTick = (tickCounter - 120) % 50;
        LocalPlayer p = mc.player;
        LuxAddonConfig cfg = LuxAddonConfig.get();

        // Capture step 10 ("after light placement") just 5 ticks after /setblock to prove instant propagation!
        int captureTick = (step == 10) ? 10 : 40;

        if (stepTick == 0) {
            applySceneSetup(mc, p, cfg, step);
        } else if (stepTick == captureTick) {
            String fileName = sceneFileName(step);
            if (fileName != null) {
                capture(mc, fileName);
                if (step == 10 && lightPlacedNanos > 0L) {
                    long elapsedMs = (System.nanoTime() - lightPlacedNanos) / 1_000_000L;
                    LivingHorizonsLuxMod.LOGGER.info("[LH:Lux Showcase] Colored light propagation captured in {}ms after /setblock!", elapsedMs);
                }
            }
            step++;
            if (step >= 11) {
                finished = true;
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                LivingHorizonsLuxMod.LOGGER.info("[LH:Lux Showcase] All 11 showcase screenshots captured! Stopping client.");
                mc.stop();
            }
        }
    }

    private static void buildShowcaseArena(LocalPlayer p) {
        runCmd(p, "tp @s 0 112 0");
        runCmd(p, "fill -14 109 -14 14 111 14 minecraft:smooth_sandstone");
        runCmd(p, "fill -14 112 -14 14 128 14 minecraft:air");
        runCmd(p, "fill 3 112 4 4 118 5 minecraft:stone_bricks");
        runCmd(p, "fill -10 109 2 -2 109 10 minecraft:sandstone");
        runCmd(p, "fill -10 110 2 -2 111 10 minecraft:water");
        runCmd(p, "fill -11 111 1 -1 111 1 minecraft:stone_bricks");
        runCmd(p, "fill -11 111 11 -1 111 11 minecraft:stone_bricks");
        runCmd(p, "tp @s 0 112 0");
    }

    private static void applySceneSetup(Minecraft mc, LocalPlayer p, LuxAddonConfig cfg, int idx) {
        cfg.showF3Debug = false;
        mc.options.cloudStatus().set(CloudStatus.OFF);
        switch (idx) {
            case 0 -> {
                // 01: CSM Shadows (dry sandstone terrace, third-person player + pillar shadows)
                runCmd(p, "weather clear");
                runCmd(p, "time set 10500");
                runCmd(p, "tp @s 7 112 0");
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                p.setXRot(20.0f);
                p.setYRot(125.0f);
                cfg.csmEnabled = true;
                cfg.shadowStrength = 0.88f;
                cfg.shadowResolution = 2048;
                cfg.shadowBias = 1.0f;
                cfg.shadowNormalBias = 0.06f;
                cfg.shadowSoftness = 1.15f;
                cfg.playerSelfShadowEnabled = true;
                cfg.cloudStyle = "off";
                cfg.biomeFogEnabled = false;
                cfg.astroSkyEnabled = false;
                cfg.gpuWaterCausticsEnabled = false;
                cfg.colorGradingEnabled = true;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 1 -> {
                // 02: Cirrus Flat Clouds (Volumetric OFF, Cirrus only)
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                runCmd(p, "time set 3000");
                runCmd(p, "tp @s 0 112 0");
                p.setXRot(-26.0f);
                p.setYRot(0.0f);
                cfg.cloudStyle = "cirrus_flat";
                cfg.cloudVolumetricEnabled = false;
                cfg.cloudResolutionScale = 1.0f;
                cfg.cloudLayers = 4;
                cfg.cloudDensity = 1.35f;
                cfg.cloudCoverage = 0.68f;
                cfg.cirrusEnabled = true;
                cfg.cirrusDensity = 1.25f;
                cfg.stratusEnabled = false;
                cfg.cumulusEnabled = false;
                cfg.biomeFogEnabled = false;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 2 -> {
                // 03: Immersive VFX 3D Volumetric Cumulus (Full res, 24 steps)
                runCmd(p, "time set 3000");
                runCmd(p, "tp @s 0 112 0");
                p.setXRot(-26.0f);
                p.setYRot(0.0f);
                cfg.cloudStyle = "volumetric_depth";
                cfg.cloudVolumetricEnabled = true;
                cfg.cloudResolutionScale = 1.0f;
                cfg.cloudQualitySteps = 24;
                cfg.cloudLayers = 3;
                cfg.cloudDepth = 2.0f;
                cfg.cloudDensity = 1.40f;
                cfg.cloudCoverage = 0.68f;
                cfg.cumulusEnabled = true;
                cfg.cumulusDensity = 1.35f;
                cfg.stratusEnabled = false;
                cfg.cirrusEnabled = false;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 3 -> {
                // 04: Blocky Rounded Voxel Clouds (SDF rounded corners, 3D Volumetric ON)
                runCmd(p, "time set 3000");
                runCmd(p, "tp @s 0 112 0");
                p.setXRot(-26.0f);
                p.setYRot(0.0f);
                cfg.cloudStyle = "blocky_rounded";
                cfg.cloudVolumetricEnabled = true;
                cfg.cloudResolutionScale = 0.85f;
                cfg.cloudQualitySteps = 18;
                cfg.cloudDepth = 1.8f;
                cfg.cloudDensity = 1.30f;
                cfg.cloudCoverage = 0.62f;
                cfg.cumulusEnabled = true;
                cfg.cumulusDensity = 1.30f;
                cfg.stratusEnabled = false;
                cfg.cirrusEnabled = false;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 4 -> {
                // 05: Blocky Voxel Flat Low-Res (Volumetric OFF, 50% res — ultra light preset)
                runCmd(p, "time set 3000");
                runCmd(p, "tp @s 0 112 0");
                p.setXRot(-26.0f);
                p.setYRot(0.0f);
                cfg.cloudStyle = "blocky_voxel";
                cfg.cloudVolumetricEnabled = false;
                cfg.cloudResolutionScale = 0.50f;
                cfg.cloudDensity = 1.25f;
                cfg.cloudCoverage = 0.62f;
                cfg.cumulusEnabled = true;
                cfg.cumulusDensity = 1.25f;
                cfg.cirrusEnabled = false;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 5 -> {
                // 06: Multi-Layer Hybrid Sunset (Cumulus + Stratocloud + Cirrus all active)
                runCmd(p, "time set 12550");
                runCmd(p, "tp @s 0 112 0");
                p.setXRot(-14.0f);
                p.setYRot(90.0f);
                cfg.cloudStyle = "hybrid";
                cfg.cloudVolumetricEnabled = true;
                cfg.cloudResolutionScale = 0.85f;
                cfg.cloudQualitySteps = 20;
                cfg.cloudLayers = 4;
                cfg.cloudDepth = 1.8f;
                cfg.cloudDensity = 1.35f;
                cfg.cloudSunlightScattering = 1.6f;
                cfg.cumulusEnabled = true;
                cfg.cumulusDensity = 1.25f;
                cfg.stratusEnabled = true;
                cfg.stratusDensity = 1.15f;
                cfg.cirrusEnabled = true;
                cfg.cirrusDensity = 1.20f;
                cfg.biomeFogEnabled = true;
                cfg.biomeFogDensity = 1.15f;
                cfg.biomeFogSunScattering = 1.5f;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 6 -> {
                // 07: Biome Fog Atmosphere + VFX+ Particles
                runCmd(p, "time set 1000");
                runCmd(p, "tp @s 0 112 -12");
                p.setXRot(8.0f);
                p.setYRot(180.0f);
                cfg.cloudStyle = "hybrid";
                cfg.cloudResolutionScale = 0.75f;
                cfg.biomeFogEnabled = true;
                cfg.biomeFogDensity = 1.45f;
                cfg.biomeFogHeightFalloff = 0.85f;
                cfg.biomeFogSunScattering = 1.3f;
                cfg.ambientParticlesEnabled = true;
                cfg.ambientParticleDensity = 2.0f;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 7 -> {
                // 08: GPU Water Caustics & Rain Ripples
                runCmd(p, "time set 4000");
                runCmd(p, "weather rain");
                runCmd(p, "tp @s -6 114 0");
                p.setXRot(36.0f);
                p.setYRot(0.0f);
                cfg.gpuWaterCausticsEnabled = true;
                cfg.gpuWaterCausticsStrength = 1.25f;
                cfg.biomeFogEnabled = true;
                cfg.biomeFogDensity = 0.75f;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 8 -> {
                // 09: AstroCraft Night Sky
                runCmd(p, "weather clear");
                runCmd(p, "time set 18000");
                runCmd(p, "tp @s 0 112 0");
                p.setXRot(-22.0f);
                p.setYRot(-35.0f);
                cfg.cloudStyle = "off";
                cfg.biomeFogEnabled = false;
                cfg.astroSkyEnabled = true;
                cfg.astroStarBrightness = 1.65f;
                cfg.astroNebulaIntensity = 1.45f;
                cfg.astroShootingStarsEnabled = true;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 9 -> {
                // 10: Night BEFORE placing colored lights (dark baseline)
                runCmd(p, "time set 18000");
                runCmd(p, "tp @s 0 112 -2");
                runCmd(p, "setblock 2 112 3 minecraft:air");
                runCmd(p, "setblock -2 112 3 minecraft:air");
                runCmd(p, "setblock 0 112 4 minecraft:air");
                runCmd(p, "setblock 2 112 5 minecraft:air");
                p.setXRot(14.0f);
                p.setYRot(0.0f);
                cfg.coloredLightEnabled = true;
                cfg.gpuDynamicColoredLights = true;
                cfg.coloredLightIntensity = 1.45f;
                cfg.coloredLightRefreshInterval = 1;
                cfg.bloomEnabled = true;
                cfg.bloomStrength = 0.70f;
                cfg.colorGradingEnabled = true;
                cfg.astroSkyEnabled = true;
                LivingHorizonsLuxMod.onConfigChanged();
            }
            case 10 -> {
                // 11: Live Placement of Colored Lights -> captured ~10 ticks later to verify speed & propagation!
                lightPlacedNanos = System.nanoTime();
                runCmd(p, "setblock 2 112 3 minecraft:soul_lantern");
                runCmd(p, "setblock -2 112 3 minecraft:shroomlight");
                runCmd(p, "setblock 0 112 4 minecraft:sea_lantern");
                runCmd(p, "setblock 2 112 5 minecraft:redstone_torch");
            }
            default -> {
            }
        }
    }

    private static String sceneFileName(int idx) {
        return switch (idx) {
            case 0 -> "01_shadows_csm_day.png";
            case 1 -> "02_clouds_cirrus_flat.png";
            case 2 -> "03_clouds_volumetric_3d.png";
            case 3 -> "04_clouds_blocky_rounded_3d.png";
            case 4 -> "05_clouds_blocky_flat_lowres.png";
            case 5 -> "06_clouds_multilayer_sunset.png";
            case 6 -> "07_biome_fog_atmosphere.png";
            case 7 -> "08_water_caustics_rain_ripples.png";
            case 8 -> "09_astro_sky_night.png";
            case 9 -> "10_light_prop_before.png";
            case 10 -> "11_light_prop_after_instant.png";
            default -> null;
        };
    }

    private static void runCmd(LocalPlayer p, String cmd) {
        if (p.connection != null) {
            p.connection.sendCommand(cmd);
        }
    }

    private static void capture(Minecraft mc, String fileName) {
        File dir = new File(mc.gameDirectory, "screenshots/showcase");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        Screenshot.grab(dir, fileName, mc.getMainRenderTarget(),
                msg -> LivingHorizonsLuxMod.LOGGER.info("[LH:Lux Showcase] Saved {}: {}", fileName, msg.getString()));
    }
}

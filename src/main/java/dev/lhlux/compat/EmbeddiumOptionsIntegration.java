package dev.lhlux.compat;

import com.google.common.collect.ImmutableList;
import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.clouds.CloudStyle;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.framegen.FrameGenMode;
import dev.lhlux.post.UpscalerMode;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Function;
import me.jellysquid.mods.sodium.client.gui.options.OptionFlag;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpact;
import me.jellysquid.mods.sodium.client.gui.options.OptionImpl;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import me.jellysquid.mods.sodium.client.gui.options.control.ControlValueFormatter;
import me.jellysquid.mods.sodium.client.gui.options.control.CyclingControl;
import me.jellysquid.mods.sodium.client.gui.options.control.SliderControl;
import me.jellysquid.mods.sodium.client.gui.options.control.TickBoxControl;
import me.jellysquid.mods.sodium.client.gui.options.storage.OptionStorage;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.embeddedt.embeddium.api.OptionGUIConstructionEvent;
import org.embeddedt.embeddium.client.gui.options.OptionIdentifier;

/**
 * Adds "Living Horizons" and "LH: Lux" configuration pages directly inside Embeddium's Video Settings GUI.
 */
public final class EmbeddiumOptionsIntegration {
    private static boolean registered;

    private EmbeddiumOptionsIntegration() {
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        OptionGUIConstructionEvent.BUS.addListener(EmbeddiumOptionsIntegration::onOptionGuiConstruction);
    }

    private static void onOptionGuiConstruction(OptionGUIConstructionEvent event) {
        if (ModCompat.isLivingHorizonsLoaded()) {
            try {
                OptionPage lhPage = buildLivingHorizonsPage();
                if (lhPage != null) {
                    event.addPage(lhPage);
                }
            } catch (Throwable t) {
                LivingHorizonsLuxMod.LOGGER.warn("Failed to construct Living Horizons Embeddium options page", t);
            }
        }
        try {
            OptionPage luxPage = buildLuxPage();
            if (luxPage != null) {
                event.addPage(luxPage);
            }
        } catch (Throwable t) {
            LivingHorizonsLuxMod.LOGGER.warn("Failed to construct Living Horizons: Lux Embeddium options page", t);
        }
    }

    private static ResourceLocation optId(String path) {
        return ResourceLocation.fromNamespaceAndPath(LivingHorizonsLuxMod.MOD_ID, path.toLowerCase(Locale.ROOT));
    }

    private static OptionPage buildLuxPage() {
        OptionStorage<LuxAddonConfig> storage = new OptionStorage<>() {
            @Override
            public LuxAddonConfig getData() {
                return LuxAddonConfig.get();
            }

            @Override
            public void save() {
                LuxAddonConfig.save();
                LivingHorizonsLuxMod.onConfigChanged();
            }
        };

        List<OptionGroup> groups = new ArrayList<>();

        // 1. Colored Lighting
        groups.add(OptionGroup.createBuilder()
                .setId(optId("lux_colored_light"))
                .add(boolOpt(storage, "colored_light_enabled", "option.livinghorizons_lux.coloredLightEnabled", OptionImpact.LOW,
                        c -> c.coloredLightEnabled, (c, v) -> c.coloredLightEnabled = v, OptionFlag.REQUIRES_RENDERER_RELOAD))
                .add(boolOpt(storage, "gpu_dynamic_colored_lights", "option.livinghorizons_lux.gpuDynamicColoredLights", OptionImpact.LOW,
                        c -> c.gpuDynamicColoredLights, (c, v) -> c.gpuDynamicColoredLights = v))
                .add(boolOpt(storage, "gpu_compute_lighting", "option.livinghorizons_lux.gpuComputeLightingEnabled", OptionImpact.LOW,
                        c -> c.gpuComputeLightingEnabled, (c, v) -> c.gpuComputeLightingEnabled = v))
                .add(boolOpt(storage, "handheld_colored_light", "option.livinghorizons_lux.handheldColoredLight", OptionImpact.LOW,
                        c -> c.handheldColoredLight, (c, v) -> c.handheldColoredLight = v))
                .add(boolOpt(storage, "entity_item_colored_lights", "option.livinghorizons_lux.entityItemColoredLights", OptionImpact.LOW,
                        c -> c.entityItemColoredLights, (c, v) -> c.entityItemColoredLights = v))
                .add(pctSlider(storage, "colored_light_intensity", "option.livinghorizons_lux.coloredLightIntensity", 20, 200, 5,
                        c -> Math.round(c.coloredLightIntensity * 100f), (c, v) -> c.coloredLightIntensity = v / 100f))
                .add(pctSlider(storage, "colored_light_saturation", "option.livinghorizons_lux.coloredLightSaturation", 0, 150, 5,
                        c -> Math.round(c.coloredLightSaturation * 100f), (c, v) -> c.coloredLightSaturation = v / 100f,
                        OptionFlag.REQUIRES_RENDERER_RELOAD))
                .add(pctSlider(storage, "colored_light_daytime_boost", "option.livinghorizons_lux.coloredLightDaytimeBoost", 0, 100, 5,
                        c -> Math.round(c.coloredLightDaytimeBoost * 100f), (c, v) -> c.coloredLightDaytimeBoost = v / 100f,
                        OptionFlag.REQUIRES_RENDERER_RELOAD))
                .add(boolOpt(storage, "stained_glass_filtering", "option.livinghorizons_lux.stainedGlassFiltering", OptionImpact.LOW,
                        c -> c.stainedGlassFiltering, (c, v) -> c.stainedGlassFiltering = v, OptionFlag.REQUIRES_RENDERER_RELOAD))
                .add(boolOpt(storage, "auto_modded_emitter_colors", "option.livinghorizons_lux.autoModdedEmitterColors", OptionImpact.LOW,
                        c -> c.autoModdedEmitterColors, (c, v) -> c.autoModdedEmitterColors = v, OptionFlag.REQUIRES_RENDERER_RELOAD))
                .add(OptionImpl.createBuilder(int.class, storage)
                        .setId(optId("colored_light_refresh_interval"))
                        .setName(Component.translatable("option.livinghorizons_lux.coloredLightRefreshInterval"))
                        .setTooltip(Component.translatable("option.livinghorizons_lux.coloredLightRefreshInterval"))
                        .setControl(opt -> new SliderControl(opt, 1, 8, 1, ControlValueFormatter.number()))
                        .setBinding((c, v) -> c.coloredLightRefreshInterval = v,
                                c -> Math.max(1, Math.min(8, c.coloredLightRefreshInterval)))
                        .setImpact(OptionImpact.LOW)
                        .build())
                .build());

        // 1b. Clouds, Atmosphere & VFX+ Particles
        groups.add(OptionGroup.createBuilder()
                .setId(optId("lux_atmosphere_clouds"))
                .add(OptionImpl.createBuilder(CloudStyle.class, storage)
                        .setId(optId("cloud_style"))
                        .setName(Component.translatable("option.livinghorizons_lux.cloudStyle"))
                        .setTooltip(Component.translatable("option.livinghorizons_lux.cloudStyle"))
                        .setControl(opt -> new CyclingControl<>(opt, CloudStyle.class))
                        .setBinding((c, v) -> c.cloudStyle = v.getId(), LuxAddonConfig::getCloudStyleEnum)
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .add(pctSlider(storage, "cloud_resolution_scale", "option.livinghorizons_lux.cloudResolutionScale", 25, 100, 5,
                        c -> Math.round(c.cloudResolutionScale * 100f), (c, v) -> c.cloudResolutionScale = v / 100f))
                .add(boolOpt(storage, "cloud_volumetric_enabled", "option.livinghorizons_lux.cloudVolumetricEnabled", OptionImpact.MEDIUM,
                        c -> c.cloudVolumetricEnabled, (c, v) -> c.cloudVolumetricEnabled = v))
                .add(boolOpt(storage, "cumulus_enabled", "option.livinghorizons_lux.cumulusEnabled", OptionImpact.LOW,
                        c -> c.cumulusEnabled, (c, v) -> c.cumulusEnabled = v))
                .add(boolOpt(storage, "stratus_enabled", "option.livinghorizons_lux.stratusEnabled", OptionImpact.LOW,
                        c -> c.stratusEnabled, (c, v) -> c.stratusEnabled = v))
                .add(boolOpt(storage, "cirrus_enabled", "option.livinghorizons_lux.cirrusEnabled", OptionImpact.LOW,
                        c -> c.cirrusEnabled, (c, v) -> c.cirrusEnabled = v))
                .add(boolOpt(storage, "biome_fog_enabled", "option.livinghorizons_lux.biomeFogEnabled", OptionImpact.LOW,
                        c -> c.biomeFogEnabled, (c, v) -> c.biomeFogEnabled = v))
                .add(pctSlider(storage, "biome_fog_density", "option.livinghorizons_lux.biomeFogDensity", 0, 250, 5,
                        c -> Math.round(c.biomeFogDensity * 100f), (c, v) -> c.biomeFogDensity = v / 100f))
                .add(boolOpt(storage, "astro_sky_enabled", "option.livinghorizons_lux.astroSkyEnabled", OptionImpact.LOW,
                        c -> c.astroSkyEnabled, (c, v) -> c.astroSkyEnabled = v))
                .add(boolOpt(storage, "ambient_particles_enabled", "option.livinghorizons_lux.ambientParticlesEnabled", OptionImpact.LOW,
                        c -> c.ambientParticlesEnabled, (c, v) -> c.ambientParticlesEnabled = v))
                .add(pctSlider(storage, "ambient_particle_density", "option.livinghorizons_lux.ambientParticleDensity", 10, 250, 10,
                        c -> Math.round(c.ambientParticleDensity * 100f), (c, v) -> c.ambientParticleDensity = v / 100f))
                .build());

        // 2. Water & Post
        groups.add(OptionGroup.createBuilder()
                .setId(optId("lux_water_post"))
                .add(boolOpt(storage, "water_sun_glitter", "option.livinghorizons_lux.waterSunGlitterEnabled", OptionImpact.LOW,
                        c -> c.waterSunGlitterEnabled, (c, v) -> c.waterSunGlitterEnabled = v))
                .add(boolOpt(storage, "water_moon_glitter", "option.livinghorizons_lux.waterMoonGlitterEnabled", OptionImpact.LOW,
                        c -> c.waterMoonGlitterEnabled, (c, v) -> c.waterMoonGlitterEnabled = v))
                .add(boolOpt(storage, "water_caustics", "option.livinghorizons_lux.waterCausticsEnabled", OptionImpact.LOW,
                        c -> c.waterCausticsEnabled, (c, v) -> c.waterCausticsEnabled = v))
                .add(boolOpt(storage, "bloom_enabled", "option.livinghorizons_lux.bloomEnabled", OptionImpact.MEDIUM,
                        c -> c.bloomEnabled, (c, v) -> c.bloomEnabled = v))
                .add(pctSlider(storage, "bloom_strength", "option.livinghorizons_lux.bloomStrength", 0, 140, 5,
                        c -> Math.round(c.bloomStrength * 100f), (c, v) -> c.bloomStrength = v / 100f))
                .add(pctSlider(storage, "bloom_threshold", "option.livinghorizons_lux.bloomThreshold", 20, 120, 5,
                        c -> Math.round(c.bloomThreshold * 100f), (c, v) -> c.bloomThreshold = v / 100f))
                .add(boolOpt(storage, "rim_lighting", "option.livinghorizons_lux.rimLightingEnabled", OptionImpact.LOW,
                        c -> c.rimLightingEnabled, (c, v) -> c.rimLightingEnabled = v))
                .add(boolOpt(storage, "rgss_aa", "option.livinghorizons_lux.rgssAntialiasingEnabled", OptionImpact.LOW,
                        c -> c.rgssAntialiasingEnabled, (c, v) -> c.rgssAntialiasingEnabled = v))
                .build());

        // 2b. Color Grading
        groups.add(OptionGroup.createBuilder()
                .setId(optId("lux_color_grading"))
                .add(boolOpt(storage, "color_grading_enabled", "option.livinghorizons_lux.colorGradingEnabled", OptionImpact.LOW,
                        c -> c.colorGradingEnabled, (c, v) -> c.colorGradingEnabled = v))
                .add(pctSlider(storage, "grade_exposure", "option.livinghorizons_lux.gradeExposure", 50, 200, 5,
                        c -> Math.round(c.gradeExposure * 100f), (c, v) -> c.gradeExposure = v / 100f))
                .add(pctSlider(storage, "grade_contrast", "option.livinghorizons_lux.gradeContrast", 50, 160, 5,
                        c -> Math.round(c.gradeContrast * 100f), (c, v) -> c.gradeContrast = v / 100f))
                .add(pctSlider(storage, "grade_saturation", "option.livinghorizons_lux.gradeSaturation", 0, 180, 5,
                        c -> Math.round(c.gradeSaturation * 100f), (c, v) -> c.gradeSaturation = v / 100f))
                .add(pctSlider(storage, "grade_vibrance", "option.livinghorizons_lux.gradeVibrance", -50, 100, 5,
                        c -> Math.round(c.gradeVibrance * 100f), (c, v) -> c.gradeVibrance = v / 100f))
                .add(pctSlider(storage, "grade_temperature", "option.livinghorizons_lux.gradeTemperature", -50, 50, 5,
                        c -> Math.round(c.gradeTemperature * 100f), (c, v) -> c.gradeTemperature = v / 100f))
                .add(pctSlider(storage, "grade_tint", "option.livinghorizons_lux.gradeTint", -50, 50, 5,
                        c -> Math.round(c.gradeTint * 100f), (c, v) -> c.gradeTint = v / 100f))
                .add(pctSlider(storage, "grade_gamma", "option.livinghorizons_lux.gradeGamma", 70, 150, 5,
                        c -> Math.round(c.gradeGamma * 100f), (c, v) -> c.gradeGamma = v / 100f))
                .build());

        // 3. Upscaling & Debug
        groups.add(OptionGroup.createBuilder()
                .setId(optId("lux_upscaling"))
                .add(boolOpt(storage, "lsr_enabled", "option.livinghorizons_lux.lsrEnabled", OptionImpact.HIGH,
                        c -> c.lsrEnabled, (c, v) -> c.lsrEnabled = v))
                .add(OptionImpl.createBuilder(UpscalerMode.class, storage)
                        .setId(optId("upscaler_mode"))
                        .setName(Component.translatable("option.livinghorizons_lux.upscalerMode"))
                        .setTooltip(Component.translatable("option.livinghorizons_lux.upscalerMode"))
                        .setControl(opt -> new CyclingControl<>(opt, UpscalerMode.class))
                        .setBinding((c, v) -> c.upscalerMode = v, c -> c.upscalerMode)
                        .setImpact(OptionImpact.MEDIUM)
                        .build())
                .add(pctSlider(storage, "lsr_scale", "option.livinghorizons_lux.lsrScale", 50, 100, 5,
                        c -> Math.round(c.lsrScale * 100f), (c, v) -> c.lsrScale = v / 100f))
                .add(pctSlider(storage, "lsr_sharpness", "option.livinghorizons_lux.lsrSharpness", 0, 100, 5,
                        c -> Math.round(c.lsrSharpness * 100f), (c, v) -> c.lsrSharpness = v / 100f))
                .add(boolOpt(storage, "show_f3_debug", "option.livinghorizons_lux.showF3Debug", OptionImpact.LOW,
                        c -> c.showF3Debug, (c, v) -> c.showF3Debug = v))
                .build());

        // 4. Compatibility
        groups.add(OptionGroup.createBuilder()
                .setId(optId("lux_compat"))
                .add(boolOpt(storage, "wavify_compat", "option.livinghorizons_lux.wavifyCompatEnabled", OptionImpact.LOW,
                        c -> c.wavifyCompatEnabled, (c, v) -> c.wavifyCompatEnabled = v))
                .add(boolOpt(storage, "dh_depth_compat", "option.livinghorizons_lux.dhDepthCompat", OptionImpact.LOW,
                        c -> c.dhDepthCompat, (c, v) -> c.dhDepthCompat = v))
                .add(OptionImpl.createBuilder(int.class, storage)
                        .setId(optId("bloom_max_distance"))
                        .setName(Component.translatable("option.livinghorizons_lux.bloomMaxDistance"))
                        .setTooltip(Component.translatable("option.livinghorizons_lux.bloomMaxDistance"))
                        .setControl(opt -> new SliderControl(opt, 48, 384, 16, ControlValueFormatter.number()))
                        .setBinding((c, v) -> c.bloomMaxDistance = v, c -> Math.round(c.bloomMaxDistance))
                        .setImpact(OptionImpact.LOW)
                        .build())
                .add(boolOpt(storage, "balance_lh_warmth", "option.livinghorizons_lux.balanceLivingHorizonsWarmth", OptionImpact.LOW,
                        c -> c.balanceLivingHorizonsWarmth, (c, v) -> c.balanceLivingHorizonsWarmth = v))
                .add(boolOpt(storage, "suppress_lh_voxel_shadows", "option.livinghorizons_lux.suppressLivingHorizonsVoxelShadows", OptionImpact.LOW,
                        c -> c.suppressLivingHorizonsVoxelShadows, (c, v) -> c.suppressLivingHorizonsVoxelShadows = v))
                .build());

        // 5. Experimental
        groups.add(OptionGroup.createBuilder()
                .setId(optId("lux_experimental"))
                .add(boolOpt(storage, "csm_enabled", "option.livinghorizons_lux.csmEnabled", OptionImpact.HIGH,
                        c -> c.csmEnabled, (c, v) -> c.csmEnabled = v))
                .add(OptionImpl.createBuilder(int.class, storage)
                        .setId(optId("csm_shadow_resolution"))
                        .setName(Component.translatable("option.livinghorizons_lux.shadowResolution"))
                        .setTooltip(Component.translatable("option.livinghorizons_lux.shadowResolution"))
                        .setControl(opt -> new SliderControl(opt, 512, 4096, 512, ControlValueFormatter.number()))
                        .setBinding((c, v) -> c.shadowResolution = v,
                                c -> Math.max(512, Math.min(4096, Math.round(c.shadowResolution / 512.0f) * 512)))
                        .setImpact(OptionImpact.HIGH)
                        .build())
                .add(pctSlider(storage, "csm_shadow_strength", "option.livinghorizons_lux.shadowStrength", 10, 100, 5,
                        c -> Math.round(c.shadowStrength * 100f), (c, v) -> c.shadowStrength = v / 100f))
                .add(pctSlider(storage, "csm_shadow_bias", "option.livinghorizons_lux.shadowBias", 20, 300, 10,
                        c -> Math.round(c.shadowBias * 100f), (c, v) -> c.shadowBias = v / 100f))
                .add(pctSlider(storage, "csm_shadow_normal_bias", "option.livinghorizons_lux.shadowNormalBias", 0, 25, 1,
                        c -> Math.round(c.shadowNormalBias * 100f), (c, v) -> c.shadowNormalBias = v / 100f))
                .add(pctSlider(storage, "csm_shadow_softness", "option.livinghorizons_lux.shadowSoftness", 50, 250, 10,
                        c -> Math.round(c.shadowSoftness * 100f), (c, v) -> c.shadowSoftness = v / 100f))
                .add(boolOpt(storage, "csm_entity_shadows", "option.livinghorizons_lux.entityShadowsEnabled", OptionImpact.MEDIUM,
                        c -> c.entityShadowsEnabled, (c, v) -> c.entityShadowsEnabled = v))
                .add(boolOpt(storage, "csm_player_self_shadow", "option.livinghorizons_lux.playerSelfShadowEnabled", OptionImpact.LOW,
                        c -> c.playerSelfShadowEnabled, (c, v) -> c.playerSelfShadowEnabled = v))
                .add(boolOpt(storage, "gpu_water_caustics", "option.livinghorizons_lux.gpuWaterCausticsEnabled", OptionImpact.MEDIUM,
                        c -> c.gpuWaterCausticsEnabled, (c, v) -> c.gpuWaterCausticsEnabled = v))
                .add(pctSlider(storage, "gpu_water_caustics_strength", "option.livinghorizons_lux.gpuWaterCausticsStrength", 0, 150, 5,
                        c -> Math.round(c.gpuWaterCausticsStrength * 100f), (c, v) -> c.gpuWaterCausticsStrength = v / 100f))
                .add(OptionImpl.createBuilder(FrameGenMode.class, storage)
                        .setId(optId("frame_gen_mode"))
                        .setName(Component.translatable("option.livinghorizons_lux.frameGenMode"))
                        .setTooltip(Component.translatable("option.livinghorizons_lux.frameGenMode"))
                        .setControl(opt -> new CyclingControl<>(opt, FrameGenMode.class))
                        .setBinding((c, v) -> c.frameGenMode = v, c -> c.frameGenMode)
                        .setImpact(OptionImpact.HIGH)
                        .build())
                .build());

        return new OptionPage(
                OptionIdentifier.create(optId("page_lux")),
                Component.translatable("screen.livinghorizons_lux.embeddium_page"),
                ImmutableList.copyOf(groups)
        );
    }

    private static OptionPage buildLivingHorizonsPage() {
        try {
            Class<?> cfgClass = Class.forName("dev.thekryzzz.livinghorizons.config.LivingHorizonsConfig");
            Method getMethod = cfgClass.getMethod("get");
            Method saveMethod = cfgClass.getMethod("save");
            Object cfgInstance = getMethod.invoke(null);
            if (cfgInstance == null) {
                return null;
            }

            OptionStorage<Object> storage = new OptionStorage<>() {
                @Override
                public Object getData() {
                    try {
                        return getMethod.invoke(null);
                    } catch (Throwable t) {
                        return cfgInstance;
                    }
                }

                @Override
                public void save() {
                    try {
                        saveMethod.invoke(null);
                    } catch (Throwable t) {
                        LivingHorizonsLuxMod.LOGGER.warn("Failed to save LivingHorizonsConfig from Embeddium GUI", t);
                    }
                }
            };

            List<OptionGroup> groups = new ArrayList<>();

            OptionGroup.Builder core = OptionGroup.createBuilder().setId(optId("lh_core"));
            addReflectBool(core, storage, cfgClass, "enabled", "option.livinghorizons_lux.lh.enabled", OptionImpact.HIGH);
            addReflectBool(core, storage, cfgClass, "depthFog", "option.livinghorizons_lux.lh.depthFog", OptionImpact.LOW);
            addReflectPct(core, storage, cfgClass, "fogStrength", "option.livinghorizons_lux.lh.fogStrength", 0, 100);
            addReflectBool(core, storage, cfgClass, "colorGrading", "option.livinghorizons_lux.lh.colorGrading", OptionImpact.LOW);
            addReflectPct(core, storage, cfgClass, "gradeStrength", "option.livinghorizons_lux.lh.gradeStrength", 0, 100);
            addReflectBool(core, storage, cfgClass, "aerialPerspective", "option.livinghorizons_lux.lh.aerialPerspective", OptionImpact.LOW);
            addReflectBool(core, storage, cfgClass, "groundFog", "option.livinghorizons_lux.lh.groundFog", OptionImpact.LOW);
            addReflectBool(core, storage, cfgClass, "biomeAtmosphere", "option.livinghorizons_lux.lh.biomeAtmosphere", OptionImpact.LOW);
            groups.add(core.build());

            OptionGroup.Builder lighting = OptionGroup.createBuilder().setId(optId("lh_lighting"));
            addReflectBool(lighting, storage, cfgClass, "sunShadows", "option.livinghorizons_lux.lh.sunShadows", OptionImpact.HIGH);
            addReflectPct(lighting, storage, cfgClass, "shadowStrength", "option.livinghorizons_lux.lh.shadowStrength", 0, 100);
            addReflectBool(lighting, storage, cfgClass, "warmLight", "option.livinghorizons_lux.lh.warmLight", OptionImpact.LOW);
            addReflectPct(lighting, storage, cfgClass, "lightWarmth", "option.livinghorizons_lux.lh.lightWarmth", 0, 100);
            addReflectBool(lighting, storage, cfgClass, "sunGlitter", "option.livinghorizons_lux.lh.sunGlitter", OptionImpact.LOW);
            addReflectBool(lighting, storage, cfgClass, "moonGlitter", "option.livinghorizons_lux.lh.moonGlitter", OptionImpact.LOW);
            addReflectBool(lighting, storage, cfgClass, "waterCaustics", "option.livinghorizons_lux.lh.waterCaustics", OptionImpact.MEDIUM);
            groups.add(lighting.build());

            OptionGroup.Builder nature = OptionGroup.createBuilder().setId(optId("lh_nature"));
            addReflectBool(nature, storage, cfgClass, "plantSway", "option.livinghorizons_lux.lh.plantSway", OptionImpact.LOW);
            addReflectBool(nature, storage, cfgClass, "leavesSway", "option.livinghorizons_lux.lh.leavesSway", OptionImpact.LOW);
            addReflectBool(nature, storage, cfgClass, "waterRipples", "option.livinghorizons_lux.lh.waterRipples", OptionImpact.LOW);
            addReflectBool(nature, storage, cfgClass, "shoreWaves", "option.livinghorizons_lux.lh.shoreWaves", OptionImpact.LOW);
            addReflectBool(nature, storage, cfgClass, "butterflies", "option.livinghorizons_lux.lh.butterflies", OptionImpact.LOW);
            addReflectBool(nature, storage, cfgClass, "fireflies", "option.livinghorizons_lux.lh.fireflies", OptionImpact.LOW);
            addReflectBool(nature, storage, cfgClass, "birds", "option.livinghorizons_lux.lh.birds", OptionImpact.LOW);
            groups.add(nature.build());

            return new OptionPage(
                    OptionIdentifier.create(optId("page_lh")),
                    Component.translatable("screen.livinghorizons_lux.lh_embeddium_page"),
                    ImmutableList.copyOf(groups)
            );
        } catch (Throwable t) {
            LivingHorizonsLuxMod.LOGGER.warn("Could not construct Living Horizons Embeddium options page", t);
            return null;
        }
    }

    private static void addReflectBool(
            OptionGroup.Builder group,
            OptionStorage<Object> storage,
            Class<?> cfgClass,
            String fieldName,
            String langKey,
            OptionImpact impact
    ) {
        try {
            Field f = cfgClass.getField(fieldName);
            group.add(OptionImpl.createBuilder(boolean.class, storage)
                    .setId(optId("lh_" + fieldName))
                    .setName(Component.translatable(langKey))
                    .setTooltip(Component.translatable(langKey))
                    .setControl(TickBoxControl::new)
                    .setBinding((obj, val) -> {
                        try {
                            f.setBoolean(obj, val);
                        } catch (Throwable ignored) {
                        }
                    }, obj -> {
                        try {
                            return f.getBoolean(obj);
                        } catch (Throwable ignored) {
                            return false;
                        }
                    })
                    .setImpact(impact)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    private static void addReflectPct(
            OptionGroup.Builder group,
            OptionStorage<Object> storage,
            Class<?> cfgClass,
            String fieldName,
            String langKey,
            int minPct,
            int maxPct
    ) {
        try {
            Field f = cfgClass.getField(fieldName);
            group.add(OptionImpl.createBuilder(int.class, storage)
                    .setId(optId("lh_" + fieldName))
                    .setName(Component.translatable(langKey))
                    .setTooltip(Component.translatable(langKey))
                    .setControl(opt -> new SliderControl(opt, minPct, maxPct, 5, ControlValueFormatter.percentage()))
                    .setBinding((obj, val) -> {
                        try {
                            f.setDouble(obj, val / 100.0);
                        } catch (Throwable ignored) {
                        }
                    }, obj -> {
                        try {
                            return (int) Math.round(f.getDouble(obj) * 100.0);
                        } catch (Throwable ignored) {
                            return 0;
                        }
                    })
                    .setImpact(OptionImpact.LOW)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    private static OptionImpl<LuxAddonConfig, Boolean> boolOpt(
            OptionStorage<LuxAddonConfig> storage,
            String id,
            String key,
            OptionImpact impact,
            Function<LuxAddonConfig, Boolean> getter,
            BiConsumer<LuxAddonConfig, Boolean> setter,
            OptionFlag... flags
    ) {
        var builder = OptionImpl.createBuilder(boolean.class, storage)
                .setId(optId(id))
                .setName(Component.translatable(key))
                .setTooltip(Component.translatable(key))
                .setControl(TickBoxControl::new)
                .setBinding(setter, getter)
                .setImpact(impact);
        if (flags != null && flags.length > 0) {
            builder.setFlags(flags);
        }
        return builder.build();
    }

    private static OptionImpl<LuxAddonConfig, Integer> pctSlider(
            OptionStorage<LuxAddonConfig> storage,
            String id,
            String key,
            int min,
            int max,
            int step,
            Function<LuxAddonConfig, Integer> getter,
            BiConsumer<LuxAddonConfig, Integer> setter,
            OptionFlag... flags
    ) {
        final int safeStep = (step > 0 && (max - min) % step == 0 && Math.abs(min) % step == 0 && Math.abs(max) % step == 0)
                ? step
                : 1;
        var builder = OptionImpl.createBuilder(int.class, storage)
                .setId(optId(id))
                .setName(Component.translatable(key))
                .setTooltip(Component.translatable(key))
                .setControl(opt -> new SliderControl(opt, min, max, safeStep, ControlValueFormatter.percentage()))
                .setBinding(setter, c -> Math.max(min, Math.min(max, getter.apply(c))))
                .setImpact(OptionImpact.LOW);
        if (flags != null && flags.length > 0) {
            builder.setFlags(flags);
        }
        return builder.build();
    }
}

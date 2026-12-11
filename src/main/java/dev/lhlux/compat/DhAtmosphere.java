package dev.lhlux.compat;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.framegen.FrameGenSystem;
import dev.lhlux.post.SpatialResolutionScaler;
import net.minecraft.client.Minecraft;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;

/** Render-thread frame state. Contains no DH classes so the optional mod stays optional. */
public final class DhAtmosphere {
    private static final int UNIT = 12;
    private static long frame, lastWorldLight = Long.MIN_VALUE, lastLinked = Long.MIN_VALUE;
    private static Depth depth;
    private static boolean inWorldLight;
    private static Binding binding;
    private static boolean warned;
    private static final Map<Integer, Locations> LOCATIONS = new HashMap<>();

    public record Depth(int texture, float farDepth, boolean zeroToOne, float[] inverseProjection) {}
    private record Binding(int previousTexture) {}
    private record Locations(int enabled, int sampler, int inverse, int range, int far) {
        static Locations forProgram(int program) {
            int enabled = GL20C.glGetUniformLocation(program, "LuxDhEnabled");
            return enabled < 0 ? new Locations(-1, -1, -1, -1, -1) : new Locations(enabled,
                    GL20C.glGetUniformLocation(program, "LuxDhDepth"),
                    GL20C.glGetUniformLocation(program, "LuxDhInverseProjection"),
                    GL20C.glGetUniformLocation(program, "LuxDhZeroToOne"),
                    GL20C.glGetUniformLocation(program, "LuxDhFarDepth"));
        }
    }

    private DhAtmosphere() {}

    public static void register() {
        if (!ModCompat.isDistantHorizonsLoaded() || !ModCompat.isLivingHorizonsLoaded()) return;
        try {
            DhAtmosphereEvents.register();
        } catch (LinkageError | RuntimeException e) {
            LivingHorizonsLuxMod.LOGGER.warn("DH atmosphere API unavailable; keeping native fog", e);
        }
    }

    public static void beginFrame() {
        frame++;
        depth = null;
        inWorldLight = false;
        endEffect();
    }

    public static void reset() {
        LOCATIONS.clear();
        lastLinked = lastWorldLight = Long.MIN_VALUE;
        depth = null;
        inWorldLight = false;
        endEffect();
    }

    public static boolean allowed() {
        if (!LuxAddonConfig.get().dhAtmosphere || !ModCompat.isLivingHorizonsActive()
                || ModCompat.isExternalShaderPackActive()
                || FrameGenSystem.get().isCurrentFrameSynthetic()
                || SpatialResolutionScaler.get().isWorldPassActive()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimensionType().hasSkyLight()
                || mc.gameRenderer.isPanoramicMode() || Minecraft.useShaderTransparency()) return false;
        var camera = mc.gameRenderer.getMainCamera();
        if (!camera.isInitialized() || camera.getFluidInCamera() != FogType.NONE) return false;
        return !(camera.getEntity() instanceof LivingEntity living)
                || (!living.hasEffect(MobEffects.BLINDNESS) && !living.hasEffect(MobEffects.DARKNESS));
    }

    public static boolean wantsDepth() {
        return LuxAddonConfig.get().dhAtmosphereDepth
                && lastWorldLight == frame - 1 && lastLinked == frame - 1
                && LivingAtmosphereState.worldLightEnabled();
    }

    public static void capture(Depth current) { depth = current; }
    public static void enterWorldLight() { inWorldLight = ModCompat.isDistantHorizonsLoaded(); }
    public static void exitWorldLight() {
        inWorldLight = false;
        endEffect();
    }
    public static void sawWorldLightUpload() {
        if (inWorldLight) lastWorldLight = frame;
    }

    // Called after EffectInstance binds its own uniforms/samplers. Only the patched WorldLight program has
    // LuxDhEnabled; the gather pass and all other effect programs are left alone.
    public static void bindEffect() {
        if (!inWorldLight || !RenderSystem.isOnRenderThread()) return;
        try {
            int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
            if (program == 0) return;
            Locations loc = LOCATIONS.computeIfAbsent(program, Locations::forProgram);
            if (loc.enabled() < 0) return;
            GL20C.glUniform1i(loc.enabled(), 0);
            if (loc.sampler() < 0 || loc.inverse() < 0 || loc.range() < 0 || loc.far() < 0) return;
            // Point the additional sampler at its own unit even when disabled.
            GL20C.glUniform1i(loc.sampler(), UNIT);
            lastLinked = frame;
            if (depth == null || !LuxAddonConfig.get().dhAtmosphereDepth || !GL11C.glIsTexture(depth.texture())) return;
            int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
            GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + UNIT);
            try {
                binding = new Binding(GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D));
                GlStateManager._bindTexture(depth.texture());
            } finally {
                GlStateManager._activeTexture(active);
            }
            GL20C.glUniformMatrix4fv(loc.inverse(), true, depth.inverseProjection());
            GL20C.glUniform1i(loc.range(), depth.zeroToOne() ? 1 : 0);
            GL20C.glUniform1f(loc.far(), depth.farDepth());
            GL20C.glUniform1i(loc.enabled(), 1);
        } catch (RuntimeException | LinkageError e) {
            endEffect();
            if (!warned) {
                warned = true;
                LivingHorizonsLuxMod.LOGGER.warn("Could not bind DH atmosphere depth", e);
            }
        }
    }

    public static void endEffect() {
        if (binding == null || !RenderSystem.isOnRenderThread()) return;
        int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + UNIT);
        try {
            GlStateManager._bindTexture(binding.previousTexture());
        } finally {
            binding = null;
            GlStateManager._activeTexture(active);
        }
    }
}

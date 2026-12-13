package dev.lhlux.compat;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.config.LuxAddonConfig;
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
    private static Depth depth;
    private static boolean inWorldLight;
    private static Binding binding;
    private static boolean warned;
    private static final Map<Integer, Locations> LOCATIONS = new HashMap<>();

    public record Depth(int texture, float farDepth, float near, float far, boolean nativeFog) {}

    public static Depth currentDepth() {
        return depth != null && GL11C.glIsTexture(depth.texture()) ? depth : null;
    }
    private record Binding(int previousTexture) {}
    private record Locations(int enabled, int sampler, int far, int clip) {
        static Locations forProgram(int program) {
            int enabled = GL20C.glGetUniformLocation(program, "LuxDhEnabled");
            return enabled < 0 ? new Locations(-1, -1, -1, -1) : new Locations(enabled,
                    GL20C.glGetUniformLocation(program, "LuxDhDepth"),
                    GL20C.glGetUniformLocation(program, "LuxDhFarDepth"),
                    GL20C.glGetUniformLocation(program, "LuxDhClip"));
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
        depth = null;
        inWorldLight = false;
        endEffect();
    }

    public static void reset() {
        LOCATIONS.clear();
        depth = null;
        inWorldLight = false;
        endEffect();
    }

    public static boolean allowed() {
        if (!LuxAddonConfig.get().dhAtmosphere || !ModCompat.isLivingHorizonsActive()
                || ModCompat.isExternalShaderPackActive()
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
        return LuxAddonConfig.get().dhAtmosphereDepth;
    }

    public static void capture(Depth current) { depth = current; }
    public static void enterWorldLight() { inWorldLight = ModCompat.isDistantHorizonsLoaded(); }
    public static void exitWorldLight() {
        inWorldLight = false;
        endEffect();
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
            if (loc.sampler() < 0 || loc.far() < 0) return;
            // Point the additional sampler at its own unit even when disabled.
            GL20C.glUniform1i(loc.sampler(), UNIT);
            if (depth == null || !LuxAddonConfig.get().dhAtmosphereDepth || !GL11C.glIsTexture(depth.texture())) return;
            int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
            GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + UNIT);
            try {
                binding = new Binding(GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D));
                GlStateManager._bindTexture(depth.texture());
            } finally {
                GlStateManager._activeTexture(active);
            }
            GL20C.glUniform1f(loc.far(), depth.farDepth());
            GL20C.glUniform3f(loc.clip(), depth.near(), depth.far(), depth.nativeFog() ? 1f : 0f);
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

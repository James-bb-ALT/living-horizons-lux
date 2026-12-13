package dev.lhlux.sky;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.compat.DistantHorizonsCompat;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.render.FrameMatrixCache;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/**
 * Clean-room AstroCraft-inspired night sky pass:
 * spectral starfield with polar rotation, Milky Way & nebulae, altitude boost, and shooting stars.
 * Renders into a color-only offscreen target to avoid OpenGL depth-attachment feedback loops.
 */
public final class AstroSkyPass {

    private static final AstroSkyPass INSTANCE = new AstroSkyPass();

    private final PostProcessSwapChain swapChain = new PostProcessSwapChain();
    private final LuxShaderProgram shader = new LuxShaderProgram(
            "astro_sky_gpu", "shaders/core/fullscreen_quad.vsh", "shaders/core/astro_sky_gpu.fsh"
    );

    private AstroSkyPass() {
    }

    public static AstroSkyPass get() {
        return INSTANCE;
    }

    public void apply(Minecraft mc) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.astroSkyEnabled
                || mc == null
                || mc.level == null
                || mc.player == null
                || mc.level.dimensionType().hasCeiling()
                || ModCompat.isExternalShaderPackActive()) {
            return;
        }
        FrameMatrixCache frame = FrameMatrixCache.get();
        if (!frame.isValid()) return;

        ClientLevel level = mc.level;
        float partialTick = mc.getFrameTime();
        float timeOfDay = level.getTimeOfDay(partialTick);
        float sunY = (float) Math.cos(timeOfDay * Math.PI * 2.0);
        float nightFactor = Math.max(0.0f, Math.min(1.0f, (-sunY + 0.08f) / 0.35f));
        if (nightFactor <= 0.01f) return;

        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width < 16 || main.height < 16 || !shader.ensureCompiled()) {
            return;
        }

        float time = (level.getGameTime() + partialTick) * 0.05f;
        double camY = frame.cameraPos().y;
        float altBoost = 1.0f + (float) Math.max(0.0, Math.min(0.45, (camY - 64.0) / 180.0));
        int w = main.width;
        int h = main.height;

        int dhDepthTex = cfg.dhDepthCompat ? DistantHorizonsCompat.getDhDepthTextureId() : 0;
        boolean hasDh = dhDepthTex > 0;

        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNITS_0123)) {
            TextureTarget out = swapChain.getOrCreate("astro_sky_out", w, h, false, GL11.GL_LINEAR);

            out.bindWrite(true);
            GlStateManager._colorMask(true, true, true, true);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();

            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, main.getDepthTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            if (hasDh) {
                GL13.glActiveTexture(GL13.GL_TEXTURE2);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, dhDepthTex);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE0);

            shader.bind();
            shader.bindTexture("DiffuseSampler", 0, main.getColorTextureId());
            shader.bindTexture("DepthSampler", 1, main.getDepthTextureId());
            shader.bindTexture("DhDepthSampler", 2, hasDh ? dhDepthTex : main.getDepthTextureId());
            shader.setMat4("InvViewProj", frame.inverseViewProjection());
            shader.setInt("HasDhDepth", hasDh ? 1 : 0);
            shader.setFloat("Time", time);
            shader.setFloat("NightFactor", nightFactor);
            shader.setFloat("StarBrightness", cfg.astroStarBrightness);
            shader.setFloat("NebulaIntensity", cfg.astroNebulaIntensity);
            shader.setFloat("RainStrength", frame.rainLevel());
            shader.setFloat("AltitudeBoost", altBoost);
            shader.setInt("ShootingStarsEnabled", cfg.astroShootingStarsEnabled ? 1 : 0);

            PostProcessSwapChain.drawFullscreenQuad();
            PostProcessSwapChain.blitColor(out.frameBufferId, w, h, main.frameBufferId, w, h, false);
            main.bindWrite(true);
        } catch (Throwable ignored) {
        }
    }

    public void release() {
        swapChain.destroyAll();
        shader.destroy();
    }
}

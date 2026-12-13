package dev.lhlux.clouds;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.compat.DistantHorizonsCompat;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.compat.WindIntegration;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.render.FrameMatrixCache;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/**
 * GPU multi-layer cloud pass supporting Cirrus-style flat layers,
 * Immersive VFX-style 3D volumetric depth clouds, Hybrid, Blocky Voxel, and Blocky Rounded clouds.
 * Renders ONLY the cloud layer into an offscreen alpha target at cloudResolutionScale,
 * then alpha-composites onto native main without ever downscaling terrain/world geometry.
 */
public final class GpuCloudPass {

    private static final GpuCloudPass INSTANCE = new GpuCloudPass();

    private final PostProcessSwapChain swapChain = new PostProcessSwapChain();
    private final LuxShaderProgram shader = new LuxShaderProgram(
            "clouds_gpu", "shaders/core/fullscreen_quad.vsh", "shaders/core/clouds_gpu.fsh"
    );
    private final LuxShaderProgram compositeShader = new LuxShaderProgram(
            "cloud_composite", "shaders/core/fullscreen_quad.vsh", "shaders/core/cloud_composite.fsh"
    );
    private final CloudDrift drift = new CloudDrift();
    private final Matrix4f dhInvViewProj = new Matrix4f();

    private GpuCloudPass() {
    }

    public static GpuCloudPass get() {
        return INSTANCE;
    }

    public void apply(Minecraft mc) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        CloudStyle style = cfg.getCloudStyleEnum();
        if (style == CloudStyle.OFF
                || mc == null
                || mc.level == null
                || mc.player == null
                || mc.level.dimensionType().hasCeiling()
                || ModCompat.isExternalShaderPackActive()) {
            return;
        }
        FrameMatrixCache frame = FrameMatrixCache.get();
        if (!frame.isValid()) return;

        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width < 16 || main.height < 16
                || !shader.ensureCompiled() || !compositeShader.ensureCompiled()) {
            return;
        }

        Vector3f camPos = frame.cameraPos();
        Vector3f sun = frame.lightDirection();
        drift.advance(mc.level.getGameTime() + (double) mc.getFrameTime(),
                WindIntegration.getWindX(), WindIntegration.getWindZ(), cfg.cloudSpeed);
        int w = main.width;
        int h = main.height;
        int cw = Math.max(64, Math.round(w * cfg.cloudResolutionScale));
        int ch = Math.max(64, Math.round(h * cfg.cloudResolutionScale));

        int dhDepthTex = cfg.dhDepthCompat ? DistantHorizonsCompat.getDhDepthTextureId() : 0;
        boolean hasDh = dhDepthTex > 0
                && DistantHorizonsCompat.buildDhInverseViewProj(frame.projection(), frame.viewRotation(), dhInvViewProj);

        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNIT_0 | GlStateGuard.UNIT_1)) {
            TextureTarget out = swapChain.getOrCreate("clouds_out", cw, ch, false, GL11.GL_LINEAR);

            // Stage 1: render premultiplied cloud alpha at cloudResolutionScale into 'out'
            out.bindWrite(true);
            RenderSystem.viewport(0, 0, cw, ch);
            GlStateManager._colorMask(true, true, true, true);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();

            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, main.getDepthTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            if (hasDh) {
                GL13.glActiveTexture(GL13.GL_TEXTURE1);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, dhDepthTex);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE0);

            shader.bind();
            shader.bindTexture("DepthSampler", 0, main.getDepthTextureId());
            shader.bindTexture("DhDepthSampler", 1, hasDh ? dhDepthTex : main.getDepthTextureId());
            shader.setMat4("InvViewProj", frame.inverseViewProjection());
            shader.setMat4("DhInvViewProj", hasDh ? dhInvViewProj : frame.inverseViewProjection());
            shader.setInt("HasDhDepth", hasDh ? 1 : 0);
            shader.setVec3("CameraPos", camPos.x, camPos.y, camPos.z);
            shader.setVec3("SunDir", sun.x, sun.y, sun.z);
            shader.setVec2("CloudDrift", drift.x(), drift.z());
            shader.setFloat("RainStrength", frame.rainLevel());
            shader.setFloat("DayFactor", frame.daylightFactor());
            shader.setInt("CloudStyle", style.ordinal());
            shader.setInt("VolumetricEnabled", cfg.cloudVolumetricEnabled ? 1 : 0);
            shader.setInt("QualitySteps", cfg.cloudQualitySteps);
            shader.setInt("CloudLayers", cfg.cloudLayers);
            shader.setFloat("CloudDensity", cfg.cloudDensity);
            shader.setFloat("CloudDepth", cfg.cloudDepth);
            shader.setFloat("CloudCoverage", cfg.cloudCoverage);
            shader.setFloat("CloudHeight", cfg.cloudHeight);
            shader.setFloat("SunScattering", cfg.cloudSunlightScattering);
            shader.setVec2("CumulusParams", cfg.cumulusEnabled ? 1.0f : 0.0f, cfg.cumulusDensity);
            shader.setVec2("StratusParams", cfg.stratusEnabled ? 1.0f : 0.0f, cfg.stratusDensity);
            shader.setVec2("CirrusParams", cfg.cirrusEnabled ? 1.0f : 0.0f, cfg.cirrusDensity);
            PostProcessSwapChain.drawFullscreenQuad();

            // Stage 2: premultiplied alpha composite onto native 'main' (never downscales terrain!)
            main.bindWrite(true);
            RenderSystem.viewport(0, 0, main.viewWidth, main.viewHeight);
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);

            compositeShader.bind();
            compositeShader.bindTexture("CloudSampler", 0, out.getColorTextureId());
            PostProcessSwapChain.drawFullscreenQuad();
            RenderSystem.disableBlend();
        } catch (Throwable ignored) {
        }
    }

    public void release() {
        swapChain.destroyAll();
        shader.destroy();
        compositeShader.destroy();
    }
}

package dev.lhlux.post;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;

/**
 * Lightweight GPU color grading pass (Exposure, Contrast, Saturation, Vibrance, Temperature, Tint, Gamma).
 * Skips automatically when disabled or all parameters are neutral.
 */
public final class ColorGradingPass {
    private static final ColorGradingPass INSTANCE = new ColorGradingPass();

    private final PostProcessSwapChain swapChain = new PostProcessSwapChain();
    private final LuxShaderProgram shader = new LuxShaderProgram(
            "color_grade_gpu", "shaders/core/fullscreen_quad.vsh", "shaders/core/color_grade_gpu.fsh"
    );

    private ColorGradingPass() {
    }

    public static ColorGradingPass get() {
        return INSTANCE;
    }

    public void onConfigChanged() {
        if (!LuxAddonConfig.get().colorGradingEnabled) {
            releaseResources();
        }
    }

    public boolean isNeutral(LuxAddonConfig cfg) {
        return Math.abs(cfg.gradeExposure - 1.0f) < 0.005f
                && Math.abs(cfg.gradeContrast - 1.0f) < 0.005f
                && Math.abs(cfg.gradeSaturation - 1.0f) < 0.005f
                && Math.abs(cfg.gradeVibrance) < 0.005f
                && Math.abs(cfg.gradeTemperature) < 0.005f
                && Math.abs(cfg.gradeTint) < 0.005f
                && Math.abs(cfg.gradeGamma - 1.0f) < 0.005f;
    }

    public void apply(Minecraft mc) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.colorGradingEnabled
                || isNeutral(cfg)
                || mc.level == null
                || !ModCompat.isLivingHorizonsActive()
                || ModCompat.isExternalShaderPackActive()) {
            return;
        }
        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width < 16 || main.height < 16 || !shader.ensureCompiled()) {
            return;
        }

        int w = main.width;
        int h = main.height;
        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNIT_0)) {
            TextureTarget sceneCopy = swapChain.getOrCreate("grade_scene_copy", w, h, false, GL11.GL_NEAREST);
            PostProcessSwapChain.blitColor(main.frameBufferId, w, h, sceneCopy.frameBufferId, w, h, false);

            main.bindWrite(true);
            GlStateManager._colorMask(true, true, true, true);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();

            shader.bind();
            shader.bindTexture("SceneSampler", 0, sceneCopy.getColorTextureId());
            shader.setFloat("Exposure", cfg.gradeExposure);
            shader.setFloat("Contrast", cfg.gradeContrast);
            shader.setFloat("Saturation", cfg.gradeSaturation);
            shader.setFloat("Vibrance", cfg.gradeVibrance);
            shader.setFloat("Temperature", cfg.gradeTemperature);
            shader.setFloat("Tint", cfg.gradeTint);
            shader.setFloat("Gamma", cfg.gradeGamma);
            PostProcessSwapChain.drawFullscreenQuad();
        } catch (Throwable ignored) {
        }
    }

    public void releaseResources() {
        swapChain.destroyAll();
        shader.destroy();
    }
}

package dev.lhlux.shadows;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.render.FrameMatrixCache;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.Minecraft;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

/**
 * Screen-space GPU CSM shadow composite pass.
 * Samples the rendered CascadedShadowEngine depth maps across all world geometry
 * cleanly without relying on terrain shader injection hooks.
 */
public final class GpuShadowCompositePass {

    private static final GpuShadowCompositePass INSTANCE = new GpuShadowCompositePass();

    private final PostProcessSwapChain swapChain = new PostProcessSwapChain();
    private final LuxShaderProgram shader = new LuxShaderProgram(
            "csm_shadow_gpu", "shaders/core/fullscreen_quad.vsh", "shaders/core/csm_shadow_gpu.fsh"
    );

    private boolean loggedError;

    private GpuShadowCompositePass() {
    }

    public static GpuShadowCompositePass get() {
        return INSTANCE;
    }

    public void apply(Minecraft mc) {
        CascadedShadowEngine csm = CascadedShadowEngine.get();
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.csmEnabled
                || !csm.isActive()
                || csm.isShadowPassActive()
                || mc == null
                || mc.level == null
                || ModCompat.isExternalShaderPackActive()) {
            return;
        }
        FrameMatrixCache frame = FrameMatrixCache.get();
        if (!frame.isValid()) return;

        float strength = csm.effectiveShadowStrength();
        if (strength <= 0.005f) return;

        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width < 16 || main.height < 16 || !shader.ensureCompiled()) {
            return;
        }

        int w = main.width;
        int h = main.height;
        try (GlStateGuard ignored = new GlStateGuard(
                GlStateGuard.UNIT_0 | GlStateGuard.UNIT_1 | GlStateGuard.UNIT_2 | GlStateGuard.UNIT_3)) {
            TextureTarget out = swapChain.getOrCreate("csm_out", w, h, false, GL11.GL_NEAREST);

            out.bindWrite(true);
            GlStateManager._colorMask(true, true, true, true);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();

            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, main.getDepthTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);

            GL13.glActiveTexture(GL13.GL_TEXTURE2);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, csm.nearDepthTexture());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);

            GL13.glActiveTexture(GL13.GL_TEXTURE3);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, csm.farDepthTexture());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);

            shader.bind();
            shader.bindTexture("SceneSampler", 0, main.getColorTextureId());
            shader.bindTexture("DepthSampler", 1, main.getDepthTextureId());
            shader.bindTexture("NearShadowSampler", 2, csm.nearDepthTexture());
            shader.bindTexture("FarShadowSampler", 3, csm.farDepthTexture());
            shader.setMat4("InvViewProj", frame.inverseViewProjection());
            shader.setMat4("NearMat", csm.nearWorldRelMatrix());
            shader.setMat4("FarMat", csm.farWorldRelMatrix());
            shader.setVec4("CascadeParams", csm.nearRadius(), csm.farRadius(), csm.texelSize(), strength);
            shader.setVec4("ShadowConfig", cfg.shadowBias, cfg.shadowNormalBias, cfg.shadowSoftness, 1.0f);
            Vector3f sun = frame.lightDirection();
            shader.setVec3("SunDir", sun.x, sun.y, sun.z);
            shader.setInt("PcfMode", cfg.pcfFilterMode);

            PostProcessSwapChain.drawFullscreenQuad();
            PostProcessSwapChain.blitColor(out.frameBufferId, w, h, main.frameBufferId, w, h, false);
            main.bindWrite(true);
        } catch (Throwable t) {
            if (!loggedError) {
                loggedError = true;
                dev.lhlux.LivingHorizonsLuxMod.LOGGER.warn("GpuShadowCompositePass error", t);
            }
        }
    }

    public void releaseResources() {
        swapChain.destroyAll();
        shader.destroy();
    }
}

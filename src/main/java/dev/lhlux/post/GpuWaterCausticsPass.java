package dev.lhlux.post;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.render.FrameMatrixCache;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.material.FogType;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/**
 * Projects sunlight onto shallow underwater surfaces using a bounded world-column cache.
 */
public final class GpuWaterCausticsPass {
    private static final GpuWaterCausticsPass INSTANCE = new GpuWaterCausticsPass();

    private final PostProcessSwapChain swapChain = new PostProcessSwapChain();
    private final LuxShaderProgram shader = new LuxShaderProgram(
            "water_caustics_gpu", "shaders/core/fullscreen_quad.vsh", "shaders/core/water_caustics_gpu.fsh"
    );

    private static final long PERIOD_NANOS = 128_000_000_000L;
    private final long timeOrigin = System.nanoTime();
    private final CausticWaterMask waterMask = new CausticWaterMask();
    private boolean active, hadError;

    private GpuWaterCausticsPass() {
    }

    public static GpuWaterCausticsPass get() {
        return INSTANCE;
    }

    public boolean isActive() {
        return active;
    }

    public void onConfigChanged() {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.waterCausticsEnabled || !cfg.gpuWaterCausticsEnabled) {
            releaseResources();
        }
    }

    public void apply(Minecraft mc) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.waterCausticsEnabled
                || !cfg.gpuWaterCausticsEnabled
                || cfg.gpuWaterCausticsStrength <= 0.001f
                || mc.level == null
                || !mc.level.dimensionType().hasSkyLight()
                || !ModCompat.isLivingHorizonsActive()
                || ModCompat.isExternalShaderPackActive()) {
            active = false;
            return;
        }

        FrameMatrixCache frame = FrameMatrixCache.get();
        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width < 16 || main.height < 16 || !frame.isValid() || frame.daylightFactor() <= 0.04f) {
            active = false;
            return;
        }
        if (!shader.ensureCompiled()) {
            active = false;
            return;
        }

        Vector3f camPos = frame.cameraPos();
        float phase = (float)(Math.floorMod(System.nanoTime() - timeOrigin, PERIOD_NANOS)
                * (2 * Math.PI / PERIOD_NANOS));
        Vector3f sun = frame.lightDirection();
        if (sun.y <= .025f) {
            active = false;
            return;
        }

        int w = main.width;
        int h = main.height;
        boolean underwater = mc.gameRenderer.getMainCamera().getFluidInCamera() == FogType.WATER;
        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNITS_012)) {
            waterMask.update(mc.level, (int) Math.floor(camPos.x), (int) Math.floor(camPos.z));
            if (!waterMask.hasWater()) {
                active = false;
                return;
            }
            TextureTarget output = swapChain.getOrCreate("caustics_output", w, h, false, GL11.GL_NEAREST);
            output.bindWrite(true);
            GlStateManager._colorMask(true, true, true, true);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();

            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, main.getDepthTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);

            shader.bind();
            shader.bindTexture("SceneSampler", 0, main.getColorTextureId());
            shader.bindTexture("DepthSampler", 1, main.getDepthTextureId());
            shader.bindTexture("WaterColumns", 2, waterMask.texture());
            shader.setVec2("WaterOrigin", waterMask.baseX(), waterMask.baseZ());
            shader.setMat4("InvViewProj", frame.inverseViewProjection());
            shader.setVec3("CameraPos", camPos.x, camPos.y, camPos.z);
            shader.setVec3("SunDir", sun.x, sun.y, sun.z);
            shader.setFloat("AnimationPhase", phase);
            shader.setFloat("DaylightFactor", frame.daylightFactor());
            shader.setFloat("RainLevel", frame.rainLevel());
            shader.setFloat("CausticStrength", cfg.gpuWaterCausticsStrength);
            shader.setInt("CameraUnderwater", underwater ? 1 : 0);
            PostProcessSwapChain.drawFullscreenQuad();
            PostProcessSwapChain.blitColor(output.frameBufferId, w, h, main.frameBufferId, w, h, false);
            main.bindWrite(true);
            active = true;
        } catch (RuntimeException ex) {
            active = false;
            if (!hadError) {
                hadError = true;
                LivingHorizonsLuxMod.LOGGER.warn("Unable to draw GPU caustics", ex);
            }
        }
    }

    public void releaseResources() {
        waterMask.destroy();
        swapChain.destroyAll();
        shader.destroy();
        active = false;
        hadError = false;
    }
}

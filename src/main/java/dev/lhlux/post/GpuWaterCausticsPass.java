package dev.lhlux.post;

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
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/**
 * 100% GPU underwater/shallow-river caustic pass so Living Horizons' CPU ShadowVolume can be retired
 * completely whenever CSM sun shadows are active.
 */
public final class GpuWaterCausticsPass {
    private static final GpuWaterCausticsPass INSTANCE = new GpuWaterCausticsPass();

    private final PostProcessSwapChain swapChain = new PostProcessSwapChain();
    private final LuxShaderProgram shader = new LuxShaderProgram(
            "water_caustics_gpu", "shaders/core/fullscreen_quad.vsh", "shaders/core/water_caustics_gpu.fsh"
    );

    private boolean active;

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

        Camera camera = mc.gameRenderer.getMainCamera();
        boolean underwater = camera.getFluidInCamera() == FogType.WATER;
        Vector3f camPos = frame.cameraPos();
        float waterLevel = findWaterLevel(mc, camPos, underwater);
        float timeSec = (System.nanoTime() & 0xFFFFFFFFFFFFL) * 1.0e-9f;

        int w = main.width;
        int h = main.height;
        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNIT_0 | GlStateGuard.UNIT_1)) {
            TextureTarget out = swapChain.getOrCreate("caustics_out", w, h, false, GL11.GL_LINEAR);

            out.bindWrite(true);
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
            shader.setMat4("InvViewProj", frame.inverseViewProjection());
            shader.setVec3("CameraPos", camPos.x, camPos.y, camPos.z);
            Vector3f sun = frame.lightDirection();
            shader.setVec3("SunDir", sun.x, sun.y, sun.z);
            shader.setFloat("TimeSec", timeSec);
            shader.setFloat("WaterLevel", waterLevel);
            shader.setFloat("DaylightFactor", frame.daylightFactor());
            shader.setFloat("RainLevel", frame.rainLevel());
            shader.setFloat("CausticStrength", cfg.gpuWaterCausticsStrength);
            shader.setInt("CameraUnderwater", underwater ? 1 : 0);
            PostProcessSwapChain.drawFullscreenQuad();
            PostProcessSwapChain.blitColor(out.frameBufferId, w, h, main.frameBufferId, w, h, false);
            main.bindWrite(true);
            active = true;
        } catch (Throwable ignored) {
            active = false;
        }
    }

    private static float findWaterLevel(Minecraft mc, Vector3f camPos, boolean underwater) {
        if (mc.level != null) {
            int bx = (int) Math.floor(camPos.x);
            int bz = (int) Math.floor(camPos.z);
            int startY = (int) Math.floor(camPos.y);
            BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
            if (underwater) {
                for (int dy = 0; dy <= 10; dy++) {
                    mpos.set(bx, startY + dy, bz);
                    if (!mc.level.getFluidState(mpos).is(FluidTags.WATER)) {
                        return (startY + dy - 1) + 0.88f;
                    }
                }
            } else if (mc.hitResult != null && mc.hitResult.getLocation() != null) {
                Vec3 hit = mc.hitResult.getLocation();
                int hx = (int) Math.floor(hit.x);
                int hy = (int) Math.floor(hit.y);
                int hz = (int) Math.floor(hit.z);
                for (int dy = 1; dy >= -1; dy--) {
                    mpos.set(hx, hy + dy, hz);
                    if (mc.level.getFluidState(mpos).is(FluidTags.WATER)) {
                        return (hy + dy) + 0.88f;
                    }
                }
            }
        }
        return mc.level.getSeaLevel() - 0.12f;
    }

    public void releaseResources() {
        swapChain.destroyAll();
        shader.destroy();
        active = false;
    }
}

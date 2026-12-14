package dev.lhlux.atmosphere;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.compat.DhAtmosphere;
import dev.lhlux.compat.DistantHorizonsCompat;
import dev.lhlux.render.FrameMatrixCache;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/**
 * Clean-room GPU atmospheric biome fog pass (distance + height mist + sun in-scattering),
 * smoothly interpolating biome fog colors and humidity-driven density.
 * Renders into a color-only offscreen target to avoid OpenGL depth-attachment feedback loops.
 */
public final class BiomeFogPass {

    private static final BiomeFogPass INSTANCE = new BiomeFogPass();

    private final PostProcessSwapChain swapChain = new PostProcessSwapChain();
    private final LuxShaderProgram shader = new LuxShaderProgram(
            "biome_fog_gpu", "shaders/core/fullscreen_quad.vsh", "shaders/core/biome_fog_gpu.fsh"
    );

    private float smoothR = 0.65f;
    private float smoothG = 0.76f;
    private float smoothB = 0.90f;
    private float smoothBiomeDensity = 1.0f;
    private boolean colorInitialized;

    private BiomeFogPass() {
    }

    public static BiomeFogPass get() {
        return INSTANCE;
    }

    public void apply(Minecraft mc) {
        LuxAddonConfig cfg = LuxAddonConfig.get();
        if (!cfg.biomeFogEnabled
                || mc == null
                || mc.level == null
                || mc.player == null
                || mc.player.isUnderWater()
                || ModCompat.isExternalShaderPackActive()) {
            return;
        }
        FrameMatrixCache frame = FrameMatrixCache.get();
        if (!frame.isValid()) return;

        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width < 16 || main.height < 16 || !shader.ensureCompiled()) {
            return;
        }

        ClientLevel level = mc.level;
        Vector3f camPos = frame.cameraPos();
        BlockPos pos = BlockPos.containing(camPos.x, camPos.y, camPos.z);
        Biome biome = level.getBiome(pos).value();

        int fogRgb = biome.getFogColor();
        float targetR = ((fogRgb >> 16) & 0xFF) / 255.0f;
        float targetG = ((fogRgb >> 8) & 0xFF) / 255.0f;
        float targetB = (fogRgb & 0xFF) / 255.0f;

        float temp = biome.getBaseTemperature();
        float biomeDensityMul = temp < 0.25f ? 1.25f : (temp > 1.3f ? 0.88f : 1.0f);

        float dayFactor = frame.daylightFactor();
        float nightScale = 0.14f + 0.86f * dayFactor;
        targetR *= nightScale;
        targetG *= nightScale;
        targetB *= (0.20f + 0.80f * dayFactor);

        if (!colorInitialized) {
            smoothR = targetR;
            smoothG = targetG;
            smoothB = targetB;
            smoothBiomeDensity = biomeDensityMul;
            colorInitialized = true;
        } else {
            float lerp = 0.04f;
            smoothR += (targetR - smoothR) * lerp;
            smoothG += (targetG - smoothG) * lerp;
            smoothB += (targetB - smoothB) * lerp;
            smoothBiomeDensity += (biomeDensityMul - smoothBiomeDensity) * lerp;
        }

        float horizonR = Math.min(1.0f, smoothR * 1.12f + 0.04f * dayFactor);
        float horizonG = Math.min(1.0f, smoothG * 1.08f + 0.03f * dayFactor);
        float horizonB = Math.min(1.0f, smoothB * 1.05f + 0.05f * dayFactor);

        Vector3f sun = frame.lightDirection();
        int w = main.width;
        int h = main.height;

        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNITS_012)) {
            TextureTarget out = swapChain.getOrCreate("biome_fog_out", w, h, false, GL11.GL_LINEAR);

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
            shader.bindTexture("DiffuseSampler", 0, main.getColorTextureId());
            shader.bindTexture("DepthSampler", 1, main.getDepthTextureId());
            var lod = DhAtmosphere.currentDepth();
            boolean missingDepth = lod == null && DistantHorizonsCompat.isDistantHorizonsRenderingActive();
            shader.setFloat("MissingLodRange", missingDepth ? frame.farPlane() : 0f);
            shader.setInt("HasLod", lod == null ? 0 : 1);
            if (lod != null) {
                shader.bindTexture("LodDepth", 2, lod.texture());
                shader.setVec3("LodClip", lod.near(), lod.far(), lod.farDepth());
                var view = frame.viewRotation();
                shader.setVec3("Forward", -view.m02(), -view.m12(), -view.m22());
            }
            shader.setMat4("InvViewProj", frame.inverseViewProjection());
            shader.setVec3("CameraPos", camPos.x, camPos.y, camPos.z);
            shader.setVec3("SunDir", sun.x, sun.y, sun.z);
            shader.setVec3("FogColor", smoothR, smoothG, smoothB);
            shader.setVec3("HorizonColor", horizonR, horizonG, horizonB);
            shader.setFloat("FogDensity", cfg.biomeFogDensity * smoothBiomeDensity);
            shader.setFloat("HeightFalloff", cfg.biomeFogHeightFalloff);
            shader.setFloat("SunScattering", cfg.biomeFogSunScattering);
            shader.setFloat("BaseHeight", (float) level.getSeaLevel());
            shader.setFloat("RainStrength", frame.rainLevel());
            shader.setFloat("DayFactor", dayFactor);

            PostProcessSwapChain.drawFullscreenQuad();
            PostProcessSwapChain.blitColor(out.frameBufferId, w, h, main.frameBufferId, w, h, false);
            main.bindWrite(true);
        } catch (Throwable ignored) {
        }
    }

    public void release() {
        swapChain.destroyAll();
        shader.destroy();
        colorInitialized = false;
    }
}

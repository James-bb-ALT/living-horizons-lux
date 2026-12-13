package dev.lhlux.post;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.compat.DistantHorizonsCompat;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.mixin.client.MinecraftRenderTargetAccessor;
import dev.lhlux.render.FrameMatrixCache;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/**
 * Spatial & Temporal Resolution Scaler supporting:
 * 1) camera-based TAAU with Halton jitter, depth rejection and variance clipping,
 * 2) FSR 1 EASU with an optional separate RCAS pass, and
 * 3) LSR (lightweight adaptive spatial sharpening).
 */
public final class SpatialResolutionScaler {
    private static final SpatialResolutionScaler INSTANCE = new SpatialResolutionScaler();
    private static final int JITTER_CYCLE = 8;

    private final PostProcessSwapChain historySwapChain = new PostProcessSwapChain();
    private final LuxShaderProgram lsrShader = new LuxShaderProgram(
            "lsr_upscale", "shaders/core/fullscreen_quad.vsh", "shaders/core/lsr_upscale.fsh"
    );
    private final LuxShaderProgram easuShader = new LuxShaderProgram(
            "fsr1_easu", "shaders/core/fullscreen_quad.vsh", "shaders/core/fsr1_easu.fsh"
    );
    private final LuxShaderProgram rcasShader = new LuxShaderProgram(
            "fsr1_rcas", "shaders/core/fullscreen_quad.vsh", "shaders/core/fsr1_rcas.fsh"
    );
    private final LuxShaderProgram taauShader = new LuxShaderProgram(
            "taau_resolve", "shaders/core/fullscreen_quad.vsh", "shaders/core/taau_resolve.fsh"
    );

    private final Matrix4f prevUnjitteredViewProj = new Matrix4f();
    private final Matrix4f prevInverseProjection = new Matrix4f();
    private final Matrix4f currentToPrev = new Matrix4f();
    private final Matrix4f currentToPrevSky = new Matrix4f();
    private Vec3 prevCamPos = Vec3.ZERO;
    private long prevFrameSerial = -1;
    private Object prevLevelIdentity;
    private int prevDestWidth = -1;
    private int prevDestHeight = -1;
    private boolean hasTemporalHistory;
    private boolean taauToggle;
    private int jitterFrameIndex;
    private float currentJitterNdcX;
    private float currentJitterNdcY;
    private float currentJitterUvX;
    private float currentJitterUvY;

    private TextureTarget scaledTarget;
    private RenderTarget savedNativeTarget;
    private boolean worldPassActive;
    private final float[] jitterNdc = new float[2];
    private final float[] jitterUv = new float[2];
    private UpscalerMode effectiveMode;
    private String activePass = "OFF";
    private String inactiveReason = "not rendered";
    private int nativeWidth;
    private int nativeHeight;
    private int sourceWidth;
    private int sourceHeight;

    private SpatialResolutionScaler() {
    }

    public static SpatialResolutionScaler get() {
        return INSTANCE;
    }

    public boolean isWorldPassActive() {
        return worldPassActive;
    }

    public String statusLine() {
        if (!LuxAddonConfig.get().lsrEnabled) {
            return "OFF";
        }
        if (Minecraft.getInstance().level == null) {
            return "OFF(no world)";
        }
        if (inactiveReason != null) {
            return "OFF(" + inactiveReason + ")"
                    + (nativeWidth > 0 ? " " + nativeWidth + "x" + nativeHeight + " native" : "");
        }
        return activePass + " " + sourceWidth + "x" + sourceHeight
                + " -> " + nativeWidth + "x" + nativeHeight;
    }

    private boolean bypass(String reason) {
        inactiveReason = reason;
        hasTemporalHistory = false;
        return false;
    }

    public RenderTarget activeScaledTarget() {
        return worldPassActive ? scaledTarget : null;
    }

    public void onConfigChanged() {
        hasTemporalHistory = false;
        if (!LuxAddonConfig.get().lsrEnabled && !worldPassActive && scaledTarget != null) {
            scaledTarget.destroyBuffers();
            scaledTarget = null;
            historySwapChain.destroyAll();
        }
    }

    /**
     * Low-discrepancy Halton sequence in [0, 1).
     */
    public static float halton(int index, int base) {
        float result = 0.0f;
        float f = 1.0f / (float) base;
        int i = Math.max(1, index);
        while (i > 0) {
            result += f * (i % base);
            i /= base;
            f /= (float) base;
        }
        return result;
    }

    /**
     * Computes centered sub-pixel jitter in NDC and UV units for the current scaled target size.
     */
    public static void computeJitterOffset(int frameIndex, int lowWidth, int lowHeight, float[] outNdcXY, float[] outUvXY) {
        int cycleIdx = Math.floorMod(frameIndex, JITTER_CYCLE) + 1;
        float jxPx = halton(cycleIdx, 2) - 0.5f;
        float jyPx = halton(cycleIdx, 3) - 0.5f;
        float uvX = jxPx / Math.max(1, lowWidth);
        float uvY = jyPx / Math.max(1, lowHeight);
        outUvXY[0] = uvX;
        outUvXY[1] = uvY;
        outNdcXY[0] = uvX * 2.0f;
        outNdcXY[1] = uvY * 2.0f;
    }

    public boolean beginWorldRender(Minecraft mc) {
        worldPassActive = false;
        savedNativeTarget = null;
        inactiveReason = "no completed upscale";
        effectiveMode = null;
        currentJitterNdcX = 0.0f;
        currentJitterNdcY = 0.0f;
        currentJitterUvX = 0.0f;
        currentJitterUvY = 0.0f;

        LuxAddonConfig cfg = LuxAddonConfig.get();
        RenderTarget nativeTarget = mc.getMainRenderTarget();
        nativeWidth = nativeTarget != null ? nativeTarget.viewWidth : 0;
        nativeHeight = nativeTarget != null ? nativeTarget.viewHeight : 0;
        if (!cfg.lsrEnabled || mc.level == null) return bypass("no world or disabled");
        if (cfg.lsrScale >= 0.999f) return bypass("native scale");
        if (Minecraft.useShaderTransparency()) return bypass("Fabulous");
        if (ModCompat.isExternalShaderPackActive()) return bypass("external shaderpack");

        // DH owns full-size LOD targets outside Lux. Until its color/depth export and viewport
        // share the same sizing contract, swapping just Minecraft's target clips the composite.
        if (DistantHorizonsCompat.isDistantHorizonsRenderingActive()) return bypass("DH viewport guard");
        if (nativeWidth < 16 || nativeHeight < 16) return bypass("invalid target");

        int scaledW = Math.min(nativeWidth, Math.max(16, Math.round(nativeWidth * cfg.lsrScale)));
        int scaledH = Math.min(nativeHeight, Math.max(16, Math.round(nativeHeight * cfg.lsrScale)));
        if (scaledW == nativeWidth && scaledH == nativeHeight) return bypass("native scale");
        if (scaledTarget != null && (scaledTarget.width != scaledW || scaledTarget.height != scaledH)) {
            hasTemporalHistory = false;
        }

        ensureTarget(scaledW, scaledH);
        sourceWidth = scaledTarget.viewWidth;
        sourceHeight = scaledTarget.viewHeight;

        // Decide before jitter: a shader compile failure cannot leave the spatial fallback jittering.
        effectiveMode = cfg.upscalerMode != null ? cfg.upscalerMode : UpscalerMode.TEMPORAL_TAAU;
        if (effectiveMode == UpscalerMode.NATIVE_DLSS_FSR && !NativeUpscalerBridge.get().isAvailable()) {
            effectiveMode = taauShader.ensureCompiled() ? UpscalerMode.TEMPORAL_TAAU : UpscalerMode.LSR_CAS;
        } else if ((effectiveMode == UpscalerMode.TEMPORAL_TAAU && !taauShader.ensureCompiled())
                || (effectiveMode == UpscalerMode.NIS_FSR1 && !easuShader.ensureCompiled())) {
            effectiveMode = UpscalerMode.LSR_CAS;
        }
        if (effectiveMode == UpscalerMode.TEMPORAL_TAAU || effectiveMode == UpscalerMode.NATIVE_DLSS_FSR) {
            computeJitterOffset(jitterFrameIndex++, scaledW, scaledH, jitterNdc, jitterUv);
            currentJitterNdcX = jitterNdc[0];
            currentJitterNdcY = jitterNdc[1];
            currentJitterUvX = jitterUv[0];
            currentJitterUvY = jitterUv[1];
        } else {
            hasTemporalHistory = false;
        }

        savedNativeTarget = nativeTarget;
        worldPassActive = true;
        ((MinecraftRenderTargetAccessor) mc).lhlux$setMainRenderTarget(scaledTarget);

        scaledTarget.setClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        scaledTarget.clear(Minecraft.ON_OSX);
        scaledTarget.bindWrite(true);
        RenderSystem.viewport(0, 0, scaledTarget.viewWidth, scaledTarget.viewHeight);
        return true;
    }

    /**
     * Applies sub-pixel projection jitter for TEMPORAL_TAAU. Returns true if the caller must restore
     * the unjittered projection matrix after LevelRenderer finishes.
     */
    public boolean applyProjectionJitter(Matrix4f projectionMatrix) {
        if (!worldPassActive || (effectiveMode != UpscalerMode.TEMPORAL_TAAU && effectiveMode != UpscalerMode.NATIVE_DLSS_FSR)) {
            return false;
        }
        if (Math.abs(currentJitterNdcX) <= 1.0e-7f && Math.abs(currentJitterNdcY) <= 1.0e-7f) {
            return false;
        }
        jitterProjection(projectionMatrix, currentJitterNdcX, currentJitterNdcY);
        return true;
    }

    static void jitterProjection(Matrix4f projectionMatrix, float jitterNdcX, float jitterNdcY) {
        // P' = translate(NDC jitter) * P, adding jitter * clip.w before perspective division.
        projectionMatrix.m00(projectionMatrix.m00() + jitterNdcX * projectionMatrix.m03());
        projectionMatrix.m10(projectionMatrix.m10() + jitterNdcX * projectionMatrix.m13());
        projectionMatrix.m20(projectionMatrix.m20() + jitterNdcX * projectionMatrix.m23());
        projectionMatrix.m30(projectionMatrix.m30() + jitterNdcX * projectionMatrix.m33());
        projectionMatrix.m01(projectionMatrix.m01() + jitterNdcY * projectionMatrix.m03());
        projectionMatrix.m11(projectionMatrix.m11() + jitterNdcY * projectionMatrix.m13());
        projectionMatrix.m21(projectionMatrix.m21() + jitterNdcY * projectionMatrix.m23());
        projectionMatrix.m31(projectionMatrix.m31() + jitterNdcY * projectionMatrix.m33());
    }

    public void finishWorldRender(Minecraft mc) {
        if (!worldPassActive) {
            return;
        }
        TextureTarget source = scaledTarget;
        RenderTarget dest = savedNativeTarget;
        restoreNativeTarget(mc);

        if (source == null || dest == null) {
            return;
        }

        LuxAddonConfig cfg = LuxAddonConfig.get();
        try (GlStateGuard ignored = new GlStateGuard(GlStateGuard.UNITS_0123)) {
            if (effectiveMode == UpscalerMode.NATIVE_DLSS_FSR && NativeUpscalerBridge.get().isAvailable()) {
                FrameMatrixCache frame = FrameMatrixCache.get();
                if (frame.isValid() && NativeUpscalerBridge.get().tryUpscale(
                        source.getColorTextureId(),
                        source.getDepthTextureId(),
                        dest.getColorTextureId(),
                        source.viewWidth,
                        source.viewHeight,
                        dest.viewWidth,
                        dest.viewHeight,
                        currentJitterUvX * source.viewWidth,
                        currentJitterUvY * source.viewHeight,
                        cfg.lsrSharpness,
                        !hasTemporalHistory,
                        frame.viewProjection(),
                        prevUnjitteredViewProj)) {
                    PostProcessSwapChain.blitDepth(
                            source.frameBufferId, source.viewWidth, source.viewHeight,
                            dest.frameBufferId, dest.viewWidth, dest.viewHeight
                    );
                    prevUnjitteredViewProj.set(frame.viewProjection());
                    prevCamPos = mc.gameRenderer.getMainCamera().getPosition();
                    prevLevelIdentity = mc.level;
                    prevDestWidth = dest.viewWidth;
                    prevDestHeight = dest.viewHeight;
                    prevFrameSerial = frame.frameSerial();
                    hasTemporalHistory = true;
                    activePass = "NativeDLL";
                    inactiveReason = null;
                    return;
                }
            }
            if (effectiveMode == UpscalerMode.TEMPORAL_TAAU || effectiveMode == UpscalerMode.NATIVE_DLSS_FSR) {
                renderTemporalTaau(mc, source, dest, cfg);
                activePass = "TAAU";
            } else {
                PostProcessSwapChain.blitDepth(
                        source.frameBufferId, source.viewWidth, source.viewHeight,
                        dest.frameBufferId, dest.viewWidth, dest.viewHeight
                );
                activePass = renderSpatial(source, dest, cfg);
                if (effectiveMode != cfg.upscalerMode && cfg.upscalerMode != null) {
                    activePass += "(shader fallback)";
                }
            }
            inactiveReason = null;
        }
    }

    private String renderSpatial(RenderTarget source, RenderTarget dest, LuxAddonConfig cfg) {
        GlStateManager._colorMask(true, true, true, true);
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        if (effectiveMode == UpscalerMode.NIS_FSR1) {
            boolean useRcas = cfg.lsrSharpness > 0.01f && rcasShader.ensureCompiled();
            RenderTarget easuOutput = useRcas
                    ? historySwapChain.getOrCreate("fsr1_spatial", dest.viewWidth, dest.viewHeight, false, GL11.GL_NEAREST)
                    : dest;
            easuOutput.bindWrite(true);
            easuShader.bind();
            easuShader.bindTexture("LowResSampler", 0, source.getColorTextureId());
            PostProcessSwapChain.drawFullscreenQuad();
            if (useRcas) {
                dest.bindWrite(true);
                rcasShader.bind();
                rcasShader.bindTexture("LowResSampler", 0, easuOutput.getColorTextureId());
                rcasShader.setFloat("Sharpness", cfg.lsrSharpness);
                PostProcessSwapChain.drawFullscreenQuad();
                return "FSR1-EASU+RCAS";
            }
            return cfg.lsrSharpness > 0.01f ? "FSR1-EASU(RCAS unavailable)" : "FSR1-EASU";
        }

        if (lsrShader.ensureCompiled()) {
            dest.bindWrite(true);
            lsrShader.bind();
            lsrShader.bindTexture("LowResSampler", 0, source.getColorTextureId());
            lsrShader.setVec2("SourceTexelSize", 1.0f / source.width, 1.0f / source.height);
            lsrShader.setFloat("Sharpness", cfg.lsrSharpness);
            PostProcessSwapChain.drawFullscreenQuad();
            return "LSR-Sharpen";
        }

        PostProcessSwapChain.blitColor(source.frameBufferId, source.viewWidth, source.viewHeight,
                dest.frameBufferId, dest.viewWidth, dest.viewHeight, true);
        return "Bilinear(shader unavailable)";
    }

    private void renderTemporalTaau(Minecraft mc, TextureTarget source, RenderTarget dest, LuxAddonConfig cfg) {
        FrameMatrixCache frame = FrameMatrixCache.get();
        int dw = dest.viewWidth;
        int dh = dest.viewHeight;
        TextureTarget currHist = historySwapChain.getOrCreate(taauToggle ? "taau_0" : "taau_1", dw, dh, true, GL11.GL_LINEAR);
        TextureTarget prevHist = historySwapChain.getOrCreate(taauToggle ? "taau_1" : "taau_0", dw, dh, true, GL11.GL_LINEAR);

        Vec3 cameraPos = mc.gameRenderer.getMainCamera().getPosition();
        boolean sameLevel = mc.level != null && prevLevelIdentity == mc.level;
        boolean sameSize = prevDestWidth == dw && prevDestHeight == dh;
        boolean smallMove = prevCamPos.distanceToSqr(cameraPos) < 36.0;
        boolean historyValid = hasTemporalHistory && sameLevel && sameSize && smallMove
                && frame.isValid() && frame.frameSerial() == prevFrameSerial + 1;

        if (historyValid) {
            Vec3 delta = cameraPos.subtract(prevCamPos);
            currentToPrev.set(prevUnjitteredViewProj).translate((float) delta.x, (float) delta.y, (float) delta.z)
                    .mul(frame.inverseViewProjection());
            currentToPrevSky.set(prevUnjitteredViewProj).mul(frame.inverseViewProjection());
        }

        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        GlStateManager._colorMask(true, true, true, true);
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, source.getDepthTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        GL13.glActiveTexture(GL13.GL_TEXTURE3);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevHist.getDepthTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        currHist.bindWrite(true);
        taauShader.bind();
        taauShader.bindTexture("LowResColor", 0, source.getColorTextureId());
        taauShader.bindTexture("LowResDepth", 1, source.getDepthTextureId());
        taauShader.bindTexture("HistoryColor", 2, prevHist.getColorTextureId());
        taauShader.bindTexture("HistoryDepth", 3, prevHist.getDepthTextureId());
        taauShader.setMat4("CurrToPrevMat", currentToPrev);
        taauShader.setMat4("CurrToPrevSkyMat", currentToPrevSky);
        taauShader.setMat4("PrevInverseProjection", prevInverseProjection);
        taauShader.setVec2("JitterUv", currentJitterUvX, currentJitterUvY);
        taauShader.setVec2("NativeTexelSize", 1.0f / dw, 1.0f / dh);
        taauShader.setInt("HistoryValid", historyValid ? 1 : 0);

        // Resolve aligned depth with color (the raw source is in jittered screen space).
        int previousDepthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_ALWAYS);
            RenderSystem.depthMask(true);
            PostProcessSwapChain.drawFullscreenQuad();
        } finally {
            RenderSystem.depthFunc(previousDepthFunc);
        }
        PostProcessSwapChain.blitDepth(currHist.frameBufferId, dw, dh, dest.frameBufferId, dw, dh);

        dest.bindWrite(true);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        if (cfg.lsrSharpness > 0.01f && lsrShader.ensureCompiled()) {
            lsrShader.bind();
            lsrShader.bindTexture("LowResSampler", 0, currHist.getColorTextureId());
            lsrShader.setVec2("SourceTexelSize", 1.0f / dw, 1.0f / dh);
            lsrShader.setFloat("Sharpness", cfg.lsrSharpness * 0.75f);
            PostProcessSwapChain.drawFullscreenQuad();
        } else {
            PostProcessSwapChain.blitColor(currHist.frameBufferId, dw, dh, dest.frameBufferId, dw, dh, false);
        }

        if (frame.isValid()) {
            prevUnjitteredViewProj.set(frame.viewProjection());
            prevInverseProjection.set(frame.inverseProjection());
            prevCamPos = cameraPos;
            prevLevelIdentity = mc.level;
            prevDestWidth = dw;
            prevDestHeight = dh;
            prevFrameSerial = frame.frameSerial();
            hasTemporalHistory = true;
            taauToggle = !taauToggle;
        } else {
            hasTemporalHistory = false;
        }
    }

    public void restoreNativeTarget(Minecraft mc) {
        if (savedNativeTarget != null) {
            ((MinecraftRenderTargetAccessor) mc).lhlux$setMainRenderTarget(savedNativeTarget);
            savedNativeTarget.bindWrite(true);
            RenderSystem.viewport(0, 0, savedNativeTarget.viewWidth, savedNativeTarget.viewHeight);
            savedNativeTarget = null;
        }
        worldPassActive = false;
    }

    private void ensureTarget(int width, int height) {
        if (scaledTarget == null) {
            scaledTarget = new TextureTarget(width, height, true, Minecraft.ON_OSX);
            scaledTarget.setFilterMode(GL11.GL_LINEAR);
            hasTemporalHistory = false;
            historySwapChain.destroyAll();
        } else if (scaledTarget.width != width || scaledTarget.height != height) {
            scaledTarget.resize(width, height, Minecraft.ON_OSX);
            scaledTarget.setFilterMode(GL11.GL_LINEAR);
            hasTemporalHistory = false;
            historySwapChain.destroyAll();
        }
    }

    public void releaseResources() {
        if (worldPassActive) {
            restoreNativeTarget(Minecraft.getInstance());
        }
        if (scaledTarget != null) {
            scaledTarget.destroyBuffers();
            scaledTarget = null;
        }
        historySwapChain.destroyAll();
        lsrShader.destroy();
        easuShader.destroy();
        rcasShader.destroy();
        taauShader.destroy();
        hasTemporalHistory = false;
        prevLevelIdentity = null;
        inactiveReason = "not rendered";
    }
}

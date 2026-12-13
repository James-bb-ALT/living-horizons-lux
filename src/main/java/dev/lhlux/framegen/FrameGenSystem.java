package dev.lhlux.framegen;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.compat.DistantHorizonsCompat;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.config.LuxAddonConfig;
import dev.lhlux.render.FrameMatrixCache;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.render.LuxShaderProgram;
import dev.lhlux.render.PostProcessSwapChain;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.ModList;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

/** Captures, generates and presents at most one intermediate before Minecraft's original real swap. */
public final class FrameGenSystem {
    private static final FrameGenSystem INSTANCE = new FrameGenSystem();
    private static final int FG_TEXTURE_UNITS = 0x7f;
    private static final long SAMPLE_NS = 1_000_000_000L;
    private static final long MAX_PAIR_NS = 50_000_000L;
    private final FramePresentationPacer pacer = new FramePresentationPacer();
    private final PostProcessSwapChain targets = new PostProcessSwapChain();
    private final LuxShaderProgram motion = shader("dual_fg_motion");
    private final LuxShaderProgram compose = shader("dual_fg_compose");
    private final Snapshot[] snapshots = {new Snapshot(), new Snapshot()};
    private final Matrix4f map = new Matrix4f();
    private final Matrix4f sky = new Matrix4f();
    private int current;
    private FrameGenMode mode = FrameGenMode.OFF;
    private ClientLevel level;
    private int width, height;
    private long worldSerial = Long.MIN_VALUE;
    private long monitor;
    private long refreshCheckedAt;
    private int refresh;
    private boolean captureReady, trackSwap, renderFailed;
    private String status = "OFF";
    private long sampleStart;
    private int realCount, generatedCount, realFps, generatedFps;

    private FrameGenSystem() {}

    private static LuxShaderProgram shader(String name) {
        return new LuxShaderProgram(name, "shaders/core/fullscreen_quad.vsh", "shaders/core/" + name + ".fsh");
    }

    public static FrameGenSystem get() { return INSTANCE; }
    public int reportedGeneratedFps() { return generatedFps; }
    public int reportedRealFps() { return realFps; }
    public String status() { return status; }

    /** Call before hand and HUD; post passes must have left the native render target current. */
    public void captureWorldDepth(Minecraft mc) {
        captureReady = false;
        LuxAddonConfig cfg = LuxAddonConfig.get();
        FrameGenMode desired = cfg.frameGenMode;
        if (!desired.isEnabled()) return;
        String blocked = checkCompatibility(mc, desired);
        if (blocked != null) {
            suspend(blocked);
            return;
        }
        RenderTarget main = mc.getMainRenderTarget();
        FrameMatrixCache frame = FrameMatrixCache.get();
        if (!frame.isValid() || main.width < 64 || main.height < 64 || main.getDepthTextureId() <= 0
                || main.width != mc.getWindow().getWidth() || main.height != mc.getWindow().getHeight()) {
            suspend("invalid world target");
            return;
        }
        if (mode != desired || level != mc.level || width != main.width || height != main.height) {
            invalidate();
            mode = desired;
            level = mc.level;
            width = main.width;
            height = main.height;
            pacer.setRefresh(refresh);
        }
        if (worldSerial == frame.frameSerial()) return;
        worldSerial = frame.frameSerial();
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        Snapshot previous = snapshots[current];
        Snapshot next = snapshots[current ^ 1];
        long now = System.nanoTime();
        if (previous.valid && (now - previous.time > MAX_PAIR_NS ||
                previous.camera.distanceToSqr(camera) >
                    cfg.frameGenMaxTeleportBlocks * cfg.frameGenMaxTeleportBlocks ||
                Math.abs(Mth.wrapDegrees(previous.yaw - frame.cameraYaw())) > cfg.frameGenMaxCameraSnapDegrees ||
                Math.abs(previous.pitch - frame.cameraPitch()) > cfg.frameGenMaxCameraSnapDegrees ||
                previous.perspective != mc.options.getCameraType().ordinal())) {
            previous.valid = false;
        }
        try (GlStateGuard guard = new GlStateGuard(FG_TEXTURE_UNITS)) {
            next.target = targets.getOrCreate("dual_scene_" + (current ^ 1), width, height, true, GL11.GL_LINEAR);
            PostProcessSwapChain.blitDepth(main.frameBufferId, width, height, next.target.frameBufferId, width, height);
            // Guard against a degenerate camera matrix before submitting either bidirectional pass.
            next.valid = frame.viewProjection().isFinite() && frame.inverseViewProjection().isFinite();
            next.viewProjection.set(frame.viewProjection());
            next.inverseViewProjection.set(frame.inverseViewProjection());
            next.skyInverse.set(frame.viewProjection()).invert();
            next.camera = camera;
            next.yaw = frame.cameraYaw();
            next.pitch = frame.cameraPitch();
            next.perspective = mc.options.getCameraType().ordinal();
            next.time = now;
            current ^= 1;
            if (!previous.valid) status = "warming";
        } catch (RuntimeException ex) {
            fail(ex);
        }
    }

    /** Fills the same frame's color after Lux world effects and before the hand/HUD. */
    public void captureWorldColor(Minecraft mc) {
        if (!mode.isEnabled() || worldSerial != FrameMatrixCache.get().frameSerial()) return;
        Snapshot next = snapshots[current];
        RenderTarget main = mc.getMainRenderTarget();
        if (!next.valid || next.target == null || main.width != width || main.height != height) return;
        try (GlStateGuard guard = new GlStateGuard(FG_TEXTURE_UNITS)) {
            color(main, next.target);
            captureReady = true;
        } catch (RuntimeException ex) {
            fail(ex);
        }
    }

    private String checkCompatibility(Minecraft mc, FrameGenMode desired) {
        if (renderFailed) return "GPU error; re-enable to retry";
        if (mc.level == null || mc.screen != null || mc.getOverlay() != null || mc.isPaused()) return "menu";
        if (ModList.get().isLoaded("pfg")) return "PFG installed";
        if (ModCompat.isExternalShaderPackActive()) return "external shader pack";
        if (mc.options.graphicsMode().get() == GraphicsStatus.FABULOUS) return "Fabulous transparency unsupported";
        if (LuxAddonConfig.get().lsrEnabled) return "disable Lux upscaling";
        if (desired == FrameGenMode.DEPTH_CAMERA_2X && ModCompat.isDistantHorizonsLoaded()
                && DistantHorizonsCompat.isDistantHorizonsRenderingActive()) return "DH depth unavailable";
        if (!mc.options.enableVsync().get()) return "enable VSync";
        long handle = mc.getWindow().getWindow();
        if (GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_FOCUSED) != GLFW.GLFW_TRUE) return "window unfocused";
        long activeMonitor = GLFW.glfwGetWindowMonitor(handle);
        if (activeMonitor == 0L) return "fullscreen required";
        long now = System.nanoTime();
        if (activeMonitor != monitor || now - refreshCheckedAt >= SAMPLE_NS) {
            refreshCheckedAt = now;
            monitor = activeMonitor;
            GLFWVidMode video = GLFW.glfwGetVideoMode(activeMonitor);
            refresh = video == null ? 0 : video.refreshRate();
            pacer.setRefresh(refresh);
        }
        if (refresh < FramePresentationPacer.MIN_REFRESH) return "90 Hz minimum";
        int limit = mc.options.framerateLimit().get();
        // Vanilla's upper slider endpoint means 'unlimited', including monitors faster than 260 Hz.
        if (limit < refresh && limit < 260) return "raise Minecraft FPS limit";
        if (!GL.getCapabilities().OpenGL32) return "OpenGL 3.2 required";
        return null;
    }

    /** Window hook: Minecraft already composed hand and HUD into main; never overwrite that target. */
    public void beforeRealSwap(long window) {
        trackSwap = false;
        if (!captureReady) {
            if (snapshots[current].valid) suspend("no fresh world");
            return;
        }
        captureReady = false;
        trackSwap = true;
        if (pacer.budget(System.nanoTime()) == 0) {
            status = pacer.isCoolingDown() ? "GPU cooling down" : "pacing";
            return;
        }
        Snapshot a = snapshots[current ^ 1];
        Snapshot b = snapshots[current];
        if (!a.valid || !b.valid) {
            status = "warming";
            return;
        }
        if (!motion.ensureCompiled() || !compose.ensureCompiled()) {
            status = "shader unavailable";
            return;
        }
        if (!GL11.glGetBoolean(GL11.GL_DOUBLEBUFFER)
                || GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) != 0) {
            status = "presentation target unavailable";
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        RenderTarget real = mc.getMainRenderTarget();
        if (real.width != width || real.height != height) {
            suspend("resize");
            trackSwap = false;
            return;
        }
        try (GlStateGuard guard = new GlStateGuard(FG_TEXTURE_UNITS)) {
            int divider = mode == FrameGenMode.OPTICAL_FLOW_2X ? 4 : 2;
            var ab = targets.getOrCreateFloat("dual_ab", width / divider, height / divider);
            var ba = targets.getOrCreateFloat("dual_ba", width / divider, height / divider);
            TextureTarget output = targets.getOrCreate("dual_gen", width, height, false, GL11.GL_NEAREST);
            if (ab == null || ba == null) {
                status = "motion target unavailable";
                return;
            }
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            GlStateManager._colorMask(true, true, true, true);
            flow(a, b, ab);
            flow(b, a, ba);
            output.bindWrite(true);
            GL13.glActiveTexture(GL13.GL_TEXTURE5);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, a.target.getDepthTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            GL13.glActiveTexture(GL13.GL_TEXTURE6);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, b.target.getDepthTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            compose.bind();
            compose.bindTexture("OldWorld", 0, a.target.getColorTextureId());
            compose.bindTexture("NewWorld", 1, b.target.getColorTextureId());
            compose.bindTexture("NewFinished", 2, real.getColorTextureId());
            compose.bindTexture("FlowAB", 3, ab.colorTextureId());
            compose.bindTexture("FlowBA", 4, ba.colorTextureId());
            compose.bindTexture("OldDepth", 5, a.target.getDepthTextureId());
            compose.bindTexture("NewDepth", 6, b.target.getDepthTextureId());
            PostProcessSwapChain.drawFullscreenQuad();
            if (!readyBeforeDeadline()) {
                pacer.rejected();
                status = "GPU/pacing budget";
                return;
            }
            // No event polling, game ticks, HUD rendering or framebuffer mutations between two swaps.
            try {
                PostProcessSwapChain.blitColor(output.frameBufferId, width, height, 0, width, height, false);
                GLFW.glfwSwapBuffers(window);
                pacer.generated(System.nanoTime());
                generatedCount++;
                status = "2x";
            } finally {
                // Restore exact current real composite for the original vanilla swap, even on failure.
                PostProcessSwapChain.blitColor(real.frameBufferId, width, height, 0, width, height, false);
            }
        } catch (RuntimeException ex) {
            fail(ex);
        }
    }

    private boolean readyBeforeDeadline() {
        long budget = pacer.budget(System.nanoTime());
        if (budget <= 0) return false;
        long fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        if (fence == 0L) return false;
        try {
            int result = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT,
                    Math.min(FramePresentationPacer.MAX_GPU_WAIT, budget));
            return (result == GL32.GL_ALREADY_SIGNALED || result == GL32.GL_CONDITION_SATISFIED)
                    && pacer.budget(System.nanoTime()) > 0;
        } finally {
            GL32.glDeleteSync(fence);
        }
    }

    public void afterRealSwap() {
        if (!trackSwap) return;
        trackSwap = false;
        long now = System.nanoTime();
        pacer.real(now);
        if (sampleStart == 0L) sampleStart = now;
        realCount++;
        long elapsed = now - sampleStart;
        if (elapsed >= SAMPLE_NS) {
            realFps = (int) Math.round(realCount * (double) SAMPLE_NS / elapsed);
            generatedFps = (int) Math.round(generatedCount * (double) SAMPLE_NS / elapsed);
            sampleStart = now;
            realCount = generatedCount = 0;
        }
    }

    private void flow(Snapshot from, Snapshot to, PostProcessSwapChain.FloatColorTarget out) {
        out.bindWrite(true);
        GL13.glActiveTexture(GL13.GL_TEXTURE2);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, from.target.getDepthTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        GL13.glActiveTexture(GL13.GL_TEXTURE3);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, to.target.getDepthTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        motion.bind();
        motion.setInt("Mode", mode == FrameGenMode.OPTICAL_FLOW_2X ? 0 : 1);
        motion.bindTexture("FromColor", 0, from.target.getColorTextureId());
        motion.bindTexture("ToColor", 1, to.target.getColorTextureId());
        motion.bindTexture("FromDepth", 2, from.target.getDepthTextureId());
        motion.bindTexture("ToDepth", 3, to.target.getDepthTextureId());
        map.set(to.viewProjection)
                .translate((float) (from.camera.x - to.camera.x), (float) (from.camera.y - to.camera.y),
                        (float) (from.camera.z - to.camera.z))
                .mul(from.inverseViewProjection);
        sky.set(to.viewProjection).mul(from.skyInverse);
        motion.setMat4("FromTo", map);
        motion.setMat4("FromToSky", sky);
        PostProcessSwapChain.drawFullscreenQuad();
    }

    private void color(RenderTarget from, RenderTarget to) {
        PostProcessSwapChain.blitColor(from.frameBufferId, width, height, to.frameBufferId, width, height, false);
    }

    private void suspend(String reason) {
        invalidate();
        status = reason;
    }

    private void fail(RuntimeException ex) {
        if (!renderFailed) LivingHorizonsLuxMod.LOGGER.warn("Lux FrameGen paused after rendering error", ex);
        renderFailed = true;
        suspend("GPU error; re-enable to retry");
    }

    private void invalidate() {
        captureReady = false;
        worldSerial = Long.MIN_VALUE;
        for (Snapshot snapshot : snapshots) snapshot.valid = false;
        pacer.reset();
        sampleStart = 0L;
        realCount = generatedCount = realFps = generatedFps = 0;
    }

    public void onConfigChanged() { releaseResources(); }

    public void releaseResources() {
        invalidate();
        renderFailed = false;
        mode = FrameGenMode.OFF;
        level = null;
        monitor = 0L;
        refresh = 0;
        status = "OFF";
        targets.destroyAll();
        motion.destroy();
        compose.destroy();
    }

    private static final class Snapshot {
        TextureTarget target;
        final Matrix4f viewProjection = new Matrix4f(), inverseViewProjection = new Matrix4f(), skyInverse = new Matrix4f();
        Vec3 camera = Vec3.ZERO;
        float yaw, pitch;
        int perspective;
        long time;
        boolean valid;
    }
}

package dev.lhlux.cloud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.lhlux.LivingHorizonsLuxMod;
import dev.lhlux.compat.ModCompat;
import dev.lhlux.render.GlStateGuard;
import dev.lhlux.shadows.CascadedShadowEngine;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.fml.ModList;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

public final class CloudRenderer {
    private static final int MAX_TILES = 224;
    private static final int TILE_UPLOADS_PER_FRAME = 3;
    private static final List<String> OTHER_PROVIDERS = List.of("betterclouds", "better_clouds", "simpleclouds",
            "better_simple_clouds", "create_sky", "createsky", "cumulus", "enhancedclouds", "weather2", "weather2remastered");
    private static final LinkedHashMap<Tile, VertexBuffer> CACHE = new LinkedHashMap<>(64, .75f, true);
    private static final PriorityQueue<DrawTile> draws = new PriorityQueue<>(Comparator.comparingDouble(DrawTile::distance));
    private static final Set<Tile> visibleKeys = new HashSet<>();
    private static final Matrix4f mvp = new Matrix4f(), drawMatrix = new Matrix4f();
    private static final FrustumIntersection frustum = new FrustumIntersection();
    private static ShaderInstance shader;
    private static long nextDhCheck;
    private static int dhState;
    private static Boolean externalProvider;
    private static CloudShape.Style previousStyle;
    private static CloudShape.Quality previousQuality;
    private static float previousCoverage;
    private static boolean renderFailed;
    private static CloudOwnership.Status lastReported;

    private record Tile(int layer, int x, int z) {}
    private record DrawTile(Tile key, float x, float y, float z, double distance) {}

    public static void registerShader(RegisterShadersEvent event) {
        shader = null;
        renderFailed = false;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    new ResourceLocation(LivingHorizonsLuxMod.MOD_ID, "lux_cloud"), DefaultVertexFormat.POSITION_COLOR),
                    instance -> shader = instance);
        } catch (IOException | RuntimeException error) {
            renderFailed = true;
            LivingHorizonsLuxMod.LOGGER.warn("Lux cloud shader failed to load; keeping the existing cloud renderer", error);
        }
    }

    private static boolean externalProvider() {
        if (externalProvider == null) {
            externalProvider = OTHER_PROVIDERS.stream().anyMatch(ModList.get()::isLoaded)
                    || CloudRenderer.class.getClassLoader().getResource("net/optifine/shaders/Shaders.class") != null;
        }
        return externalProvider;
    }

    static CloudOwnership.Status status(Minecraft mc) {
        if (!CloudSettings.get().enabled) return CloudOwnership.Status.STOCK;
        boolean dh = ModCompat.isDistantHorizonsLoaded();
        long now = System.nanoTime();
        // Check live DH flags without reading config or resolving reflection per frame.
        if (dh && (nextDhCheck == 0 || now - nextDhCheck >= 0)) {
            dhState = CloudOwnership.DhAccess.state();
            nextDhCheck = now + 250_000_000L;
        }
        var state = CloudOwnership.evaluate(true, externalProvider() || ModCompat.isExternalShaderPackActive(),
                dh, dhState >= 0, (dhState & CloudOwnership.DhAccess.CLOUDS) != 0,
                (dhState & CloudOwnership.DhAccess.OVERRIDE) != 0, mc.options.getCloudsType() != CloudStatus.OFF,
                Minecraft.useShaderTransparency());
        return state == CloudOwnership.Status.READY && (shader == null || renderFailed)
                ? CloudOwnership.Status.RENDER_FAILED : state;
    }

    /** Claims the stock cloud slot only when the single-owner checks pass. */
    public static boolean render(Matrix4f view, Matrix4f projection, float tick, double cx, double cy, double cz) {
        Minecraft mc = Minecraft.getInstance();
        var settings = CloudSettings.get();
        if (!settings.enabled || mc.level == null || mc.level.dimension() != Level.OVERWORLD
                || CascadedShadowEngine.get().isShadowPassActive()
                || !ModCompat.isLivingHorizonsActive() || mc.level.effects().getCloudHeight() < 0) return false;
        var state = status(mc);
        if (state != lastReported) {
            lastReported = state;
            LivingHorizonsLuxMod.LOGGER.info("Lux clouds: {}", state);
        }
        if (state != CloudOwnership.Status.READY) return false;
        // A submerged camera never needs this pass; do not let the stock pass replace it.
        if (mc.gameRenderer.getMainCamera().getFluidInCamera() != FogType.NONE) return true;
        if (previousStyle != settings.style || previousQuality != settings.quality || previousCoverage != settings.coverage) {
            clearMeshes();
            previousStyle = settings.style;
            previousQuality = settings.quality;
            previousCoverage = settings.coverage;
        }

        // No DH depth re-projection in the stock slot. Keep the initial DH path inside
        // ordinary terrain's depth coverage instead of promising far LOD occlusion.
        int vanillaBlocks = mc.options.getEffectiveRenderDistance() * 16;
        float radius = Math.min(settings.quality.radius,
                (ModCompat.isDistantHorizonsLoaded() ? .82f : 1.8f) * vanillaBlocks);
        if (radius < 36f) return false;
        int tileSize = CloudShape.TILE * settings.quality.cell;
        var world = mc.level;
        double clock = world.getGameTime() + (double) tick;
        float sun = Mth.clamp((float) Math.cos(world.getTimeOfDay(tick) * Math.PI * 2) * 1.8f + .30f, .12f, 1f);
        float twilight = (1 - Mth.clamp(Math.abs((float) Math.cos(world.getTimeOfDay(tick) * Math.PI * 2)) * 4.5f, 0, 1))
                * (1 - world.getRainLevel(tick));
        float rain = world.getRainLevel(tick);
        var sky = world.getSkyColor(mc.gameRenderer.getMainCamera().getPosition(), tick);
        frustum.set(mvp.set(projection).mul(view), false);
        float appearanceHeight = mc.level.effects().getCloudHeight() + settings.altitudeOffset;

        draws.clear();
        visibleKeys.clear();
        for (int layer = 0; layer < settings.layers; layer++) {
            float y = (float) (appearanceHeight + layer * settings.layerSeparation - cy);
            double windX = clock * (.022 + .005 * layer) * settings.windSpeed;
            double windZ = clock * (-.007 + .002 * layer) * settings.windSpeed;
            double px = cx - windX, pz = cz - windZ;
            int minX = Mth.floor((px - radius) / tileSize), maxX = Mth.floor((px + radius) / tileSize);
            int minZ = Mth.floor((pz - radius) / tileSize), maxZ = Mth.floor((pz + radius) / tileSize);
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    float sx = (float) (x * (double) tileSize - px), sz = (float) (z * (double) tileSize - pz);
                    // DH/vanilla terrain ownership is horizontal (chunk distance), not
                    // spherical. At small render distances the upper sky must not vanish.
                    float d2 = CloudShape.horizontalTileDistanceSquared(sx, sz, tileSize);
                    if (d2 >= radius * radius || !frustum.testAab(sx, y, sz,
                            sx + tileSize, y + CloudShape.MAX_STEPS * CloudShape.STEP_Y, sz + tileSize)) continue;
                    var key = new Tile(layer, x, z);
                    visibleKeys.add(key);
                    draws.add(new DrawTile(key, sx, y, sz, d2));
                }
            }
        }

        int depthFunc = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC);
        try (var guard = new GlStateGuard(0)) {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11C.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.colorMask(true, true, true, true);
            // Two-sided walls keep the shell visible while flying through a cloud.
            RenderSystem.disableCull();
            RenderSystem.disableBlend();
            shader.safeGetUniform("CloudSky").set((float) sky.x, (float) sky.y, (float) sky.z);
            shader.safeGetUniform("CloudSun").set(sun, twilight, rain);
            setColor("CloudDay", settings.style.daylight);
            setColor("CloudShade", settings.style.shade);
            shader.safeGetUniform("CloudRange").set(radius);
            int uploads = 0;
            while (!draws.isEmpty()) {
                var item = draws.poll();
                VertexBuffer buffer = CACHE.get(item.key);
                if (!CACHE.containsKey(item.key)) {
                    if (uploads >= TILE_UPLOADS_PER_FRAME || !allocateSlot()) continue;
                    buffer = buildTile(settings, item.key);
                    CACHE.put(item.key, buffer); // Null remembers empty space.
                    uploads++;
                }
                if (buffer == null) continue;
                drawMatrix.set(view).translate(item.x, item.y, item.z);
                shader.safeGetUniform("CloudOffset").set(item.x, item.z);
                buffer.bind();
                buffer.drawWithShader(drawMatrix, projection, shader);
            }
            VertexBuffer.unbind();
            return true;
        } catch (RuntimeException | LinkageError error) {
            renderFailed = true;
            clearMeshes();
            LivingHorizonsLuxMod.LOGGER.warn("Lux cloud render disabled for this session; returning to stock clouds", error);
            return false;
        } finally {
            RenderSystem.depthFunc(depthFunc);
        }
    }

    private static boolean allocateSlot() {
        if (CACHE.size() < MAX_TILES) return true;
        var oldest = CACHE.entrySet().iterator();
        while (oldest.hasNext()) {
            var entry = oldest.next();
            if (visibleKeys.contains(entry.getKey())) continue;
            if (entry.getValue() != null) entry.getValue().close();
            oldest.remove();
            return true;
        }
        return false;
    }

    private static void setColor(String uniform, int rgb) {
        shader.safeGetUniform(uniform).set(((rgb >>> 16) & 255) / 255f, ((rgb >>> 8) & 255) / 255f, (rgb & 255) / 255f);
    }

    private static VertexBuffer buildTile(CloudSettings settings, Tile tile) {
        var builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        CloudMesh.emit(settings.style, tile.layer, tile.x, tile.z, settings.quality.cell, settings.coverage,
                (x,y,z,light) -> builder.vertex(x,y,z).color(light, light, light, 255).endVertex());
        var rendered = builder.endOrDiscardIfEmpty();
        if (rendered == null) return null;
        var buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        try {
            buffer.bind();
            buffer.upload(rendered);
            return buffer;
        } catch (RuntimeException | LinkageError error) {
            buffer.close();
            throw error;
        }
    }

    private static void clearMeshes() {
        for (var buffer : CACHE.values()) if (buffer != null) buffer.close();
        CACHE.clear();
    }

    public static void release() {
        clearMeshes();
        nextDhCheck = 0;
        lastReported = null;
        renderFailed = false;
    }

    private CloudRenderer() {}
}

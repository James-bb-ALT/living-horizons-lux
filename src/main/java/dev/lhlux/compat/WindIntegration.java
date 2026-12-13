package dev.lhlux.compat;

import dev.lhlux.config.LuxAddonConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Method;

/**
 * Clean-room wind integration supporting Immersive Winds / Living Wind (when installed)
 * with a smooth deterministic weather-reactive wind vector fallback.
 */
public final class WindIntegration {

    private static boolean probed;
    private static boolean externalWindFound;
    private static String detectedMod = "Internal";
    private static Method livingWindGetX;
    private static Method livingWindGetZ;

    private static float windX = 0.72f;
    private static float windZ = 0.34f;
    private static float windStrength = 0.65f;
    private static double driftX;
    private static double driftZ;
    private static long lastDriftNanos;

    private WindIntegration() {
    }

    public static void update(Minecraft mc) {
        if (!probed) {
            probeExternalWindMods();
        }

        ClientLevel level = mc != null ? mc.level : null;
        float rain = level != null ? level.getRainLevel(1.0f) : 0.0f;
        float thunder = level != null ? level.getThunderLevel(1.0f) : 0.0f;
        long gameTime = level != null ? level.getGameTime() : 0L;

        if (LuxAddonConfig.get().immersiveWindCompatEnabled && externalWindFound && livingWindGetX != null && livingWindGetZ != null) {
            try {
                Object rx = livingWindGetX.invoke(null);
                Object rz = livingWindGetZ.invoke(null);
                if (rx instanceof Number nx && rz instanceof Number nz) {
                    float vx = nx.floatValue();
                    float vz = nz.floatValue();
                    float len = (float) Math.sqrt(vx * vx + vz * vz);
                    if (len > 1e-4f) {
                        windX = vx / len;
                        windZ = vz / len;
                        windStrength = Math.min(3.0f, Math.max(0.2f, len));
                        return;
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to internal smooth wind
            }
        }

        // Smooth slowly rotating wind vector, boosted by rain & thunder
        double angle = (gameTime * 0.00018) + Math.sin(gameTime * 0.00005) * 0.6;
        windX = (float) Math.cos(angle);
        windZ = (float) Math.sin(angle);
        windStrength = 0.55f + rain * 0.85f + thunder * 1.15f;
    }

    public static void stepDrift(float cloudSpeed) {
        long now = System.nanoTime();
        if (lastDriftNanos == 0L) {
            lastDriftNanos = now;
            return;
        }
        double dt = Math.min(0.1, Math.max(0.0, (now - lastDriftNanos) * 1.0e-9));
        lastDriftNanos = now;
        double speed = Math.max(0.0, cloudSpeed) * 0.45 * (0.65 + 0.35 * windStrength);
        driftX += windX * speed * dt;
        driftZ += windZ * speed * dt;
    }

    public static float getDriftX() {
        return (float) driftX;
    }

    public static float getDriftZ() {
        return (float) driftZ;
    }

    private static void probeExternalWindMods() {
        probed = true;
        try {
            ModList mods = ModList.get();
            if (mods == null) return;
            if (mods.isLoaded("immersivewinds") || mods.isLoaded("immersive_winds")) {
                detectedMod = "Immersive Winds";
                externalWindFound = true;
            } else if (mods.isLoaded("livingwind")) {
                detectedMod = "Living Wind";
                try {
                    Class<?> api = Class.forName("com.macatmovie.livingwind.api.ClientWindApi");
                    livingWindGetX = api.getMethod("getWindX");
                    livingWindGetZ = api.getMethod("getWindZ");
                    externalWindFound = true;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static float getWindX() {
        return windX;
    }

    public static float getWindZ() {
        return windZ;
    }

    public static float getWindStrength() {
        return windStrength;
    }

    public static String getDetectedMod() {
        return detectedMod;
    }
}

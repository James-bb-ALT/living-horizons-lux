package dev.lhlux.compat;

import java.awt.Color;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Optional access to LH atmosphere state. An unknown binary layout leaves DH untouched. */
final class LivingAtmosphereState {
    private static final String CLIENT = "dev.thekryzzz.livinghorizons.client.";
    private static final Access ACCESS = resolve();

    record Sample(Color color, float haze, float mist, float groundDensity, float groundTop) {}

    static boolean worldLightEnabled() {
        if (ACCESS == null) return false;
        try {
            Object cfg = ACCESS.config.invoke(null);
            return (boolean) ACCESS.enabled.invoke(null, cfg)
                    && !(boolean) ACCESS.excluded.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    static Sample sample(float tick) {
        if (ACCESS == null) return null;
        try {
            Object cfg = ACCESS.config.invoke(null);
            float haze = ACCESS.aerial.getBoolean(cfg) ? (float) ACCESS.strength.getDouble(cfg) : 0;
            float mist = ACCESS.biome.getBoolean(cfg) ? ((Number) ACCESS.mist.invoke(null, tick)).floatValue() : 0;
            float ground = ((Number) ACCESS.density.invoke(null, tick)).floatValue();
            float top = ((Number) ACCESS.top.invoke(null)).floatValue();
            float[] color = (float[]) ACCESS.color.invoke(null);
            if (color == null || color.length < 3 || !Float.isFinite(top)) return null;
            if (Math.max(Math.max(unit(haze), unit(mist)), unit(ground)) <= .0002f) return null;
            return new Sample(new Color(unit(color[0]), unit(color[1]), unit(color[2])),
                    unit(haze), unit(mist), unit(ground), top);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    static float unit(float value) {
        return Float.isFinite(value) ? Math.max(0, Math.min(1, value)) : 0;
    }

    private record Access(Method config, Method enabled, Method excluded, Method color, Method mist,
                          Method density, Method top, Field aerial, Field strength, Field biome) {}

    private static Access resolve() {
        try {
            Class<?> cfg = Class.forName("dev.thekryzzz.livinghorizons.config.LivingHorizonsConfig");
            Class<?> worldLight = Class.forName(CLIENT + "grade.WorldLight");
            Method enabled = worldLight.getDeclaredMethod("enabled", cfg);
            if (!enabled.trySetAccessible()) return null;
            Class<?> ground = Class.forName(CLIENT + "GroundFog");
            return new Access(cfg.getMethod("get"), enabled, Class.forName(CLIENT + "Exclusions").getMethod("active"),
                    Class.forName(CLIENT + "FogTweaks").getMethod("hazeColor"),
                    Class.forName(CLIENT + "BiomeFog").getMethod("mist", float.class),
                    ground.getMethod("density", float.class), ground.getMethod("top"),
                    cfg.getField("aerialPerspective"), cfg.getField("aerialStrength"), cfg.getField("biomeFog"));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return null;
        }
    }
}

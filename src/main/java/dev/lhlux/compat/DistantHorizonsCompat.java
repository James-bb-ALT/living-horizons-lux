package dev.lhlux.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Optional bridge. Resolve API members once, but read delayed config and the current render mode live. */
public final class DistantHorizonsCompat {
    private static final Access ACCESS = resolve();

    private DistantHorizonsCompat() {}

    public static boolean isDistantHorizonsApiAvailable() {
        return ACCESS != null;
    }

    public static boolean isDistantHorizonsRenderingActive() {
        if (!ModCompat.isDistantHorizonsLoaded()) return false;
        if (ACCESS == null) return true;
        try {
            Object config = ACCESS.configs().get(null);
            if (config != null) {
                Object graphics = ACCESS.graphics().invoke(config);
                Object enabled = ACCESS.renderingEnabled().invoke(graphics);
                Object value = ACCESS.getValue().invoke(enabled);
                if (value instanceof Boolean b) return b;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Fail closed for features which would otherwise discard or mis-size DH's buffers.
        }
        return true;
    }

    private static Access resolve() {
        try {
            ClassLoader loader = DistantHorizonsCompat.class.getClassLoader();
            String base = "com.seibel.distanthorizons.api.";
            Class<?> delayed = Class.forName(base + "DhApi$Delayed", false, loader);
            Class<?> config = Class.forName(base + "interfaces.config.IDhApiConfig", false, loader);
            Class<?> graphics = Class.forName(base + "interfaces.config.client.IDhApiGraphicsConfig", false, loader);
            Class<?> value = Class.forName(base + "interfaces.config.IDhApiConfigValue", false, loader);
            return new Access(delayed.getField("configs"), config.getMethod("graphics"),
                    graphics.getMethod("renderingEnabled"), value.getMethod("getValue"));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private record Access(Field configs, Method graphics, Method renderingEnabled, Method getValue) {}
}

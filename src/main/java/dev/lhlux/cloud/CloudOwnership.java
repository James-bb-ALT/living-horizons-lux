package dev.lhlux.cloud;

import com.seibel.distanthorizons.api.DhApi;

final class CloudOwnership {
    enum Status {
        STOCK, EXTERNAL, DH_UNAVAILABLE, DH_CLOUDS, DH_OVERRIDE, NO_SLOT, FABULOUS, READY, RENDER_FAILED
    }

    static Status evaluate(boolean enabled, boolean external, boolean dhLoaded, boolean dhAvailable,
                           boolean dhClouds, boolean dhOverride, boolean cloudSlot, boolean fabulous) {
        if (!enabled) return Status.STOCK;
        if (external) return Status.EXTERNAL;
        if (dhLoaded && !dhAvailable) return Status.DH_UNAVAILABLE;
        if (dhLoaded && dhClouds) return Status.DH_CLOUDS;
        if (dhLoaded && dhOverride) return Status.DH_OVERRIDE;
        if (!cloudSlot) return Status.NO_SLOT;
        if (fabulous) return Status.FABULOUS;
        return Status.READY;
    }

    // Optional DH classes are only initialized in this class when DH is present.
    static final class DhAccess {
        static final int UNAVAILABLE = -1, CLOUDS = 1, OVERRIDE = 2;

        private static Object overrideEntry;
        private static java.lang.reflect.Method getOverride;

        static int state() {
            try {
                if (DhApi.getApiMajorVersion() != 7) return UNAVAILABLE;
                var config = DhApi.Delayed.configs;
                if (config == null) return UNAVAILABLE;
                var clouds = config.graphics().genericRendering().cloudRenderingEnabled();
                if (getOverride == null) {
                    var graphics = Class.forName("com.seibel.distanthorizons.core.config.Config$Client$Advanced$Graphics");
                    overrideEntry = graphics.getField("overrideVanillaGraphicsSettings").get(null);
                    getOverride = overrideEntry.getClass().getMethod("get");
                }
                var override = getOverride.invoke(overrideEntry);
                return (Boolean.TRUE.equals(clouds.getValue()) ? CLOUDS : 0)
                        | (Boolean.TRUE.equals(override) ? OVERRIDE : 0);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                return UNAVAILABLE;
            }
        }
    }

    private CloudOwnership() {}
}

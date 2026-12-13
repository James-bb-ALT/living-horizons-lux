package dev.lhlux.compat;

import dev.lhlux.LivingHorizonsLuxMod;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Optional reflective bridge to Distant Horizons (2.x / 3.3.3+) so we never hard-require DH at compile or runtime.
 */
public final class DistantHorizonsCompat {
    private static volatile boolean probed;
    private static boolean apiAvailable;
    private static Object dhGraphicsConfig;
    private static Method worldRenderEnabledMethod;
    private static Object dhRenderProxy;
    private static Method dhGetDepthTexGlIdMethod;
    private static Method dhNearClipMethod;
    private static Method dhFarClipMethod;

    private DistantHorizonsCompat() {
    }

    private static void probe() {
        if (probed) {
            return;
        }
        synchronized (DistantHorizonsCompat.class) {
            if (probed) {
                return;
            }
            // Check DH public DhApi first
            try {
                Class<?> dhApiClass = Class.forName("com.seibel.distanthorizons.api.DhApi");
                Field delayedField = dhApiClass.getField("Delayed");
                Object delayed = delayedField.get(null);
                if (delayed != null) {
                    try {
                        Field configsField = delayed.getClass().getField("configs");
                        Object configs = configsField.get(delayed);
                        if (configs != null) {
                            Method graphicsMethod = configs.getClass().getMethod("graphics");
                            Object graphics = graphicsMethod.invoke(configs);
                            if (graphics != null) {
                                worldRenderEnabledMethod = graphics.getClass().getMethod("renderingEnabled");
                                dhGraphicsConfig = graphics;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        Field renderProxyField = delayed.getClass().getField("renderProxy");
                        dhRenderProxy = renderProxyField.get(delayed);
                        if (dhRenderProxy != null) {
                            dhGetDepthTexGlIdMethod = dhRenderProxy.getClass().getMethod("getDhDepthTextureGlId");
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        Class<?> renderUtilCls = Class.forName("com.seibel.distanthorizons.core.util.RenderUtil");
                        dhNearClipMethod = renderUtilCls.getMethod("getNearClipPlaneInBlocks");
                        dhFarClipMethod = renderUtilCls.getMethod("getFarClipPlaneDistanceInBlocks");
                    } catch (Throwable ignored) {
                    }
                }
                apiAvailable = true;
            } catch (Throwable t) {
                // Fallback: DH 3.3.3 internal ClientApi presence check
                try {
                    Class.forName("com.seibel.distanthorizons.core.api.internal.ClientApi", false, DistantHorizonsCompat.class.getClassLoader());
                    apiAvailable = true;
                } catch (Throwable t2) {
                    LivingHorizonsLuxMod.LOGGER.debug("Distant Horizons API not present: {}", t.getMessage());
                }
            }
            probed = true;
        }
    }

    public static boolean isDistantHorizonsApiAvailable() {
        probe();
        return apiAvailable;
    }

    public static boolean isDistantHorizonsRenderingActive() {
        if (!ModCompat.isDistantHorizonsLoaded()) {
            return false;
        }
        probe();
        if (dhGraphicsConfig != null && worldRenderEnabledMethod != null) {
            try {
                Object res = worldRenderEnabledMethod.invoke(dhGraphicsConfig);
                if (res != null) {
                    Method getValue = res.getClass().getMethod("getValue");
                    Object val = getValue.invoke(res);
                    if (val instanceof Boolean b) {
                        return b;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    public static int getDhDepthTextureId() {
        if (!isDistantHorizonsRenderingActive()) {
            return 0;
        }
        if (dhRenderProxy != null && dhGetDepthTexGlIdMethod != null) {
            try {
                Object result = dhGetDepthTexGlIdMethod.invoke(dhRenderProxy);
                if (result != null) {
                    Field successField = result.getClass().getField("success");
                    Field payloadField = result.getClass().getField("payload");
                    if (Boolean.TRUE.equals(successField.get(result)) && payloadField.get(result) instanceof Integer id && id > 0) {
                        return id;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    public static boolean buildDhViewProj(
            org.joml.Matrix4f baseProjection,
            org.joml.Matrix4f viewRotation,
            org.joml.Matrix4f outViewProj
    ) {
        if (baseProjection == null || viewRotation == null || outViewProj == null) {
            return false;
        }
        float near = 12.0f;
        float far = 16384.0f;
        try {
            if (dhNearClipMethod != null && dhNearClipMethod.invoke(null) instanceof Float f && f > 0.05f) {
                near = f;
            }
            if (dhFarClipMethod != null && dhFarClipMethod.invoke(null) instanceof Float f && f > near + 16.0f) {
                far = f;
            }
        } catch (Throwable ignored) {
        }
        org.joml.Matrix4f dhProj = new org.joml.Matrix4f(baseProjection);
        dhProj.m22((far + near) / (near - far));
        dhProj.m32((2.0f * far * near) / (near - far));
        outViewProj.set(dhProj).mul(viewRotation);
        return true;
    }

    public static boolean buildDhInverseViewProj(
            org.joml.Matrix4f baseProjection,
            org.joml.Matrix4f viewRotation,
            org.joml.Matrix4f outInvViewProj
    ) {
        if (!buildDhViewProj(baseProjection, viewRotation, outInvViewProj)) {
            return false;
        }
        outInvViewProj.invert();
        return true;
    }
}

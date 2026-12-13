package dev.lhlux.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Optional bridge. Resolve API members once, but read delayed config and the current render mode live. */
public final class DistantHorizonsCompat {
    private static final Access ACCESS = resolve();
    private static volatile boolean depthProbed;
    private static Object dhRenderProxy;
    private static Method dhGetDepthTexGlIdMethod;
    private static Method dhNearClipMethod;
    private static Method dhFarClipMethod;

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

    private static void ensureDepthProbed() {
        if (depthProbed) {
            return;
        }
        synchronized (DistantHorizonsCompat.class) {
            if (depthProbed) {
                return;
            }
            try {
                Class<?> dhApiClass = Class.forName("com.seibel.distanthorizons.api.DhApi");
                Object delayed = dhApiClass.getField("Delayed").get(null);
                if (delayed != null) {
                    try {
                        dhRenderProxy = delayed.getClass().getField("renderProxy").get(delayed);
                        if (dhRenderProxy != null) {
                            dhGetDepthTexGlIdMethod = dhRenderProxy.getClass().getMethod("getDhDepthTextureGlId");
                        }
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                Class<?> renderUtilCls = Class.forName("com.seibel.distanthorizons.core.util.RenderUtil");
                dhNearClipMethod = renderUtilCls.getMethod("getNearClipPlaneInBlocks");
                dhFarClipMethod = renderUtilCls.getMethod("getFarClipPlaneDistanceInBlocks");
            } catch (Throwable ignored) {
            }
            depthProbed = true;
        }
    }

    public static int getDhDepthTextureId() {
        if (!isDistantHorizonsRenderingActive()) {
            return 0;
        }
        ensureDepthProbed();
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
        ensureDepthProbed();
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

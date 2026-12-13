package dev.lhlux.post;

import dev.lhlux.LivingHorizonsLuxMod;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.minecraftforge.fml.loading.FMLPaths;
import org.joml.Matrix4f;

/**
 * Clean-room MIT JNI bridge for an optional user-supplied native upscaler DLL
 * (e.g. a custom C++ WGL_NV_DX_interop2 + D3D12 bridge built against official
 * NVIDIA Streamline/NGX or AMD FidelityFX SDKs).
 *
 * No third-party proprietary binaries are bundled; when no user DLL is provided,
 * callers seamlessly fall back to Living Horizons: Lux's built-in GLSL TAAU/FSR1.
 */
public final class NativeUpscalerBridge {

    private static final NativeUpscalerBridge INSTANCE = new NativeUpscalerBridge();
    private static final String PROP_DLL_PATH = "lhlux.nativeUpscalerDll";

    private volatile boolean probed;
    private volatile boolean loaded;
    private volatile boolean initialized;
    private int lastInW;
    private int lastInH;
    private int lastOutW;
    private int lastOutH;
    private final float[] viewProjBuf = new float[16];
    private final float[] prevViewProjBuf = new float[16];

    private NativeUpscalerBridge() {
    }

    public static NativeUpscalerBridge get() {
        return INSTANCE;
    }

    public boolean isAvailable() {
        ensureLoaded();
        return loaded;
    }

    public boolean tryUpscale(
            int srcColorTex,
            int srcDepthTex,
            int dstColorTex,
            int inW,
            int inH,
            int outW,
            int outH,
            float jitterX,
            float jitterY,
            float sharpness,
            boolean resetHistory,
            Matrix4f viewProj,
            Matrix4f prevViewProj
    ) {
        ensureLoaded();
        if (!loaded) {
            return false;
        }
        try {
            if (!initialized) {
                if (!nativeInit()) {
                    loaded = false;
                    return false;
                }
                initialized = true;
            }
            if (inW != lastInW || inH != lastInH || outW != lastOutW || outH != lastOutH) {
                if (!nativeResize(inW, inH, outW, outH)) {
                    return false;
                }
                lastInW = inW;
                lastInH = inH;
                lastOutW = outW;
                lastOutH = outH;
            }
            viewProj.get(viewProjBuf);
            prevViewProj.get(prevViewProjBuf);
            return nativeEvaluateUpscale(
                    srcColorTex, srcDepthTex, dstColorTex,
                    inW, inH, outW, outH,
                    jitterX, jitterY, sharpness, resetHistory,
                    viewProjBuf, prevViewProjBuf
            );
        } catch (UnsatisfiedLinkError e) {
            LivingHorizonsLuxMod.LOGGER.warn("NativeUpscalerBridge JNI symbol missing ({}); falling back to GLSL TAAU.", e.getMessage());
            loaded = false;
            return false;
        } catch (Throwable t) {
            LivingHorizonsLuxMod.LOGGER.warn("NativeUpscalerBridge evaluation error; falling back to GLSL TAAU.", t);
            return false;
        }
    }

    public void shutdown() {
        if (initialized) {
            try {
                nativeShutdown();
            } catch (Throwable ignored) {
            }
            initialized = false;
        }
        lastInW = 0;
        lastInH = 0;
        lastOutW = 0;
        lastOutH = 0;
    }

    private void ensureLoaded() {
        if (probed) {
            return;
        }
        synchronized (this) {
            if (probed) {
                return;
            }
            probed = true;
            Path dll = resolveUserDllPath();
            if (dll == null || !Files.isRegularFile(dll)) {
                return;
            }
            try {
                preloadDependencies(dll.getParent());
                System.load(dll.toAbsolutePath().toString());
                loaded = true;
                LivingHorizonsLuxMod.LOGGER.info("Loaded user-supplied native upscaler DLL: {}", dll.toAbsolutePath());
            } catch (Throwable t) {
                LivingHorizonsLuxMod.LOGGER.warn("Failed to load user-supplied native upscaler DLL '{}': {}", dll, t.getMessage());
                loaded = false;
            }
        }
    }

    private static void preloadDependencies(Path nativeDir) {
        if (nativeDir == null) {
            return;
        }
        String[] deps = { "nvngx_dlss.dll", "nvngx_dlssg.dll", "amd_fidelityfx_dx12.dll" };
        for (String dep : deps) {
            Path depPath = nativeDir.resolve(dep);
            if (Files.isRegularFile(depPath)) {
                try {
                    System.load(depPath.toAbsolutePath().toString());
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Path resolveUserDllPath() {
        String prop = System.getProperty(PROP_DLL_PATH, "").trim();
        if (!prop.isEmpty()) {
            return Path.of(prop);
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            Path cfgDir = FMLPaths.CONFIGDIR.get();
            if (cfgDir != null) {
                Path nativeDir = cfgDir.resolve("livinghorizons_lux").resolve("native");
                if (os.contains("win")) {
                    Path lhluxDll = nativeDir.resolve("lhlux_upscaler.dll");
                    if (Files.isRegularFile(lhluxDll)) {
                        return lhluxDll;
                    }
                    Path metalDll = nativeDir.resolve("metalupscaler_dlss.dll");
                    if (Files.isRegularFile(metalDll)) {
                        return metalDll;
                    }
                    return lhluxDll;
                }
                String libName = os.contains("mac") ? "liblhlux_upscaler.dylib" : "liblhlux_upscaler.so";
                return nativeDir.resolve(libName);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static native boolean nativeInit();

    private static native boolean nativeResize(int inW, int inH, int outW, int outH);

    private static native boolean nativeEvaluateUpscale(
            int srcColorTex,
            int srcDepthTex,
            int dstColorTex,
            int inW,
            int inH,
            int outW,
            int outH,
            float jitterX,
            float jitterY,
            float sharpness,
            boolean resetHistory,
            float[] viewProj,
            float[] prevViewProj
    );

    private static native void nativeShutdown();
}

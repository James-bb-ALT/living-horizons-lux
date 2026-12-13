package dev.lhlux.gpu;

import dev.lhlux.LivingHorizonsLuxMod;
import net.minecraftforge.fml.loading.FMLPaths;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opencl.CL;
import org.lwjgl.opencl.CL10;
import org.lwjgl.opencl.CLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Clean-room OpenCL GPU compute runtime for Living Horizons: Lux.
 *
 * Follows the battle-tested patterns from gpu-pregenerator:
 * - Discrete GPU scoring (NVIDIA > AMD > Intel/Other)
 * - In-order CL10 command queue (no GL/CL interop fragility)
 * - Persistent SHA-256 keyed .clbin disk cache with atomic move
 * - Mandatory startup selfTest() with graceful fallback to CPU/GLSL
 * - Synchronized dispatch & explicit MemoryUtil cleanup
 */
public final class LuxOpenClRuntime implements AutoCloseable {

    private static volatile LuxOpenClRuntime instance;
    private static volatile boolean initialized;

    private final long platform;
    private final long device;
    private final long context;
    private final long queue;
    private final String deviceName;
    private final String driverVersion;
    private final String vendor;
    private final long localWorkSize;
    private final String buildOptions;
    private final Path cacheDir;
    private final Map<String, Long> programCache = new HashMap<>();
    private final Map<String, Long> kernelCache = new HashMap<>();
    private volatile boolean available;
    private volatile String statusSummary;

    private static final String SELF_TEST_KERNEL =
            "__kernel void lhlux_selftest(__global const float* a, __global float* out, const int n) {\n" +
            "    int gid = get_global_id(0);\n" +
            "    if (gid >= n) return;\n" +
            "    out[gid] = a[gid] * 2.0f + 1.0f;\n" +
            "}\n";

    private LuxOpenClRuntime() {
        long selPlatform = 0L;
        long selDevice = 0L;
        long ctx = 0L;
        long cmdQueue = 0L;
        String devName = "None";
        String drvVer = "Unknown";
        String vend = "Unknown";
        long lws = 64L;
        String opts = "";
        Path cDir = resolveCacheDir();

        boolean ok = false;
        String summary = "CPU/GLSL fallback";

        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer numPlatforms = stack.mallocInt(1);
            int err = CL10.clGetPlatformIDs(null, numPlatforms);
            if (err != CL10.CL_SUCCESS || numPlatforms.get(0) <= 0) {
                summary = "OpenCL unavailable (no platforms)";
            } else {
                PointerBuffer platforms = stack.mallocPointer(numPlatforms.get(0));
                CL10.clGetPlatformIDs(platforms, (IntBuffer) null);

                int bestScore = Integer.MIN_VALUE;
                for (int p = 0; p < platforms.capacity(); p++) {
                    long plat = platforms.get(p);
                    IntBuffer numDevs = stack.mallocInt(1);
                    if (CL10.clGetDeviceIDs(plat, CL10.CL_DEVICE_TYPE_GPU, null, numDevs) != CL10.CL_SUCCESS
                            || numDevs.get(0) <= 0) {
                        continue;
                    }
                    PointerBuffer devs = stack.mallocPointer(numDevs.get(0));
                    if (CL10.clGetDeviceIDs(plat, CL10.CL_DEVICE_TYPE_GPU, devs, (IntBuffer) null) != CL10.CL_SUCCESS) {
                        continue;
                    }
                    CLCapabilities platCaps = CL.createPlatformCapabilities(plat);
                    for (int d = 0; d < devs.capacity(); d++) {
                        long dev = devs.get(d);
                        CL.createDeviceCapabilities(dev, platCaps);
                        String name = getDeviceString(dev, CL10.CL_DEVICE_NAME);
                        String vendorStr = getDeviceString(dev, CL10.CL_DEVICE_VENDOR);
                        String driverStr = getDeviceString(dev, CL10.CL_DRIVER_VERSION);
                        String lower = (name + " " + vendorStr).toLowerCase(Locale.ROOT);
                        int score = 10;
                        if (lower.contains("nvidia") || lower.contains("geforce") || lower.contains("rtx") || lower.contains("gtx")) {
                            score += 100;
                        } else if (lower.contains("amd") || lower.contains("radeon")) {
                            score += 80;
                        } else if (lower.contains("intel")) {
                            score += 30;
                        }
                        if (score > bestScore) {
                            bestScore = score;
                            selPlatform = plat;
                            selDevice = dev;
                            devName = name;
                            drvVer = driverStr;
                            vend = vendorStr;
                        }
                    }
                }

                if (selDevice != 0L) {
                    String lowerV = (devName + " " + vend).toLowerCase(Locale.ROOT);
                    if (lowerV.contains("nvidia")) {
                        lws = 128L;
                        opts = "-cl-mad-enable";
                    } else if (lowerV.contains("amd") || lowerV.contains("radeon")) {
                        lws = 64L;
                        opts = "-cl-mad-enable";
                    } else {
                        lws = 64L;
                        opts = "";
                    }

                    PointerBuffer ctxProps = stack.pointers(CL10.CL_CONTEXT_PLATFORM, selPlatform, 0L);
                    IntBuffer errBuf = stack.mallocInt(1);
                    ctx = CL10.clCreateContext(ctxProps, selDevice, null, 0L, errBuf);
                    if (errBuf.get(0) == CL10.CL_SUCCESS && ctx != 0L) {
                        cmdQueue = CL10.clCreateCommandQueue(ctx, selDevice, 0L, errBuf);
                        if (errBuf.get(0) == CL10.CL_SUCCESS && cmdQueue != 0L) {
                            ok = true;
                            summary = "OpenCL GPU: " + devName;
                        }
                    }
                } else {
                    summary = "OpenCL unavailable (no GPU device)";
                }
            }
        } catch (Throwable t) {
            summary = "OpenCL unavailable (" + t.getClass().getSimpleName() + ")";
            LivingHorizonsLuxMod.LOGGER.info("[LH:Lux] OpenCL probe fallback: {}", t.toString());
        }

        this.platform = selPlatform;
        this.device = selDevice;
        this.context = ctx;
        this.queue = cmdQueue;
        this.deviceName = devName;
        this.driverVersion = drvVer;
        this.vendor = vend;
        this.localWorkSize = lws;
        this.buildOptions = opts;
        this.cacheDir = cDir;
        this.available = ok;
        this.statusSummary = summary;

        if (this.available && !runSelfTest()) {
            LivingHorizonsLuxMod.LOGGER.warn("[LH:Lux] OpenCL self-test failed on {}; falling back to CPU/GLSL.", devName);
            this.available = false;
            this.statusSummary = "OpenCL self-test failed (fallback)";
            close();
        } else if (this.available) {
            LivingHorizonsLuxMod.LOGGER.info("[LH:Lux] OpenCL GPU compute active: {} (driver={}, lws={})",
                    devName, drvVer, lws);
        }
    }

    public static LuxOpenClRuntime get() {
        if (!initialized) {
            synchronized (LuxOpenClRuntime.class) {
                if (!initialized) {
                    instance = new LuxOpenClRuntime();
                    initialized = true;
                }
            }
        }
        return instance;
    }

    public boolean isAvailable() {
        return available;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public String getStatusSummary() {
        return statusSummary;
    }

    public long getContext() {
        return context;
    }

    public long getQueue() {
        return queue;
    }

    public long getLocalWorkSize() {
        return localWorkSize;
    }

    public long alignGlobalSize(int totalItems) {
        long n = Math.max(1, totalItems);
        return ((n + localWorkSize - 1L) / localWorkSize) * localWorkSize;
    }

    public synchronized long getOrCompileKernel(String key, String source, String kernelName) {
        if (!available) return 0L;
        String fullKey = key + "::" + kernelName;
        Long cached = kernelCache.get(fullKey);
        if (cached != null && cached != 0L) return cached;

        long program = programCache.computeIfAbsent(key, k -> buildProgramWithCache(k, source));
        if (program == 0L) return 0L;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer errBuf = stack.mallocInt(1);
            long kernel = CL10.clCreateKernel(program, kernelName, errBuf);
            if (errBuf.get(0) != CL10.CL_SUCCESS || kernel == 0L) {
                LivingHorizonsLuxMod.LOGGER.warn("[LH:Lux] clCreateKernel({}) failed: {}", kernelName, errBuf.get(0));
                return 0L;
            }
            kernelCache.put(fullKey, kernel);
            return kernel;
        }
    }

    private long buildProgramWithCache(String key, String source) {
        String hash = computeCacheKey(source, buildOptions, vendor, deviceName, driverVersion);
        Path binPath = cacheDir != null ? cacheDir.resolve(key + "_" + hash + ".clbin") : null;

        if (binPath != null && Files.isRegularFile(binPath)) {
            long fromBin = tryLoadBinary(binPath);
            if (fromBin != 0L) return fromBin;
            try {
                Files.deleteIfExists(binPath);
            } catch (Exception ignored) {
            }
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer errBuf = stack.mallocInt(1);
            long program = CL10.clCreateProgramWithSource(context, source, errBuf);
            if (errBuf.get(0) != CL10.CL_SUCCESS || program == 0L) {
                return 0L;
            }
            int buildErr = CL10.clBuildProgram(program, device, buildOptions, null, 0L);
            if (buildErr != CL10.CL_SUCCESS) {
                String log = getBuildLog(program, device);
                LivingHorizonsLuxMod.LOGGER.warn("[LH:Lux] OpenCL build failed for {} ({}): {}", key, buildErr, log);
                CL10.clReleaseProgram(program);
                return 0L;
            }
            if (binPath != null) {
                saveBinary(program, binPath);
            }
            return program;
        }
    }

    private long tryLoadBinary(Path binPath) {
        ByteBuffer buf = null;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            byte[] bytes = Files.readAllBytes(binPath);
            if (bytes.length == 0) return 0L;
            buf = MemoryUtil.memAlloc(bytes.length);
            buf.put(bytes).flip();

            PointerBuffer devBuf = stack.pointers(device);
            IntBuffer binStatus = stack.mallocInt(1);
            IntBuffer errBuf = stack.mallocInt(1);
            long program = CL10.clCreateProgramWithBinary(context, devBuf, buf, binStatus, errBuf);
            if (errBuf.get(0) != CL10.CL_SUCCESS || binStatus.get(0) != CL10.CL_SUCCESS || program == 0L) {
                if (program != 0L) CL10.clReleaseProgram(program);
                return 0L;
            }
            if (CL10.clBuildProgram(program, device, buildOptions, null, 0L) != CL10.CL_SUCCESS) {
                CL10.clReleaseProgram(program);
                return 0L;
            }
            return program;
        } catch (Throwable ignored) {
            return 0L;
        } finally {
            if (buf != null) MemoryUtil.memFree(buf);
        }
    }

    private void saveBinary(long program, Path binPath) {
        ByteBuffer binBuf = null;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer sizes = stack.mallocPointer(1);
            if (CL10.clGetProgramInfo(program, CL10.CL_PROGRAM_BINARY_SIZES, sizes, null) != CL10.CL_SUCCESS) {
                return;
            }
            int size = (int) sizes.get(0);
            if (size <= 0) return;

            binBuf = MemoryUtil.memAlloc(size);
            PointerBuffer ptrs = stack.pointers(binBuf);
            if (CL10.clGetProgramInfo(program, CL10.CL_PROGRAM_BINARIES, ptrs, null) != CL10.CL_SUCCESS) {
                return;
            }
            byte[] out = new byte[size];
            binBuf.get(out);
            Files.createDirectories(binPath.getParent());
            Path tmp = binPath.resolveSibling(binPath.getFileName() + ".tmp");
            Files.write(tmp, out);
            Files.move(tmp, binPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable ignored) {
        } finally {
            if (binBuf != null) MemoryUtil.memFree(binBuf);
        }
    }

    private boolean runSelfTest() {
        long kernel = getOrCompileKernel("selftest", SELF_TEST_KERNEL, "lhlux_selftest");
        if (kernel == 0L) return false;

        final int n = 64;
        FloatBuffer inHost = MemoryUtil.memAllocFloat(n);
        FloatBuffer outHost = MemoryUtil.memAllocFloat(n);
        long inMem = 0L;
        long outMem = 0L;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (int i = 0; i < n; i++) {
                inHost.put(i, i * 0.5f);
            }
            IntBuffer errBuf = stack.mallocInt(1);
            inMem = CL10.clCreateBuffer(context, CL10.CL_MEM_READ_ONLY | CL10.CL_MEM_COPY_HOST_PTR, inHost, errBuf);
            if (errBuf.get(0) != CL10.CL_SUCCESS) return false;
            outMem = CL10.clCreateBuffer(context, CL10.CL_MEM_WRITE_ONLY, (long) n * Float.BYTES, errBuf);
            if (errBuf.get(0) != CL10.CL_SUCCESS) return false;

            CL10.clSetKernelArg1p(kernel, 0, inMem);
            CL10.clSetKernelArg1p(kernel, 1, outMem);
            CL10.clSetKernelArg1i(kernel, 2, n);

            PointerBuffer gws = stack.pointers(alignGlobalSize(n));
            PointerBuffer lws = stack.pointers(localWorkSize);
            if (CL10.clEnqueueNDRangeKernel(queue, kernel, 1, null, gws, lws, null, null) != CL10.CL_SUCCESS) {
                return false;
            }
            if (CL10.clEnqueueReadBuffer(queue, outMem, true, 0L, outHost, null, null) != CL10.CL_SUCCESS) {
                return false;
            }

            for (int i = 0; i < n; i++) {
                float expected = (i * 0.5f) * 2.0f + 1.0f;
                if (Math.abs(outHost.get(i) - expected) > 1e-3f) {
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (inMem != 0L) CL10.clReleaseMemObject(inMem);
            if (outMem != 0L) CL10.clReleaseMemObject(outMem);
            MemoryUtil.memFree(inHost);
            MemoryUtil.memFree(outHost);
        }
    }

    public static String computeCacheKey(String source, String buildOpts, String vendor, String device, String driver) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payload = source + "|" + buildOpts + "|" + vendor + "|" + device + "|" + driver;
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(source.hashCode());
        }
    }

    private static Path resolveCacheDir() {
        try {
            return FMLPaths.GAMEDIR.get().resolve("cache").resolve("livinghorizons_lux").resolve("opencl");
        } catch (Throwable t) {
            return Path.of(System.getProperty("java.io.tmpdir"), "lhlux-opencl-cache");
        }
    }

    private static String getDeviceString(long dev, int param) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer sizeBuf = stack.mallocPointer(1);
            if (CL10.clGetDeviceInfo(dev, param, (ByteBuffer) null, sizeBuf) != CL10.CL_SUCCESS) {
                return "Unknown";
            }
            int size = (int) sizeBuf.get(0);
            if (size <= 1) return "Unknown";
            ByteBuffer buf = stack.malloc(size);
            if (CL10.clGetDeviceInfo(dev, param, buf, null) != CL10.CL_SUCCESS) {
                return "Unknown";
            }
            return MemoryUtil.memUTF8(buf, size - 1).trim();
        }
    }

    private static String getBuildLog(long program, long dev) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer sizeBuf = stack.mallocPointer(1);
            CL10.clGetProgramBuildInfo(program, dev, CL10.CL_PROGRAM_BUILD_LOG, (ByteBuffer) null, sizeBuf);
            int size = (int) sizeBuf.get(0);
            if (size <= 1) return "";
            ByteBuffer buf = MemoryUtil.memAlloc(size);
            try {
                CL10.clGetProgramBuildInfo(program, dev, CL10.CL_PROGRAM_BUILD_LOG, buf, null);
                return MemoryUtil.memUTF8(buf, size - 1).trim();
            } finally {
                MemoryUtil.memFree(buf);
            }
        } catch (Throwable t) {
            return "";
        }
    }

    @Override
    public synchronized void close() {
        available = false;
        try {
            if (queue != 0L) CL10.clFinish(queue);
        } catch (Throwable ignored) {
        }
        for (Long k : kernelCache.values()) {
            if (k != null && k != 0L) CL10.clReleaseKernel(k);
        }
        kernelCache.clear();
        for (Long p : programCache.values()) {
            if (p != null && p != 0L) CL10.clReleaseProgram(p);
        }
        programCache.clear();
        if (queue != 0L) CL10.clReleaseCommandQueue(queue);
        if (context != 0L) CL10.clReleaseContext(context);
    }
}

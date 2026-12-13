// Clean-room OpenCL 2D multi-octave cloud field generator for Living Horizons: Lux.
// Produces a tileable density & height-thickness map for Cirrus (flat) and Volumetric 3D clouds.

inline float hash21(float2 p) {
    p = fract(p * (float2)(123.34f, 456.21f));
    p += dot(p, p + 45.32f);
    return fract(p.x * p.y);
}

inline float vnoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0f - 2.0f * f);
    float a = hash21(i);
    float b = hash21(i + (float2)(1.0f, 0.0f));
    float c = hash21(i + (float2)(0.0f, 1.0f));
    float d = hash21(i + (float2)(1.0f, 1.0f));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

__kernel void lhlux_cloud_field(
        __global uchar* outRgba,
        const int width,
        const int height,
        const float timeSec,
        const float windX,
        const float windZ,
        const float coverage) {
    int gid = get_global_id(0);
    int total = width * height;
    if (gid >= total) return;

    int px = gid % width;
    int py = gid / width;

    float2 uv = (float2)((float)px / (float)width, (float)py / (float)height);
    float2 drift = (float2)(windX, windZ) * timeSec * 0.015f;

    // 4-octave FBM for volumetric cumulus shapes
    float2 p = uv * 6.0f + drift;
    float fbm = 0.0f;
    float amp = 0.5f;
    for (int o = 0; o < 4; o++) {
        fbm += amp * vnoise(p);
        p = p * 2.03f + (float2)(13.7f, 7.1f);
        amp *= 0.5f;
    }

    // Wispy high-altitude cirrus streaks
    float2 cp = (float2)(uv.x * 10.0f + drift.x * 1.6f, uv.y * 4.0f + drift.y * 1.6f);
    float cirrus = vnoise(cp) * 0.65f + vnoise(cp * 2.4f + (float2)(3.1f, 9.2f)) * 0.35f;

    float baseMask = smoothstep(1.0f - coverage, 1.0f - coverage * 0.25f, fbm);
    float cirrusMask = smoothstep(0.45f, 0.85f, cirrus);

    int base = gid * 4;
    outRgba[base]     = (uchar)clamp((int)(baseMask * 255.0f), 0, 255);
    outRgba[base + 1] = (uchar)clamp((int)(cirrusMask * 255.0f), 0, 255);
    outRgba[base + 2] = (uchar)clamp((int)(fbm * 255.0f), 0, 255);
    outRgba[base + 3] = 255;
}

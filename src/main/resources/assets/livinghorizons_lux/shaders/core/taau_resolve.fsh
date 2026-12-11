#version 150

uniform sampler2D LowResColor;
uniform sampler2D LowResDepth;
uniform sampler2D HistoryColor;
uniform sampler2D HistoryDepth;
uniform mat4 CurrToPrevMat;
uniform mat4 CurrToPrevSkyMat;
uniform mat4 PrevInverseProjection;
uniform vec2 JitterUv;
uniform vec2 NativeTexelSize;
uniform int HistoryValid;

in vec2 texCoord0;
out vec4 fragColor;

vec2 clampNativeUv(vec2 uv) {
    vec2 inset = NativeTexelSize * 0.5;
    return clamp(uv, inset, vec2(1.0) - inset);
}

bool insideUv(vec2 uv) {
    return all(greaterThanEqual(uv, vec2(0.0))) && all(lessThan(uv, vec2(1.0)));
}

float previousViewDepth(vec2 uv, float depth) {
    vec4 viewPos = PrevInverseProjection * vec4(uv*2.0-1.0, depth*2.0-1.0, 1.0);
    return abs(viewPos.z) / max(abs(viewPos.w), 1.0e-6);
}

vec3 rgbToYCoCg(vec3 c) {
    float co = c.r - c.b;
    float tmp = c.b + co * 0.5;
    float cg = c.g - tmp;
    float y = tmp + cg * 0.5;
    return vec3(y, co, cg);
}

vec3 yCoCgToRgb(vec3 ycc) {
    float tmp = ycc.x - ycc.z * 0.5;
    float g = ycc.z + tmp;
    float b = tmp - ycc.y * 0.5;
    float r = b + ycc.y;
    return clamp(vec3(r, g, b), 0.0, 1.0);
}

// Crisp 5-tap Catmull-Rom history sample to prevent temporal blurring
vec3 sampleHistoryCatmullRom(vec2 uv) {
    vec2 texSize = vec2(textureSize(HistoryColor, 0));
    vec2 samplePos = uv * texSize;
    vec2 tc1 = floor(samplePos - 0.5) + 0.5;
    vec2 f = samplePos - tc1;
    vec2 f2 = f * f;
    vec2 f3 = f2 * f;

    vec2 w0 = f2 - 0.5 * (f3 + f);
    vec2 w1 = 1.5 * f3 - 2.5 * f2 + 1.0;
    vec2 w3 = 0.5 * (f3 - f2);
    vec2 w2 = 1.0 - w0 - w1 - w3;

    vec2 w12 = w1 + w2;
    vec2 tc0 = (tc1 - 1.0) / texSize;
    vec2 tc3 = (tc1 + 2.0) / texSize;
    vec2 tc12 = (tc1 + w2 / max(w12, vec2(1.0e-5))) / texSize;

    vec3 res = texture(HistoryColor, clampNativeUv(vec2(tc12.x, tc0.y))).rgb * (w12.x * w0.y)
             + texture(HistoryColor, clampNativeUv(vec2(tc0.x, tc12.y))).rgb * (w0.x * w12.y)
             + texture(HistoryColor, clampNativeUv(vec2(tc12.x, tc12.y))).rgb * (w12.x * w12.y)
             + texture(HistoryColor, clampNativeUv(vec2(tc3.x, tc12.y))).rgb * (w3.x * w12.y)
             + texture(HistoryColor, clampNativeUv(vec2(tc12.x, tc3.y))).rgb * (w12.x * w3.y);
    float totalW = (w12.x * w0.y) + (w0.x * w12.y) + (w12.x * w12.y) + (w3.x * w12.y) + (w12.x * w3.y);
    return clamp(res / max(totalW, 1.0e-4), 0.0, 1.0);
}

void main() {
    ivec2 lowSize = textureSize(LowResDepth, 0);
    vec2 lowTexel = 1.0 / vec2(lowSize);
    vec2 jitteredUv = clamp(texCoord0 + JitterUv, 0.5*lowTexel, vec2(1.0)-0.5*lowTexel);
    ivec2 depthPixel = ivec2(jitteredUv * vec2(lowSize));

    float depth = texelFetch(LowResDepth, depthPixel, 0).r;
    gl_FragDepth = depth;  // Aligned to unjittered output like HistoryColor.
    vec3 center = texture(LowResColor, jitteredUv).rgb;
    fragColor = vec4(center, 1.0);
    if (HistoryValid == 0) return;

    // Depth belongs to a raw raster pixel center. Remove jitter before using the
    // unjittered view-projection matrices, then apply that sample's displacement
    // to the actual output UV (identity transform must yield zero velocity).
    vec2 depthUv = (vec2(depthPixel) + 0.5) * lowTexel - JitterUv;
    vec4 currClip = vec4(depthUv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    bool sky = depth >= 0.999999;
    vec4 prevClip = sky ? CurrToPrevSkyMat * currClip : CurrToPrevMat * currClip;
    if (prevClip.w <= 1.0e-5) return;

    vec3 prevNdc = prevClip.xyz / prevClip.w;
    vec2 projectedUv = prevNdc.xy * 0.5 + 0.5;
    vec2 prevUv = texCoord0 + (projectedUv - depthUv);
    if (!insideUv(prevUv) || !insideUv(projectedUv)) return;

    ivec2 historySize = textureSize(HistoryDepth, 0);
    float oldDepth = texelFetch(HistoryDepth, ivec2(projectedUv * vec2(historySize)), 0).r;
    if (sky != (oldDepth >= 0.999999)) return;
    if (!sky) {
        float expected = prevNdc.z * 0.5 + 0.5;
        if (expected < 0.0 || expected > 1.0) return;
        float expectedViewDepth = previousViewDepth(projectedUv, expected);
        float actualViewDepth = previousViewDepth(projectedUv, oldDepth);
        // Conservative depth disocclusion test. Perspective depth is non-linear.
        if (abs(expectedViewDepth - actualViewDepth) > max(0.03, 0.015 * expectedViewDepth)) return;
    }

    vec3 m1 = vec3(0.0);
    vec3 m2 = vec3(0.0);
    for (int oy = -1; oy <= 1; ++oy) {
        for (int ox = -1; ox <= 1; ++ox) {
            vec2 uv = clamp(jitteredUv + vec2(ox, oy)*lowTexel, 0.5*lowTexel, vec2(1.0)-0.5*lowTexel);
            vec3 c = rgbToYCoCg(texture(LowResColor, uv).rgb);
            m1 += c;
            m2 += c*c;
        }
    }
    m1 /= 9.0;
    m2 /= 9.0;
    vec3 sigma = sqrt(max(vec3(0.0), m2 - m1*m1));
    vec3 hist = rgbToYCoCg(sampleHistoryCatmullRom(prevUv));
    vec3 clipped = clamp(hist, m1 - 1.25*sigma, m1 + 1.25*sigma);
    vec3 curr = rgbToYCoCg(center);

    // Camera motion alone cannot explain mobs, water and particles. Reduce
    // history on luma disagreement even if camera velocity is reported as zero.
    float velocityPixels = length((prevUv - texCoord0) / NativeTexelSize);
    float reactive = smoothstep(0.025, 0.22, abs(hist.x - curr.x));
    float currentWeight = clamp(0.22 + velocityPixels*0.035 + 0.60*reactive, 0.22, 0.92);
    fragColor = vec4(yCoCgToRgb(mix(clipped, curr, currentWeight)), 1.0);
}

#version 150

uniform sampler2D LowResSampler;
uniform vec2 SourceTexelSize;
uniform float Sharpness;

in vec2 texCoord0;
out vec4 fragColor;

const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

vec2 safeUv(vec2 uv) {
    vec2 inset = max(SourceTexelSize * 0.55, vec2(0.00005));
    return clamp(uv, inset, vec2(1.0) - inset);
}

// Clean-room FSR1-style 12-tap Lanczos2 EASU + RCAS sharpening
float lanczos2(float d2) {
    // Fast polynomial approximation of Lanczos2 on squared distance d2 in [0, 4]
    float x = clamp(d2, 0.0, 4.0);
    float wB = (0.4 * x - 1.0);
    float wA = (0.25 * x - 1.0);
    wB *= wB;
    wA *= wA;
    wB -= 0.0;
    return wA * (25.0 / 16.0 * wB - 9.0 / 16.0) * wB;
}

void easuTap(inout vec3 accum, inout float totalW, vec2 off, vec2 fp, vec2 dir, vec2 lenScale, vec2 base) {
    vec2 v = off - fp;
    float rotX = dot(v, dir) * lenScale.x;
    float rotY = dot(v, vec2(-dir.y, dir.x)) * lenScale.y;
    float d2 = clamp(rotX * rotX + rotY * rotY, 0.0, 4.0);
    float w = max(lanczos2(d2), 0.0);
    vec3 c = texture(LowResSampler, safeUv(base + off * SourceTexelSize)).rgb;
    accum += c * w;
    totalW += w;
}

void main() {
    vec2 uv = safeUv(texCoord0);
    vec2 texSize = 1.0 / max(SourceTexelSize, vec2(1.0e-6));
    vec2 p = uv * texSize - 0.5;
    vec2 fp = fract(p);
    vec2 base = (floor(p) + 0.5) * SourceTexelSize;

    vec2 tx = vec2(SourceTexelSize.x, 0.0);
    vec2 ty = vec2(0.0, SourceTexelSize.y);

    float l00 = dot(texture(LowResSampler, safeUv(base)).rgb, LUMA);
    float l10 = dot(texture(LowResSampler, safeUv(base + tx)).rgb, LUMA);
    float l01 = dot(texture(LowResSampler, safeUv(base + ty)).rgb, LUMA);
    float l11 = dot(texture(LowResSampler, safeUv(base + tx + ty)).rgb, LUMA);
    float lN  = dot(texture(LowResSampler, safeUv(base - ty)).rgb, LUMA);
    float lS  = dot(texture(LowResSampler, safeUv(base + ty * 2.0)).rgb, LUMA);
    float lW  = dot(texture(LowResSampler, safeUv(base - tx)).rgb, LUMA);
    float lE  = dot(texture(LowResSampler, safeUv(base + tx * 2.0)).rgb, LUMA);

    vec2 grad = vec2((l10 - lW) + (lE - l00), (l01 - lN) + (lS - l00));
    float gradLen = length(grad);
    vec2 dir = (gradLen > 1.0e-4) ? (grad / gradLen) : vec2(1.0, 0.0);
    float edgeStrength = clamp(gradLen * 2.0, 0.0, 1.0);
    // Stretch kernel along edge tangent and tighten across edge normal
    vec2 lenScale = vec2(mix(1.0, 0.55, edgeStrength), mix(1.0, 1.35, edgeStrength));

    vec3 accum = vec3(0.0);
    float totalW = 0.0;
    // 12-tap cross-plus-quad pattern around texel base
    easuTap(accum, totalW, vec2( 0.0, -1.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 1.0, -1.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2(-1.0,  0.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 0.0,  0.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 1.0,  0.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 2.0,  0.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2(-1.0,  1.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 0.0,  1.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 1.0,  1.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 2.0,  1.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 0.0,  2.0), fp, dir, lenScale, base);
    easuTap(accum, totalW, vec2( 1.0,  2.0), fp, dir, lenScale, base);

    vec3 c00 = texture(LowResSampler, safeUv(base)).rgb;
    vec3 c10 = texture(LowResSampler, safeUv(base + tx)).rgb;
    vec3 c01 = texture(LowResSampler, safeUv(base + ty)).rgb;
    vec3 c11 = texture(LowResSampler, safeUv(base + tx + ty)).rgb;
    vec3 min4 = min(min(c00, c10), min(c01, c11));
    vec3 max4 = max(max(c00, c10), max(c01, c11));
    // Anti-ringing clamp against 2x2 texel neighborhood
    vec3 upscaled = clamp(accum / max(totalW, 1.0e-5), min4, max4);

    if (Sharpness <= 0.001) {
        fragColor = vec4(upscaled, 1.0);
        return;
    }

    vec3 l = texture(LowResSampler, safeUv(uv - tx)).rgb;
    vec3 r = texture(LowResSampler, safeUv(uv + tx)).rgb;
    vec3 u = texture(LowResSampler, safeUv(uv - ty)).rgb;
    vec3 d = texture(LowResSampler, safeUv(uv + ty)).rgb;
    vec3 avg = (l + r + u + d) * 0.25;

    float lc = dot(upscaled, LUMA);
    float lMin = min(lc, min(min(dot(l, LUMA), dot(r, LUMA)), min(dot(u, LUMA), dot(d, LUMA))));
    float lMax = max(lc, max(max(dot(l, LUMA), dot(r, LUMA)), max(dot(u, LUMA), dot(d, LUMA))));
    float contrast = lMax - lMin;

    float gain = clamp(Sharpness, 0.0, 1.0) * mix(0.42, 1.10, smoothstep(0.015, 0.22, contrast)) * 0.72;
    vec3 sharpened = upscaled + (upscaled - avg) * gain;

    vec3 lo = min(upscaled, min(min(l, r), min(u, d)));
    vec3 hi = max(upscaled, max(max(l, r), max(u, d)));
    vec3 guard = vec3(0.012 + contrast * 0.035);
    fragColor = vec4(clamp(sharpened, lo - guard, hi + guard), 1.0);
}

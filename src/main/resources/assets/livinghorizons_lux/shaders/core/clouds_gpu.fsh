#version 150

uniform sampler2D DepthSampler;
uniform sampler2D DhDepthSampler;

uniform mat4 InvViewProj;
uniform mat4 DhInvViewProj;
uniform int HasDhDepth;
uniform vec3 CameraPos;
uniform vec3 SunDir;
uniform vec2 CloudDrift; // integrated displacement in blocks
uniform float RainStrength;
uniform float DayFactor;
uniform int CloudStyle;          // 1=CIRRUS_FLAT, 2=VOLUMETRIC_DEPTH, 3=HYBRID, 4=BLOCKY_VOXEL, 5=BLOCKY_ROUNDED
uniform int VolumetricEnabled;   // 0=flat light mode, 1=3D volumetric raymarch/extrude
uniform int QualitySteps;        // 6..32 steps
uniform int CloudLayers;         // 1..6 layers
uniform float CloudDensity;      // 0.1..2.0
uniform float CloudDepth;        // 0.2..3.0
uniform float CloudCoverage;     // 0.1..1.0
uniform float CloudHeight;       // 96..320
uniform float SunScattering;     // 0.0..2.0
uniform vec2 CumulusParams;      // x=enabled (0/1), y=density
uniform vec2 StratusParams;      // x=enabled (0/1), y=density
uniform vec2 CirrusParams;       // x=enabled (0/1), y=density

in vec2 texCoord0;
out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

vec2 hash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

float hash31(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

float vnoise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), f.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

float worley2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    float dMin = 1.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 g = vec2(float(x), float(y));
            vec2 o = hash22(i + g);
            float d = length(g + o - f);
            dMin = min(dMin, d);
        }
    }
    return 1.0 - clamp(dMin, 0.0, 1.0);
}

float vnoise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(mix(hash31(i), hash31(i + vec3(1, 0, 0)), f.x),
            mix(hash31(i + vec3(0, 1, 0)), hash31(i + vec3(1, 1, 0)), f.x), f.y),
        mix(mix(hash31(i + vec3(0, 0, 1)), hash31(i + vec3(1, 0, 1)), f.x),
            mix(hash31(i + vec3(0, 1, 1)), hash31(i + vec3(1, 1, 1)), f.x), f.y),
        f.z
    );
}

float fbm2(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 rot = mat2(0.8, 0.6, -0.6, 0.8);
    for (int i = 0; i < 4; i++) {
        v += a * vnoise2(p);
        p = rot * p * 2.04 + vec2(17.1, 9.3);
        a *= 0.5;
    }
    return v;
}

float fbm3(vec3 p) {
    float v = 0.0;
    float a = 0.52;
    for (int i = 0; i < 4; i++) {
        v += a * vnoise3(p);
        p = p * 2.07 + vec3(11.3, 5.7, 17.9);
        a *= 0.48;
    }
    return v;
}

float sampleVolumetricDensity(vec3 pos, vec2 drift, float coverage, float baseY, float topY) {
    float hNorm = clamp((pos.y - baseY) / max(topY - baseY, 1.0), 0.0, 1.0);
    float heightEnvelope = smoothstep(0.0, 0.22, hNorm) * (1.0 - smoothstep(0.55, 1.0, hNorm));
    pos.xz += drift;
    vec3 q = pos * vec3(0.0042, 0.0068, 0.0042);
    float baseShape = fbm3(q);
    float cellular = worley2(pos.xz * 0.0065) * 0.30;
    float erosion = fbm3(q * 2.8 + vec3(3.1, 7.4, 1.9)) * 0.25;
    float d = baseShape * 0.78 + cellular - erosion;
    float threshold = 0.88 - coverage * 0.72;
    return max(0.0, smoothstep(threshold, threshold + 0.22, d * (0.45 + 0.65 * heightEnvelope)));
}

bool occupied(vec2 cell, float coverage) {
    return fbm2(cell * 0.11 + vec2(3.7, 1.9)) >= 1.0 - coverage * 0.72;
}

// Clip only the top/bottom rims of exposed faces. Each plane involves Y
// and one horizontal axis, never X and Z together. Shared walls stay solid.
void clipRim(vec3 p, vec3 ray, vec3 side, float halfHeight, float radius,
             inout float enter, inout float leave, inout vec3 normal) {
    for (int k = 1; k <= 5; ++k) {
        float angle = float(k) * 0.26179939;
        float a = cos(angle), b = sin(angle);
        float limit = (9.0 - radius) * a + (halfHeight - radius) * b + radius;
        for (int signY = -1; signY <= 1; signY += 2) {
            vec3 n = side * a + vec3(0, float(signY) * b, 0);
            float gap = limit - dot(p, n);
            float speed = dot(ray, n);
            if (abs(speed) < 1e-6) {
                if (gap < 0.0) leave = -1.0;
            } else if (speed > 0.0) {
                leave = min(leave, gap / speed);
            } else if (gap / speed > enter) {
                enter = gap / speed;
                normal = n;
            }
        }
    }
}

vec3 reconstructWorldDir(vec2 uv) {
    vec4 clip = vec4(uv * 2.0 - 1.0, 1.0, 1.0);
    vec4 worldRel = InvViewProj * clip;
    return normalize(worldRel.xyz / max(abs(worldRel.w), 1e-5));
}

vec3 reconstructWorldPos(vec2 uv, float depth) {
    vec4 clip = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 worldRel = InvViewProj * clip;
    return (worldRel.xyz / max(abs(worldRel.w), 1e-5)) + CameraPos;
}

void main() {
    float depth = texture(DepthSampler, texCoord0).r;

    vec3 rayDir = reconstructWorldDir(texCoord0);
    if (abs(rayDir.y) <= 0.02) {
        fragColor = vec4(0.0);
        return;
    }

    float maxDist = 16384.0;
    if (depth < 0.9999) {
        vec3 hitPos = reconstructWorldPos(texCoord0, depth);
        maxDist = length(hitPos - CameraPos);
    }
    if (HasDhDepth != 0) {
        float dhDepth = texture(DhDepthSampler, texCoord0).r;
        if (dhDepth < 0.9999) {
            vec4 dhClip = vec4(texCoord0 * 2.0 - 1.0, dhDepth * 2.0 - 1.0, 1.0);
            vec4 dhRel = DhInvViewProj * dhClip;
            vec3 dhWorldRel = dhRel.xyz / max(abs(dhRel.w), 1.0e-5);
            maxDist = min(maxDist, length(dhWorldRel));
        }
    }

    vec3 sun = normalize(SunDir);
    float cosTheta = max(dot(rayDir, sun), 0.0);
    float hg = (pow(cosTheta, 5.0) * 0.65 + pow(cosTheta, 28.0) * 1.1) * SunScattering;

    vec3 dayLit = vec3(1.02, 0.99, 0.96);
    vec3 sunsetLit = vec3(1.05, 0.58, 0.30);
    vec3 nightLit = vec3(0.16, 0.22, 0.35);
    float sunsetFactor = clamp(1.0 - abs(sun.y) * 3.2, 0.0, 1.0) * smoothstep(-0.15, 0.12, sun.y);

    vec3 sunCol = mix(nightLit, dayLit, DayFactor);
    sunCol = mix(sunCol, sunsetLit, sunsetFactor * 0.85);
    sunCol = mix(sunCol, sunCol * 0.60, RainStrength * 0.72);
    vec3 shadowCol = mix(vec3(0.38, 0.46, 0.60), vec3(0.28, 0.32, 0.40), RainStrength) * (0.25 + 0.75 * DayFactor);
    shadowCol = mix(shadowCol, vec3(0.50, 0.30, 0.28), sunsetFactor * 0.55);

    float horizonFade = smoothstep(0.02, 0.16, abs(rayDir.y));
    float coverageBoost = clamp(CloudCoverage + RainStrength * 0.25, 0.1, 0.98);
    bool lookingDown = (rayDir.y < 0.0);

    vec3 accumColor = vec3(0.0);
    float transmittance = 1.0;

    bool blockStyle = CloudStyle == 4 || CloudStyle == 5;
    int count = clamp(CloudLayers, 1, 6);
    float spacing = blockStyle ? 48.0 + 12.0 * CloudDepth :
                    (CloudStyle == 1 ? 32.0 + 12.0 * CloudDepth : 32.0 + 46.0 * CloudDepth);
    // Walk front-to-back even when flying above or between decks.
    for (int layer = 0; layer < count && transmittance > 0.005; ++layer) {
        int layerIdx = lookingDown ? count - 1 - layer : layer;
        int band = min(2, layerIdx * 3 / count);
        vec2 settings = band == 0 ? CumulusParams : (band == 1 ? StratusParams : CirrusParams);
        if (settings.x < 0.5 || settings.y <= 0.0) continue;
        float baseY = CloudHeight + float(layerIdx) * spacing;
        // Keep layer seeds independent of movement and use world units in every style.
        vec2 drift = CloudDrift / (1.0 + 0.8 * float(layerIdx));
        vec2 seed = vec2(413.0, -839.0) * float(layerIdx);
        float densMul = CloudDensity * settings.y / sqrt(float(count));
        // Exact grid traversal: one surface intersection, independent of sample count.
        if (blockStyle) {
            float thickness = VolumetricEnabled != 0 ? 12.0 * CloudDepth : 0.25;
            float bottom = (baseY - CameraPos.y) / rayDir.y;
            float top = (baseY + thickness - CameraPos.y) / rayDir.y;
            float start = max(0.0, min(bottom, top));
            float end = min(maxDist, max(bottom, top));
            vec2 origin = CameraPos.xz + drift + seed * 2.5;
            vec2 cell = floor((origin + rayDir.xz * start) / 18.0);
            vec2 stride = sign(rayDir.xz);
            vec2 delta = 18.0 / max(abs(rayDir.xz), vec2(1e-8));
            vec2 edge = (cell + step(vec2(0), rayDir.xz)) * 18.0;
            vec2 next = abs(edge - origin) * delta / 18.0;
            if (stride.x == 0.0) next.x = 1e20;
            if (stride.y == 0.0) next.y = 1e20;
            vec3 face = vec3(0, -sign(rayDir.y), 0);
            // At the horizon fade cutoff a 36-block slab crosses at most 144 cells.
            for (int i = 0; i < 148 && start < end; ++i) {
                float stop = min(end, min(next.x, next.y));
                if (stop > start && occupied(cell, coverageBoost)) {
                    float enter = 0.0, leave = stop - start;
                    vec3 normal = face;
                    if (CloudStyle == 5 && VolumetricEnabled != 0) {
                        vec3 p = CameraPos + rayDir * start;
                        p.xz = origin + rayDir.xz * start - (cell + 0.5) * 18.0;
                        p.y -= baseY + 0.5 * thickness;
                        for (int k = 0; k < 4; ++k) {
                            vec2 side = k == 0 ? vec2(-1,0) : k == 1 ? vec2(1,0)
                                      : k == 2 ? vec2(0,-1) : vec2(0,1);
                            if (!occupied(cell + side, coverageBoost))
                                clipRim(p, rayDir, vec3(side.x,0,side.y), 0.5 * thickness,
                                        min(4.5, 0.36 * thickness), enter, leave, normal);
                        }
                    }
                    if (enter < leave) {
                        float shade = 0.53 + 0.31 * normal.y + 0.16 * max(dot(normal, sun), 0.0);
                        // Sample a continuous field across the whole face. Excluding the
                        // current voxel from each probe created a repeating grid on flat bases.
                        vec2 hit = origin + rayDir.xz * (start + enter);
                        float occlusion = 0.0;
                        int taps = 1 + (QualitySteps - 6) / 5;
                        for (int q = 0; q < taps; ++q) {
                            vec2 probe = hit + sun.xz * (float(q) + 0.5) * thickness * 2.0 / float(taps);
                            float field = fbm2((probe / 18.0 - 0.5) * 0.11 + vec2(3.7, 1.9));
                            float cutoff = 1.0 - coverageBoost * 0.72;
                            occlusion += smoothstep(cutoff - 0.12, cutoff + 0.12, field);
                        }
                        shade *= 1.0 - 0.28 * occlusion / float(taps);
                        float alpha = (1.0 - exp(-1.55 * densMul)) * horizonFade
                                    * exp(-(start + enter) * 0.00028);
                        vec3 col = mix(shadowCol * 0.92, sunCol * 1.08, shade);
                        accumColor += transmittance * (col + sunCol * hg * (0.25 + 0.2 * max(normal.y, 0.0))) * alpha;
                        transmittance *= 1.0 - alpha;
                        break;
                    }
                }
                bool xFirst = next.x <= next.y;
                vec2 axis = xFirst ? vec2(1,0) : vec2(0,1);
                face = vec3(-axis.x * stride.x, 0, -axis.y * stride.y);
                cell += axis * stride;
                start = max(start, stop);
                next += axis * delta;
            }
        }
        else if (CloudStyle == 2 || (CloudStyle == 3 && band == 0)) {
            if (VolumetricEnabled != 0) {
                float slabThickness = 46.0 * CloudDepth;
                float tA = (baseY - CameraPos.y) / rayDir.y;
                float tB = ((baseY + slabThickness) - CameraPos.y) / rayDir.y;
                float tStart = max(4.0, min(tA, tB));
                float tEnd = min(maxDist, max(tA, tB));
                if (tEnd > tStart) {
                    int steps = 5 + (QualitySteps - 5) / (CloudStyle == 2 ? count : 1);
                    float dt = (tEnd - tStart) / float(steps);
                    float t = tStart + dt * 0.25 * hash21(gl_FragCoord.xy);
                    for (int i = 0; i < 32; i++) {
                        if (i >= steps || t >= maxDist || transmittance < 0.02) break;
                        vec3 p = CameraPos + rayDir * t;
                        float dens = sampleVolumetricDensity(p, drift + seed, coverageBoost, baseY, baseY + slabThickness);
                        if (dens > 0.004) {
                            float sunDens = sampleVolumetricDensity(p + sun * 20.0, drift + seed, coverageBoost, baseY, baseY + slabThickness);
                            float lightEnergy = exp(-sunDens * 2.4);
                            float hShade = clamp((p.y - baseY) / max(slabThickness, 1.0), 0.0, 1.0);
                            vec3 col = mix(shadowCol, sunCol * 1.08, clamp(lightEnergy * 0.8 + hShade * 0.3, 0.0, 1.0));
                            col += sunCol * hg * (1.0 - exp(-dens * 3.5)) * (0.4 + 0.6 * lightEnergy);
                            float stepAlpha = (1.0 - exp(-dens * dt * 0.075 * densMul)) * horizonFade;
                            accumColor += transmittance * col * stepAlpha;
                            transmittance *= (1.0 - stepAlpha);
                        }
                        t += dt;
                    }
                }
            } else {
                float t = (baseY - CameraPos.y) / rayDir.y;
                if (t > 4.0 && t < maxDist) {
                    vec2 posXZ = CameraPos.xz + rayDir.xz * t;
                    vec2 p = (posXZ + drift) * 0.0024 + seed * 0.0010;
                    float n = fbm2(p) * 0.72 + worley2(p * 1.6) * 0.28;
                    float threshold = 1.0 - coverageBoost * 0.66;
                    float d = smoothstep(threshold, threshold + 0.16, n);
                    float alpha = (1.0 - exp(-d * densMul)) * horizonFade * exp(-t * 0.00055);
                    vec3 col = mix(shadowCol, sunCol * 1.04, 0.62) + sunCol * hg * 0.45;
                    accumColor += transmittance * col * alpha;
                    transmittance *= (1.0 - alpha);
                }
            }
        }
        else if (CloudStyle == 3 && band == 1) {
            float stratusY = baseY;
            float t = (stratusY - CameraPos.y) / rayDir.y;
            if (t > 4.0 && t < maxDist) {
                vec2 posXZ = CameraPos.xz + rayDir.xz * t;
                vec2 p = (posXZ + drift) * 0.0020 + seed * 0.0011;
                vec2 banded = vec2(p.x * 1.15, p.y * 0.85);
                float n = fbm2(banded) * 0.62 + worley2(banded * 2.3) * 0.38;
                float threshold = 1.0 - coverageBoost * 0.60;
                float d = smoothstep(threshold, threshold + 0.18, n);
                if (d > 0.005) {
                    float alpha = (1.0 - exp(-d * 0.85 * densMul)) * horizonFade * exp(-t * 0.00028);
                    vec3 col = mix(shadowCol, sunCol * 1.03, 0.68) + sunCol * hg * 0.50;
                    accumColor += transmittance * col * alpha;
                    transmittance *= (1.0 - alpha);
                }
            }
        }
        else {
            float t = (baseY - CameraPos.y) / rayDir.y;
            if (t <= 4.0 || t >= maxDist) continue;

            vec2 posXZ = CameraPos.xz + rayDir.xz * t;
            vec2 p = (posXZ + drift) * (0.0022 + float(layerIdx) * 0.00055) + seed * (0.0012 + float(layerIdx) * 0.0003);
            vec2 sheared = vec2(p.x * 1.55 + fbm2(p * 0.6) * 0.35, p.y * 0.68);
            float val = fbm2(sheared) * 0.68 + worley2(sheared * 1.8) * 0.32 + vnoise2(sheared * 4.5) * 0.12;
            // Higher quality adds fine wisps instead of duplicating flat planes.
            float detail = float(QualitySteps - 6) / 26.0;
            val += detail * 0.23 * (vnoise2(sheared * 9.0) - 0.5);
            if (QualitySteps > 18) val += (detail - 0.46) * 0.18 * (vnoise2(sheared * 21.0) - 0.5);
            float threshold = 0.96 - coverageBoost * 0.64;
            float d = smoothstep(threshold, threshold + 0.14, val);
            if (d <= 0.005) continue;

            float dSun = smoothstep(threshold, threshold + 0.14,
                    fbm2(sheared + sun.xz * 0.12) * 0.68 + worley2((sheared + sun.xz * 0.12) * 1.8) * 0.32);
            float crest = clamp(0.45 + (d - dSun) * 1.6, 0.15, 1.0);
            float layerAlpha = (1.0 - exp(-d * 1.15 * densMul)) * horizonFade * exp(-t * 0.00024);
            vec3 col = mix(shadowCol, sunCol * 1.06, crest + 0.04 * float(layerIdx)) + sunCol * hg * 0.55;

            accumColor += transmittance * col * layerAlpha;
            transmittance *= (1.0 - layerAlpha);
        }
    }
    fragColor = vec4(accumColor, clamp(1.0 - transmittance, 0.0, 1.0));
}

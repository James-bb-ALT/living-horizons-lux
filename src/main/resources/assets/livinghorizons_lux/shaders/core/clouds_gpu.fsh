#version 150

uniform sampler2D DepthSampler;
uniform sampler2D DhDepthSampler;

uniform mat4 InvViewProj;
uniform mat4 DhInvViewProj;
uniform int HasDhDepth;
uniform vec3 CameraPos;
uniform vec3 SunDir;
uniform vec2 WindDir;
uniform float Time;
uniform float RainStrength;
uniform float DayFactor;
uniform int CloudStyle;          // 1=CIRRUS_FLAT, 2=VOLUMETRIC_DEPTH, 3=HYBRID, 4=BLOCKY_VOXEL, 5=BLOCKY_ROUNDED
uniform int VolumetricEnabled;   // 0=flat light mode, 1=3D volumetric raymarch/extrude
uniform int QualitySteps;        // 6..32 steps
uniform int CloudLayers;         // 1..6 layers
uniform float CloudDensity;      // 0.1..2.0
uniform float CloudDepth;        // 0.2..3.0
uniform float CloudCoverage;     // 0.1..1.0
uniform float CloudSpeed;        // 0.0..3.0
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
    vec3 q = pos * vec3(0.0042, 0.0068, 0.0042) + vec3(drift.x * 0.0011, 0.0, drift.y * 0.0011);
    float baseShape = fbm3(q);
    float cellular = worley2(pos.xz * 0.0065 + drift * 0.0012) * 0.30;
    float erosion = fbm3(q * 2.8 + vec3(3.1, 7.4, 1.9)) * 0.25;
    float d = baseShape * 0.78 + cellular - erosion;
    float threshold = 1.0 - coverage * 0.72;
    return max(0.0, smoothstep(threshold, threshold + 0.22, d * (0.45 + 0.65 * heightEnvelope)));
}

float sampleBlockyMask(vec2 posXZ, vec2 drift, float coverage, bool rounded, float cellSize) {
    vec2 p = (posXZ + drift * 2.5) / cellSize;
    vec2 cell = floor(p);
    vec2 local = fract(p);

    float macro = fbm2(cell * 0.11 + vec2(3.7, 1.9));
    float threshold = 1.0 - coverage * 0.72;
    float inside = step(threshold, macro);
    if (!rounded) {
        return inside;
    }
    float nL = step(threshold, fbm2((cell + vec2(-1.0,  0.0)) * 0.11 + vec2(3.7, 1.9)));
    float nR = step(threshold, fbm2((cell + vec2( 1.0,  0.0)) * 0.11 + vec2(3.7, 1.9)));
    float nD = step(threshold, fbm2((cell + vec2( 0.0, -1.0)) * 0.11 + vec2(3.7, 1.9)));
    float nU = step(threshold, fbm2((cell + vec2( 0.0,  1.0)) * 0.11 + vec2(3.7, 1.9)));
    if (inside < 0.5) {
        return 0.0;
    }
    vec2 dEdge = vec2(1.0);
    if (local.x < 0.35 && nL < 0.5) dEdge.x = local.x / 0.35;
    if (local.x > 0.65 && nR < 0.5) dEdge.x = (1.0 - local.x) / 0.35;
    if (local.y < 0.35 && nD < 0.5) dEdge.y = local.y / 0.35;
    if (local.y > 0.65 && nU < 0.5) dEdge.y = (1.0 - local.y) / 0.35;
    float cornerDist = length(1.0 - clamp(dEdge, 0.0, 1.0));
    return 1.0 - smoothstep(0.68, 1.02, cornerDist);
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
    if (abs(rayDir.y) <= 0.015) {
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

    vec2 drift = WindDir * (mod(Time, 10000.0) * 0.45 * CloudSpeed);
    float horizonFade = smoothstep(0.02, 0.16, abs(rayDir.y));
    float coverageBoost = clamp(CloudCoverage + RainStrength * 0.25, 0.1, 0.98);
    bool lookingDown = (rayDir.y < 0.0);

    vec3 accumColor = vec3(0.0);
    float transmittance = 1.0;

    // A) BLOCKY VOXEL / BLOCKY ROUNDED STYLES — continuous 3D slab raymarch with cohesive face shading (zero stacked panels)
    if (CloudStyle == 4 || CloudStyle == 5) {
        bool rounded = (CloudStyle == 5);
        float voxelThickness = (VolumetricEnabled != 0) ? (12.0 * CloudDepth) : 0.25;
        float cellSize = rounded ? 20.0 : 18.0;
        float slabTop = CloudHeight + voxelThickness;
        float tA = (CloudHeight - CameraPos.y) / rayDir.y;
        float tB = (slabTop - CameraPos.y) / rayDir.y;
        float tStart = max(4.0, min(tA, tB));
        float tEnd = min(maxDist, min(tStart + 1400.0, max(tA, tB)));

        if (tEnd > tStart) {
            int steps = (VolumetricEnabled != 0) ? clamp(QualitySteps, 8, 24) : 1;
            float dt = (steps == 1) ? 0.0 : (tEnd - tStart) / float(steps);
            for (int s = 0; s < 24; s++) {
                if (s >= steps) break;
                float t = (steps == 1) ? tStart : (tStart + (float(s) + 0.5) * dt);
                if (t >= maxDist) break;

                vec3 hitPos = CameraPos + rayDir * t;
                float m = sampleBlockyMask(hitPos.xz, drift, coverageBoost, rounded, cellSize);
                if (m > 0.35) {
                    float hNorm = clamp((hitPos.y - CloudHeight) / max(voxelThickness, 0.25), 0.0, 1.0);
                    bool hitTop = lookingDown && (s == 0);
                    bool hitBottom = !lookingDown && (s == 0);
                    float sunOcc = sampleBlockyMask(hitPos.xz + sun.xz * (cellSize * 0.45), drift, coverageBoost, rounded, cellSize);
                    float shade = hitTop ? 1.0 : (hitBottom ? 0.22 : (0.58 + 0.25 * hNorm - 0.18 * sunOcc));

                    float distFade = exp(-t * 0.00028);
                    float cumulusWeight = (CumulusParams.x > 0.5) ? CumulusParams.y : 1.0;
                    float solidAlpha = clamp(m * 0.90 * CloudDensity * cumulusWeight * horizonFade * distFade, 0.0, 0.92);
                    vec3 col = mix(shadowCol * 0.92, sunCol * 1.08, clamp(shade, 0.0, 1.0));
                    col += sunCol * hg * (hitTop ? 0.45 : 0.25);

                    accumColor += transmittance * col * solidAlpha;
                    transmittance *= (1.0 - solidAlpha);
                    break;
                }
            }
        }
    }

    // B) LOWER CUMULUS DECK (bi-directional slab raymarch when above OR below CloudHeight)
    if ((CloudStyle == 2 || CloudStyle == 3) && CumulusParams.x > 0.5 && transmittance > 0.04) {
        float densMul = CloudDensity * CumulusParams.y;
        if (VolumetricEnabled != 0) {
            float slabThickness = 46.0 * CloudDepth;
            float tA = (CloudHeight - CameraPos.y) / rayDir.y;
            float tB = ((CloudHeight + slabThickness) - CameraPos.y) / rayDir.y;
            float tStart = max(4.0, min(tA, tB));
            float tEnd = min(maxDist, max(tA, tB));
            if (tEnd > tStart) {
                int steps = clamp(QualitySteps, 6, 32);
                float dt = min(36.0, (tEnd - tStart) / float(steps));
                float t = tStart + dt * 0.25 * hash21(gl_FragCoord.xy);
                for (int i = 0; i < 32; i++) {
                    if (i >= steps || t >= maxDist || transmittance < 0.02) break;
                    vec3 p = CameraPos + rayDir * t;
                    float dens = sampleVolumetricDensity(p, drift, coverageBoost, CloudHeight, CloudHeight + slabThickness);
                    if (dens > 0.004) {
                        float sunDens = sampleVolumetricDensity(p + sun * 20.0, drift, coverageBoost, CloudHeight, CloudHeight + slabThickness);
                        float lightEnergy = exp(-sunDens * 2.4);
                        float hShade = clamp((p.y - CloudHeight) / max(slabThickness, 1.0), 0.0, 1.0);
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
            float t = (CloudHeight - CameraPos.y) / rayDir.y;
            if (t > 4.0 && t < maxDist) {
                vec2 posXZ = CameraPos.xz + rayDir.xz * t;
                vec2 p = posXZ * 0.0024 + drift * 0.0010;
                float n = fbm2(p) * 0.72 + worley2(p * 1.6) * 0.28;
                float threshold = 1.0 - coverageBoost * 0.66;
                float d = smoothstep(threshold, threshold + 0.16, n);
                float alpha = clamp(d * 0.78 * densMul * horizonFade * exp(-t * 0.00055), 0.0, 0.88);
                vec3 col = mix(shadowCol, sunCol * 1.04, 0.62) + sunCol * hg * 0.45;
                accumColor += transmittance * col * alpha;
                transmittance *= (1.0 - alpha);
            }
        }
    }

    // C) MID-ALTITUDE STRATOCUMULUS / STRATUS DECK (Stratocloud)
    if ((CloudStyle == 2 || CloudStyle == 3 || CloudStyle == 1) && StratusParams.x > 0.5 && transmittance > 0.04) {
        float stratusY = CloudHeight + 52.0 + 22.0 * CloudDepth;
        float t = (stratusY - CameraPos.y) / rayDir.y;
        if (t > 4.0 && t < maxDist) {
            vec2 posXZ = CameraPos.xz + rayDir.xz * t;
            vec2 p = posXZ * 0.0020 + drift * 0.0011;
            vec2 banded = vec2(p.x * 1.15, p.y * 0.85);
            float n = fbm2(banded) * 0.62 + worley2(banded * 2.3) * 0.38;
            float threshold = 1.0 - coverageBoost * 0.60;
            float d = smoothstep(threshold, threshold + 0.18, n);
            if (d > 0.005) {
                float alpha = clamp(d * 0.52 * CloudDensity * StratusParams.y * horizonFade * exp(-t * 0.00028), 0.0, 0.82);
                vec3 col = mix(shadowCol, sunCol * 1.03, 0.68) + sunCol * hg * 0.50;
                accumColor += transmittance * col * alpha;
                transmittance *= (1.0 - alpha);
            }
        }
    }

    // D) HIGH-ALTITUDE CRISP MULTI-LAYER CIRRUS DECKS
    if ((CloudStyle == 1 || CloudStyle == 3 || CloudStyle == 4 || CloudStyle == 5) && CirrusParams.x > 0.5 && transmittance > 0.04) {
        int cirrusCount = (CloudStyle == 1) ? CloudLayers : max(1, min(3, CloudLayers));
        float baseH = (CloudStyle == 1) ? CloudHeight : (CloudHeight + 92.0 + 36.0 * CloudDepth);
        for (int l = 0; l < 6; l++) {
            if (l >= cirrusCount) break;
            int layerIdx = lookingDown ? (cirrusCount - 1 - l) : l;
            float layerY = baseH + float(layerIdx) * 24.0;
            float t = (layerY - CameraPos.y) / rayDir.y;
            if (t <= 4.0 || t >= maxDist) continue;

            vec2 posXZ = CameraPos.xz + rayDir.xz * t;
            vec2 p = posXZ * (0.0022 + float(layerIdx) * 0.00055) + drift * (0.0012 + float(layerIdx) * 0.0003);
            vec2 sheared = vec2(p.x * 1.55 + fbm2(p * 0.6) * 0.35, p.y * 0.68);
            float val = fbm2(sheared) * 0.68 + worley2(sheared * 1.8) * 0.32 + vnoise2(sheared * 4.5) * 0.12;
            float threshold = 1.0 - coverageBoost * 0.64;
            float d = smoothstep(threshold, threshold + 0.14, val);
            if (d <= 0.005) continue;

            float dSun = smoothstep(threshold, threshold + 0.14,
                    fbm2(sheared + sun.xz * 0.12) * 0.68 + worley2((sheared + sun.xz * 0.12) * 1.8) * 0.32);
            float crest = clamp(0.45 + (d - dSun) * 1.6, 0.15, 1.0);
            float layerAlpha = clamp(d * (0.68 / sqrt(float(cirrusCount))) * CloudDensity * CirrusParams.y * horizonFade * exp(-t * 0.00024), 0.0, 0.86);
            vec3 col = mix(shadowCol, sunCol * 1.06, crest + 0.12 * float(layerIdx)) + sunCol * hg * 0.55;

            accumColor += transmittance * col * layerAlpha;
            transmittance *= (1.0 - layerAlpha);
        }
    }

    fragColor = vec4(accumColor, clamp(1.0 - transmittance, 0.0, 1.0));
}

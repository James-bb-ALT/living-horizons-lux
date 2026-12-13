#version 150

uniform sampler2D DiffuseSampler;
uniform sampler2D DepthSampler;
uniform sampler2D DhDepthSampler;

uniform mat4 InvViewProj;
uniform int HasDhDepth;
uniform float Time;
uniform float NightFactor;
uniform float StarBrightness;
uniform float NebulaIntensity;
uniform float RainStrength;
uniform float AltitudeBoost;
uniform int ShootingStarsEnabled;

in vec2 texCoord0;
out vec4 fragColor;

float hash31(vec3 p) {
    p = fract(p * vec3(443.8975, 397.2973, 491.1871));
    p += dot(p.zxy, p.yxz + 19.19);
    return fract(p.x * p.y * p.z);
}

vec3 hash33(vec3 p) {
    p = fract(p * vec3(443.897, 441.423, 437.195));
    p += dot(p, p.yxz + 19.19);
    return fract((p.xxy + p.yxx) * p.zyx);
}

float noise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float n000 = hash31(i);
    float n100 = hash31(i + vec3(1, 0, 0));
    float n010 = hash31(i + vec3(0, 1, 0));
    float n110 = hash31(i + vec3(1, 1, 0));
    float n001 = hash31(i + vec3(0, 0, 1));
    float n101 = hash31(i + vec3(1, 0, 1));
    float n011 = hash31(i + vec3(0, 1, 1));
    float n111 = hash31(i + vec3(1, 1, 1));
    return mix(
        mix(mix(n000, n100, f.x), mix(n010, n110, f.x), f.y),
        mix(mix(n001, n101, f.x), mix(n011, n111, f.x), f.y),
        f.z
    );
}

vec3 reconstructWorldDir(vec2 uv) {
    vec4 clip = vec4(uv * 2.0 - 1.0, 1.0, 1.0);
    vec4 worldRel = InvViewProj * clip;
    return normalize(worldRel.xyz / max(abs(worldRel.w), 1e-5));
}

vec3 spectralColor(float t) {
    // O/B blue-white -> A/F white -> G yellow -> K/M orange-red (Betelgeuse/Rigel inspired)
    if (t < 0.25) return mix(vec3(0.62, 0.78, 1.0), vec3(0.88, 0.94, 1.0), t * 4.0);
    if (t < 0.60) return mix(vec3(0.88, 0.94, 1.0), vec3(1.0, 0.96, 0.85), (t - 0.25) / 0.35);
    if (t < 0.85) return mix(vec3(1.0, 0.96, 0.85), vec3(1.0, 0.78, 0.55), (t - 0.60) / 0.25);
    return mix(vec3(1.0, 0.78, 0.55), vec3(1.0, 0.48, 0.32), (t - 0.85) / 0.15);
}

void main() {
    vec3 scene = texture(DiffuseSampler, texCoord0).rgb;
    float depth = texture(DepthSampler, texCoord0).r;

    // Only draw on sky pixels (respect both vanilla and Distant Horizons depth)
    if (depth < 0.9999 || NightFactor <= 0.01) {
        fragColor = vec4(scene, 1.0);
        return;
    }
    if (HasDhDepth != 0 && texture(DhDepthSampler, texCoord0).r < 0.9999) {
        fragColor = vec4(scene, 1.0);
        return;
    }

    vec3 dir = reconstructWorldDir(texCoord0);
    float horizonMask = smoothstep(0.02, 0.22, dir.y);
    float clearSky = NightFactor * (1.0 - RainStrength * 0.92) * horizonMask * AltitudeBoost;
    if (clearSky <= 0.005) {
        fragColor = vec4(scene, 1.0);
        return;
    }

    // Slow celestial rotation around Polaris axis
    float rotAngle = Time * 0.008;
    float ca = cos(rotAngle);
    float sa = sin(rotAngle);
    vec3 skyDir = normalize(vec3(dir.x * ca - dir.z * sa, dir.y, dir.x * sa + dir.z * ca));

    // 1) Milky Way band & emission nebulae
    float galacticPlane = exp(-pow(abs(skyDir.y * 0.72 + skyDir.x * 0.69), 1.6) * 5.5);
    float nebNoise = noise3(skyDir * 5.0) * 0.6 + noise3(skyDir * 11.0 + 3.7) * 0.4;
    float nebNoise2 = noise3(skyDir * 8.5 + vec3(4.1, 1.9, 7.3));
    vec3 milkyWay = mix(vec3(0.14, 0.20, 0.38), vec3(0.36, 0.22, 0.44), nebNoise2)
                  * galacticPlane * smoothstep(0.35, 0.82, nebNoise) * 0.55 * NebulaIntensity;

    // 2) Multi-scale spectral starfield
    vec3 stars = vec3(0.0);
    for (int layer = 0; layer < 2; layer++) {
        float scale = (layer == 0) ? 140.0 : 260.0;
        vec3 cell = floor(skyDir * scale);
        vec3 rnd = hash33(cell + float(layer) * 31.7);
        vec3 center = (cell + 0.15 + 0.7 * rnd) / scale;
        float dist = length(skyDir - normalize(center)) * scale;
        float threshold = (layer == 0) ? 0.978 : 0.965;
        if (rnd.x > threshold) {
            float mag = smoothstep(threshold, 1.0, rnd.x);
            float twinkle = 0.78 + 0.22 * sin(Time * (2.5 + rnd.y * 4.0) + rnd.z * 30.0);
            float core = exp(-dist * dist * (layer == 0 ? 18.0 : 28.0));
            stars += spectralColor(rnd.y) * core * (0.45 + 1.15 * mag) * twinkle;
        }
    }

    // 3) Occasional shooting stars
    vec3 meteor = vec3(0.0);
    if (ShootingStarsEnabled != 0) {
        float slot = floor(Time * 0.18);
        float phase = fract(Time * 0.18);
        if (phase < 0.22) {
            vec3 seed = hash33(vec3(slot, 13.7, 41.3));
            vec3 startDir = normalize(vec3(seed.x * 1.4 - 0.7, 0.35 + seed.y * 0.55, seed.z * 1.4 - 0.7));
            vec3 vel = normalize(vec3(seed.z - 0.5, -0.35, seed.x - 0.5));
            float p = phase / 0.22;
            vec3 head = normalize(startDir + vel * p * 0.45);
            vec3 tail = normalize(startDir + vel * max(0.0, p - 0.14) * 0.45);
            vec3 seg = head - tail;
            float tProj = clamp(dot(dir - tail, seg) / max(dot(seg, seg), 1e-5), 0.0, 1.0);
            vec3 closest = tail + seg * tProj;
            float dLine = length(dir - closest);
            float streak = exp(-dLine * 420.0) * tProj * sin(p * 3.14159);
            meteor = vec3(0.85, 0.94, 1.0) * streak * 1.8;
        }
    }

    vec3 astroAdd = (milkyWay + stars * StarBrightness + meteor) * clearSky;
    fragColor = vec4(scene + astroAdd, 1.0);
}

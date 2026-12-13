#version 150

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;
uniform mat4 InvViewProj;
uniform vec3 CameraPos;
uniform vec3 SunDir;
uniform float AnimationPhase;
uniform sampler2D WaterColumns;
uniform vec2 WaterOrigin;
uniform float DaylightFactor;
uniform float RainLevel;
uniform float CausticStrength;
uniform int CameraUnderwater;

in vec2 texCoord0;
out vec4 fragColor;

vec2 hash22(vec2 p) {
    p = vec2(dot(p, vec2(127.1, 311.7)), dot(p, vec2(269.5, 183.3)));
    return fract(sin(p) * 43758.5453);
}

float causticLayer(vec2 q, float phase, bool alternate) {
    // Periodic in space (also protects precision at far world coordinates) and time.
    float wave = alternate ? 1.9634954 : 1.3744468;
    vec2 p = mod(mod(q, 64.0) * wave, 6.2831853) - 12.4;
    vec2 i = p;
    float c = 1.0;
    float inten = 0.055;
    for (int n = 0; n < 3; ++n) {
        // Integer cycle counts make the reset of AnimationPhase from 2PI to 0 invisible.
        float cycles = alternate ? (n == 0 ? 18.0 : (n == 1 ? 3.0 : -3.0))
                                 : (n == 0 ? -24.0 : (n == 1 ? -3.0 : 3.0));
        float nt = phase * cycles;
        i = p + vec2(cos(nt - i.x) + sin(nt + i.y), sin(nt - i.y) + cos(nt + i.x));
        c += 1.0 / max(length(vec2(p.x / (sin(i.x + nt) / inten), p.y / (cos(i.y + nt) / inten))), 0.001);
    }
    return 1.0 - smoothstep(0.0, 0.22, clamp(abs(c / 3.0 - 1.0) * 0.18, 0.0, 1.0));
}

void main() {
    vec4 scene = texture(SceneSampler, texCoord0);
    float depth = texture(DepthSampler, texCoord0).r;
    vec4 clipPos = vec4(texCoord0 * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 worldH = InvViewProj * clipPos;
    vec3 worldRelPos = worldH.xyz / (abs(worldH.w) > 1.0e-5 ? worldH.w : 1.0);
    vec3 rawN = cross(dFdx(worldRelPos), dFdy(worldRelPos));
    float depthJump = max(abs(dFdx(depth)), abs(dFdy(depth)));
    if (depth >= 0.99995 || DaylightFactor <= 0.03 || CausticStrength <= 0.001
            || abs(worldH.w) <= 1.0e-5 || depthJump > 0.0025) {
        fragColor = scene;
        return;
    }
    float dist = length(worldRelPos);
    if (dist > 72.0) {
        fragColor = scene;
        return;
    }

    vec3 worldPos = CameraPos + worldRelPos;
    ivec2 tc = ivec2(floor(worldPos.xz) - WaterOrigin);
    ivec2 size = textureSize(WaterColumns, 0);
    if (any(lessThan(tc, ivec2(0))) || any(greaterThanEqual(tc, size))) {
        fragColor = scene;
        return;
    }
    vec2 surfaceFloor = texelFetch(WaterColumns, tc, 0).rg;
    float waterDepth = surfaceFloor.x - worldPos.y;
    bool onSurfaceAboveWater = (CameraUnderwater == 0) && abs(waterDepth) <= 0.35 && surfaceFloor.x > surfaceFloor.y;
    if (!onSurfaceAboveWater && (waterDepth <= 0.02 || waterDepth >= 14.0 || worldPos.y < surfaceFloor.y - 0.06)) {
        fragColor = scene;
        return;
    }

    float nLen = length(rawN);
    vec3 normal = nLen > 1.0e-6 ? (rawN / nLen) : vec3(0.0, 1.0, 0.0);
    if (dot(normal, -worldRelPos) < 0.0) {
        normal = -normal;
    }
    float upFacing = smoothstep(0.15, 0.70, normal.y);
    if (upFacing <= 0.01) {
        fragColor = scene;
        return;
    }

    float distFade = 1.0 - smoothstep(18.0, 36.0, max(abs(worldRelPos.x), abs(worldRelPos.z)));
    float depthEnvelope = onSurfaceAboveWater
            ? (1.0 - smoothstep(4.5, 14.0, max(0.5, surfaceFloor.x - surfaceFloor.y))) * 0.78
            : smoothstep(0.02, 0.45, waterDepth) * (1.0 - smoothstep(4.5, 14.0, waterDepth));
    float mask = upFacing * depthEnvelope * distFade;
    if (mask <= 0.005) {
        fragColor = scene;
        return;
    }

    vec3 viewDir = normalize(-worldRelPos);
    float ndotv = clamp(dot(normal, viewDir), 0.0, 1.0);
    float refractedView = (CameraUnderwater != 0) ? 1.0 : pow(ndotv, 1.45);

    vec3 sun = normalize(SunDir);
    float projH = onSurfaceAboveWater ? 1.15 : waterDepth;
    vec2 projXZ = worldPos.xz - sun.xz * (projH / max(abs(sun.y), 0.25));
    // Crisp 1/16-block pixel-aligned projection matching vanilla voxel aesthetic
    vec2 snappedXZ = (floor(projXZ * 16.0) + 0.5) / 16.0;
    float pattern = causticLayer(snappedXZ, AnimationPhase, false) * 0.7
                  + causticLayer(snappedXZ + 1.7, AnimationPhase, true) * 0.3;

    float strength = mask * smoothstep(0.025, 0.18, sun.y) * DaylightFactor * (1.0 - RainLevel * 0.72) * CausticStrength;
    float waterLuma = max(dot(scene.rgb, vec3(0.299, 0.587, 0.114)), 0.04);
    vec3 causticTint = mix(scene.rgb, vec3(0.55, 0.88, 0.96) * waterLuma * 1.45, 0.45) * (pattern * strength * refractedView * 0.48);

    // Rain droplet concentric ripples on water surface (non-emissive)
    vec3 rippleTint = vec3(0.0);
    if (CameraUnderwater == 0 && RainLevel > 0.02 && onSurfaceAboveWater) {
        vec2 rp = worldPos.xz * 1.35;
        vec2 cell = floor(rp);
        vec2 f = fract(rp);
        float rippleSum = 0.0;
        float rippleClock = AnimationPhase * (128.0 / 6.2831853);
        for (int ry = -1; ry <= 1; ry++) {
            for (int rx = -1; rx <= 1; rx++) {
                vec2 g = vec2(float(rx), float(ry));
                vec2 h = hash22(cell + g);
                float phase = fract(rippleClock * (0.95 + h.x * 0.55) + h.y);
                vec2 center = g + 0.15 + 0.70 * h;
                float d = length(f - center);
                float radius = phase * 0.85;
                float ring = exp(-pow((d - radius) * 26.0, 2.0)) * (1.0 - phase) * smoothstep(0.0, 0.12, phase);
                rippleSum += ring;
            }
        }
        rippleTint = vec3(0.75, 0.86, 0.95) * (rippleSum * mask * RainLevel * (0.35 + 0.65 * DaylightFactor) * 0.22);
    }

    fragColor = vec4(clamp(scene.rgb + causticTint + rippleTint, 0.0, 1.0), scene.a);
}

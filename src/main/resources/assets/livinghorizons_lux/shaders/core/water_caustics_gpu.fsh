#version 150

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;
uniform mat4 InvViewProj;
uniform vec3 CameraPos;
uniform vec3 SunDir;
uniform float TimeSec;
uniform float WaterLevel;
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

float voronoiCaustic(vec2 p, float t) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    float d1 = 8.0;
    float d2 = 8.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 g = vec2(float(x), float(y));
            vec2 o = 0.5 + 0.4 * sin(t + 6.2831853 * hash22(i + g));
            vec2 r = g + o - f;
            float d = dot(r, r);
            if (d < d1) {
                d2 = d1;
                d1 = d;
            } else if (d < d2) {
                d2 = d;
            }
        }
    }
    return 1.0 - smoothstep(0.0, 0.22, sqrt(d2) - sqrt(d1));
}

void main() {
    vec4 scene = texture(SceneSampler, texCoord0);
    float depth = texture(DepthSampler, texCoord0).r;
    if (depth >= 0.99995 || DaylightFactor <= 0.03 || CausticStrength <= 0.001) {
        fragColor = scene;
        return;
    }

    vec4 clipPos = vec4(texCoord0 * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 worldH = InvViewProj * clipPos;
    if (abs(worldH.w) <= 1.0e-5) {
        fragColor = scene;
        return;
    }
    vec3 worldRelPos = worldH.xyz / worldH.w;
    float dist = length(worldRelPos);
    if (dist > 72.0) {
        fragColor = scene;
        return;
    }

    float depthJump = max(abs(dFdx(depth)), abs(dFdy(depth)));
    if (depthJump > 0.0025) {
        fragColor = scene;
        return;
    }
    vec3 rawN = cross(dFdx(worldRelPos), dFdy(worldRelPos));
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

    vec3 worldPos = CameraPos + worldRelPos;
    float distFade = 1.0 - smoothstep(32.0, 70.0, dist);
    float mask = 0.0;
    float projDepth = 1.5;

    if (CameraUnderwater != 0) {
        float waterDepth = WaterLevel - worldPos.y;
        if (waterDepth <= 0.02 || waterDepth >= 16.0) {
            fragColor = scene;
            return;
        }
        float depthEnvelope = smoothstep(0.02, 0.40, waterDepth) * (1.0 - smoothstep(5.0, 16.0, waterDepth));
        mask = upFacing * depthEnvelope * distFade;
        projDepth = waterDepth;
    } else {
        // Above water: DepthSampler hits the water surface itself, so detect water hue & flat-ish normal
        float waterHue = smoothstep(-0.02, 0.12, scene.b - max(scene.r, scene.g * 0.92));
        float nearWaterY = 1.0 - smoothstep(1.5, 5.0, abs(worldPos.y - WaterLevel));
        mask = upFacing * waterHue * nearWaterY * distFade * 0.75;
        projDepth = 1.25;
    }

    if (mask <= 0.005) {
        fragColor = scene;
        return;
    }

    vec3 viewDir = normalize(-worldRelPos);
    float ndotv = clamp(dot(normal, viewDir), 0.0, 1.0);
    float refractedView = (CameraUnderwater != 0) ? 1.0 : pow(ndotv, 1.45);

    vec3 sun = normalize(SunDir);
    vec2 entry = worldPos.xz + sun.xz / max(abs(sun.y), 0.22) * projDepth;
    vec2 snapped = (floor(entry * 16.0) + 0.5) / 16.0;
    float c = voronoiCaustic(snapped * 0.72, TimeSec * 0.75) * 0.65
            + voronoiCaustic(snapped * 1.32 + vec2(7.3, 2.9), TimeSec * 1.08) * 0.35;
    float pattern = smoothstep(0.10, 0.92, c) * (0.45 + 0.55 * c);

    float strength = mask * DaylightFactor * (1.0 - RainLevel * 0.72) * CausticStrength;
    float waterLuma = max(dot(scene.rgb, vec3(0.299, 0.587, 0.114)), 0.04);
    vec3 causticTint = mix(scene.rgb, vec3(0.55, 0.88, 0.96) * waterLuma * 1.45, 0.45) * (pattern * strength * refractedView * 0.48);

    // Rain droplet concentric ripples on water surface (Immersive VFX inspired, non-emissive)
    vec3 rippleTint = vec3(0.0);
    if (CameraUnderwater == 0 && RainLevel > 0.02) {
        vec2 rp = worldPos.xz * 1.35;
        vec2 cell = floor(rp);
        vec2 f = fract(rp);
        float rippleSum = 0.0;
        for (int ry = -1; ry <= 1; ry++) {
            for (int rx = -1; rx <= 1; rx++) {
                vec2 g = vec2(float(rx), float(ry));
                vec2 h = hash22(cell + g);
                float phase = fract(TimeSec * (0.95 + h.x * 0.55) + h.y);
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

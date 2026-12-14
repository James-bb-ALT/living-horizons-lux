#version 150

uniform sampler2D DiffuseSampler;
uniform sampler2D DepthSampler;

uniform mat4 InvViewProj;
uniform sampler2D LodDepth;
uniform int HasLod;
uniform float MissingLodRange;
uniform vec3 Forward;
uniform vec3 LodClip;
uniform vec3 CameraPos;
uniform vec3 SunDir;
uniform vec3 FogColor;
uniform vec3 HorizonColor;
uniform float FogDensity;
uniform float HeightFalloff;
uniform float SunScattering;
uniform float BaseHeight;
uniform float RainStrength;
uniform float DayFactor;

in vec2 texCoord0;
out vec4 fragColor;

vec3 reconstructWorldPos(vec2 uv, float depth) {
    vec4 clip = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 worldRel = InvViewProj * clip;
    return (worldRel.xyz / max(abs(worldRel.w), 1e-5)) + CameraPos;
}

void main() {
    vec3 scene = texture(DiffuseSampler, texCoord0).rgb;
    float depth = texture(DepthSampler, texCoord0).r;

    vec3 worldPos = reconstructWorldPos(texCoord0, depth);
    if (depth >= 1.0) {
        fragColor = vec4(scene, 1.0);
        if (HasLod == 0) return;
        ivec2 size = textureSize(LodDepth, 0);
        float d = texelFetch(LodDepth, min(ivec2(texCoord0 * vec2(size)), size - 1), 0).r;
        if (d == LodClip.z) return;
        float z = LodClip.x * LodClip.y / mix(LodClip.x, LodClip.y, abs(LodClip.z - d));
        vec3 ray = normalize(worldPos - CameraPos);
        worldPos = CameraPos + ray * (z / max(dot(ray, Forward), 0.0001));
    }
    vec3 toFrag = worldPos - CameraPos;
    float dist = length(toFrag);
    vec3 viewDir = toFrag / max(dist, 1e-4);

    // Distance fog with smooth biome-driven density
    float effDensity = FogDensity * (1.0 + RainStrength * 0.85) * 0.0042;
    float distFog = 1.0 - exp(-dist * effDensity);

    // Height-based valley/ground mist (Immersive VFX style)
    float heightDelta = max(0.0, worldPos.y - BaseHeight);
    float heightMask = exp(-heightDelta * max(0.015, HeightFalloff * 0.045));
    float heightFog = (1.0 - exp(-dist * effDensity * 1.65)) * heightMask * 0.65;

    float fogAmount = clamp(max(distFog, heightFog), 0.0, 0.88);

    // Mie sun in-scattering
    float sunDot = max(dot(viewDir, normalize(SunDir)), 0.0);
    float mie = pow(sunDot, 5.0) * SunScattering * DayFactor * (1.0 - RainStrength * 0.75);
    vec3 sunGlow = mix(vec3(1.0, 0.72, 0.42), vec3(1.0, 0.95, 0.85), clamp(SunDir.y * 2.5, 0.0, 1.0));

    vec3 fogCol = mix(FogColor, HorizonColor, clamp(1.0 - abs(viewDir.y) * 2.0, 0.0, 1.0));
    fogCol += sunGlow * mie * 0.42;

    // Without a usable DH depth buffer, taper the local contribution before
    // the chunk boundary. Horizontal distance keeps this stable when flying.
    if (MissingLodRange > 0.0) {
        float edge = length(toFrag.xz) / MissingLodRange;
        fogAmount *= 1.0 - smoothstep(0.45, 0.85, edge);
    }
    vec3 outCol = mix(scene, fogCol, fogAmount);
    fragColor = vec4(outCol, 1.0);
}

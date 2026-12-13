#version 150

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;
uniform sampler2DShadow NearShadowSampler;
uniform sampler2DShadow FarShadowSampler;

uniform mat4 InvViewProj;
uniform mat4 NearMat;
uniform mat4 FarMat;
uniform vec4 CascadeParams; // x=nearRadius, y=farRadius, z=texelSize, w=strength
uniform vec4 ShadowConfig;  // x=biasScale, y=normalBias, z=softness, w=reserved
uniform vec3 SunDir;
uniform int PcfMode;

in vec2 texCoord0;
out vec4 fragColor;

float samplePcf(sampler2DShadow depthMap, vec3 proj, float texelSize, float bias, int mode) {
    if (proj.x <= 0.002 || proj.x >= 0.998 || proj.y <= 0.002 || proj.y >= 0.998 || proj.z <= 0.0 || proj.z >= 1.0) {
        return 1.0;
    }
    float baseZ = clamp(proj.z - bias, 0.0, 1.0);
    if (mode <= 0) {
        return texture(depthMap, vec3(proj.xy, baseZ));
    }
    const vec2 poisson8[8] = vec2[](
        vec2(-0.7071,  0.7071), vec2(-0.0000, -0.8750), vec2( 0.5303,  0.5303), vec2(-0.6250, -0.0000),
        vec2( 0.3536, -0.3536), vec2(-0.0000,  0.3750), vec2(-0.1768, -0.1768), vec2( 0.2500,  0.0000)
    );
    float softScale = max(ShadowConfig.z, 0.35);
    float spread = texelSize * ((mode >= 2) ? 1.85 : 1.15) * softScale;
    float sum = 0.0;
    int taps = (mode >= 2) ? 8 : 4;
    for (int i = 0; i < 8; i++) {
        if (i >= taps) break;
        vec2 off = poisson8[i] * spread;
        sum += texture(depthMap, vec3(proj.xy + off, baseZ));
    }
    return sum / float(taps);
}

void main() {
    vec4 scene = texture(SceneSampler, texCoord0);
    float depth = texture(DepthSampler, texCoord0).r;
    if (depth >= 0.9999 || CascadeParams.w <= 0.001) {
        fragColor = scene;
        return;
    }

    vec4 clip = vec4(texCoord0 * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 rel4 = InvViewProj * clip;
    vec3 relPos = rel4.xyz / max(abs(rel4.w), 1.0e-5);

    float distXZ = length(relPos.xz);
    float farRadius = max(CascadeParams.y, 1.0);
    if (distXZ >= farRadius) {
        fragColor = scene;
        return;
    }

    float depthJump = max(abs(dFdx(depth)), abs(dFdy(depth)));
    vec3 rawN = cross(dFdx(relPos), dFdy(relPos));
    float nLen = length(rawN);
    vec3 normal = (depthJump < 0.0025 && nLen > 1.0e-5) ? (rawN / nLen) : vec3(0.0, 1.0, 0.0);
    if (dot(normal, -relPos) < 0.0) {
        normal = -normal;
    }

    vec3 sun = normalize(SunDir);
    float nDotL = dot(normal, sun);
    float slopeBias = mix(0.0032, 0.0008, clamp(abs(nDotL), 0.0, 1.0)) * max(ShadowConfig.x, 0.2);
    vec3 biasedPos = relPos + normal * max(ShadowConfig.y, 0.04);

    float nearRadius = max(CascadeParams.x, 1.0);
    float nearVis = 1.0;
    if (distXZ < nearRadius) {
        vec4 np = NearMat * vec4(biasedPos, 1.0);
        nearVis = samplePcf(NearShadowSampler, np.xyz / max(np.w, 1.0e-5), CascadeParams.z, slopeBias, PcfMode);
    }

    vec4 fp = FarMat * vec4(biasedPos, 1.0);
    float farVis = samplePcf(FarShadowSampler, fp.xyz / max(fp.w, 1.0e-5), CascadeParams.z, slopeBias * 2.2, min(PcfMode, 1));

    float cascadeBlend = smoothstep(nearRadius * 0.75, nearRadius * 0.98, distXZ);
    float vis = mix(nearVis, farVis, cascadeBlend);
    float edgeFade = smoothstep(farRadius * 0.84, farRadius, distXZ);
    vis = mix(vis, 1.0, edgeFade);

    // Subtle cool sky tint inside shadowed regions for natural daytime look
    float shadowMask = clamp((1.0 - vis) * CascadeParams.w, 0.0, 0.85);
    vec3 litCol = scene.rgb;
    vec3 shadowCol = scene.rgb * vec3(0.56, 0.62, 0.74);
    vec3 outCol = mix(litCol, shadowCol, shadowMask);

    fragColor = vec4(outCol, scene.a);
}

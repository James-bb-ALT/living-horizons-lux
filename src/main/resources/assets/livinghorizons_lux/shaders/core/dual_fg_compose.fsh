#version 150

uniform sampler2D OldWorld;
uniform sampler2D NewWorld;
uniform sampler2D NewFinished;
uniform sampler2D FlowAB;
uniform sampler2D FlowBA;
uniform sampler2D OldDepth;
uniform sampler2D NewDepth;

in vec2 texCoord0;
out vec4 fragColor;

bool inImage(vec2 uv) {
    return all(greaterThanEqual(uv, vec2(0.0))) && all(lessThan(uv, vec2(1.0)));
}

vec4 nearestAt(sampler2D samplerImage, vec2 uv) {
    ivec2 s = textureSize(samplerImage, 0);
    return texelFetch(samplerImage, clamp(ivec2(uv * vec2(s)), ivec2(0), s - 1), 0);
}

float difference(vec3 a, vec3 b) {
    vec3 d = abs(a - b);
    return max(d.r, max(d.g, d.b));
}

float depthSignature(sampler2D depth, vec2 uv) {
    return -log2(max(0.000001, 1.0 - nearestAt(depth, uv).r));
}

vec4 flowAt(sampler2D flow, vec2 uv, float depth) {
    // Do not filter motion across silhouettes. The packed depth rejects
    // mismatched coarse flow on thin foregrounds and far background edges.
    vec4 m = nearestAt(flow, uv);
    m.z *= 1.0 - smoothstep(0.10, 0.45, abs(m.w - depth));
    return m;
}

vec3 warp(sampler2D colors, sampler2D depth, sampler2D oppositeDepth,
          sampler2D flow, sampler2D opposite, vec2 midpoint, out float score) {
    vec2 p = midpoint;
    vec2 grid = vec2(textureSize(flow, 0));
    for (int i = 0; i < 2; ++i) {
        vec4 m = flowAt(flow, p, depthSignature(depth, p));
        if (m.z < 0.12) break;
        vec2 next = midpoint - m.xy * 0.5;
        if (!inImage(next)) { score = 0.0; return vec3(0.0); }
        if (length((next - p) * grid) < 0.16) break;
        p = next;
    }
    vec4 m = flowAt(flow, p, depthSignature(depth, p));
    vec2 other = p + m.xy;
    if (!inImage(other) || m.z < 0.12) { score = 0.0; return vec3(0.0); }
    vec4 back = flowAt(opposite, other, depthSignature(oppositeDepth, other));
    float residual = length((p + 0.5 * m.xy - midpoint) * grid);
    float cycleError = length((m.xy + back.xy) * grid);
    float midpointAgreement = 1.0 - smoothstep(0.32, 1.15, residual);
    float reverseAgreement = back.z > 0.12 ? 1.0 - smoothstep(0.45, 2.0, cycleError) : 0.54;
    score = m.z * midpointAgreement * reverseAgreement;
    return texture(colors, p).rgb;
}

void main() {
    vec2 uv = texCoord0;
    vec3 current = texture(NewWorld, uv).rgb;
    vec3 finished = texture(NewFinished, uv).rgb;

    // Comparisons are aligned in unwarped full-resolution screen space.
    // Preserve crosshair/text/hand where the finished capture differs rather
    // than interpolating user-interface elements as if anchored in 3D.
    if (difference(finished, current) > 0.035) {
        fragColor = vec4(finished, 1.0);
        return;
    }

    float oldScore;
    float newScore;
    vec3 a = warp(OldWorld, OldDepth, NewDepth, FlowAB, FlowBA, uv, oldScore);
    vec3 b = warp(NewWorld, NewDepth, OldDepth, FlowBA, FlowAB, uv, newScore);
    vec3 result = current;
    if (oldScore > 0.30 && newScore > 0.30 && difference(a, b) < 0.20) {
        result = mix(a, b, newScore / max(0.001, oldScore + newScore));
    } else if (newScore > 0.27 && newScore + 0.07 >= oldScore) {
        result = b;
    } else if (oldScore > 0.36 && oldScore > newScore + 0.07) {
        result = a;
    }
    float lateOverlay = smoothstep(0.006, 0.035, difference(finished, current));
    fragColor = vec4(mix(result, finished, lateOverlay), 1.0);
}

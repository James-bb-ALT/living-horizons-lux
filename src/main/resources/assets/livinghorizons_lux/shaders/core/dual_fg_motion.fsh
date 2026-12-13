#version 150

// One invocation for each direction. RG is destination minus source UV,
// B is correspondence confidence, A is the source surface's encoded depth.
uniform sampler2D FromColor;
uniform sampler2D ToColor;
uniform sampler2D FromDepth;
uniform sampler2D ToDepth;
uniform mat4 FromTo;
uniform mat4 FromToSky;
uniform int Mode;  // 0 = optical, 1 = depth/camera

in vec2 texCoord0;
out vec4 fragColor;

const float SKY = 0.999995;
const float MIN_COVERAGE = 0.000001;
const vec2 DIRECTIONS[8] = vec2[8](
    vec2(-1, 0), vec2(1, 0), vec2(0, -1), vec2(0, 1),
    vec2(-1, -1), vec2(1, -1), vec2(-1, 1), vec2(1, 1)
);

bool inImage(vec2 uv) {
    return all(greaterThanEqual(uv, vec2(0.0))) && all(lessThan(uv, vec2(1.0)));
}

float depthAt(sampler2D depths, vec2 uv) {
    ivec2 size = textureSize(depths, 0);
    return texelFetch(depths, clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1), 0).r;
}

float encodeDepth(float d) {
    return -log2(max(MIN_COVERAGE, 1.0 - d));
}

float depthAgreement(float expected, float actual) {
    if (expected >= SKY || actual >= SKY) return (expected >= SKY && actual >= SKY) ? 1.0 : 0.0;
    return 1.0 - smoothstep(0.055, 0.32, abs(encodeDepth(expected) - encodeDepth(actual)));
}

bool cameraMap(vec2 uv, float depth, out vec2 toUv, out float toDepth) {
    vec4 position = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 clip = depth >= SKY ? FromToSky * position : FromTo * position;
    if (!(clip.w > 0.00001)) return false;
    vec3 projected = clip.xyz / clip.w * 0.5 + 0.5;
    toUv = projected.xy;
    toDepth = depth >= SKY ? depth : projected.z;
    return inImage(toUv) && toDepth >= 0.0 && toDepth <= 1.0 &&
           dot(toUv - uv, toUv - uv) < 0.14;
}

vec3 feature(vec3 rgb) {
    return vec3(dot(rgb, vec3(0.24, 0.65, 0.11)), rgb.r - rgb.g, rgb.b - rgb.g);
}

float difference(vec3 a, vec3 b) {
    return dot(abs(a - b), vec3(0.70, 0.15, 0.15));
}

float patchCost(vec2 p, vec2 dx, vec2 dy, vec3 c, vec3 a, vec3 b, vec3 d, vec3 e) {
    if (!inImage(p) || !inImage(p - dx - dy) || !inImage(p + dx + dy)) return 2.0;
    return 0.36 * difference(c, feature(texture(ToColor, p).rgb))
         + 0.16 * (difference(a, feature(texture(ToColor, p + dx).rgb)) +
                   difference(b, feature(texture(ToColor, p - dx).rgb)) +
                   difference(d, feature(texture(ToColor, p + dy).rgb)) +
                   difference(e, feature(texture(ToColor, p - dy).rgb)));
}

void main() {
    vec2 uv = texCoord0;
    vec2 texel = 1.0 / vec2(textureSize(FromColor, 0));
    float depth = depthAt(FromDepth, uv);
    float level = encodeDepth(depth);
    vec2 projected = uv;
    float predictedDepth = depth;
    bool mapValid = cameraMap(uv, depth, projected, predictedDepth);

    if (Mode == 1) {
        if (!mapValid) { fragColor = vec4(0.0, 0.0, 0.0, level); return; }
        float paired = depthAgreement(predictedDepth, depthAt(ToDepth, projected));
        // Reject nearby depth discontinuities instead of carrying foreground motion into sky/background.
        vec2 h = vec2(texel.x * 1.5, 0.0);
        vec2 v = vec2(0.0, texel.y * 1.5);
        float surface = min(min(depthAgreement(depth, depthAt(FromDepth, uv - h)),
                                depthAgreement(depth, depthAt(FromDepth, uv + h))),
                            min(depthAgreement(depth, depthAt(FromDepth, uv - v)),
                                depthAgreement(depth, depthAt(FromDepth, uv + v))));
        fragColor = vec4(projected - uv, paired * mix(0.32, 1.0, surface), level);
        return;
    }

    vec2 h = vec2(texel.x * 3.0, 0.0);
    vec2 v = vec2(0.0, texel.y * 3.0);
    vec3 c = feature(texture(FromColor, uv).rgb);
    vec3 a = feature(texture(FromColor, clamp(uv + h, 0.0, 1.0)).rgb);
    vec3 b = feature(texture(FromColor, clamp(uv - h, 0.0, 1.0)).rgb);
    vec3 d = feature(texture(FromColor, clamp(uv + v, 0.0, 1.0)).rgb);
    vec3 e = feature(texture(FromColor, clamp(uv - v, 0.0, 1.0)).rgb);
    float detail = max(max(difference(c, a), difference(c, b)), max(difference(c, d), difference(c, e)));
    vec2 best = uv;
    float cost = patchCost(uv, h, v, c, a, b, d, e);
    float baseCost = cost;
    if (mapValid) {
        float cameraCost = patchCost(projected, h, v, c, a, b, d, e);
        if (cameraCost + 0.002 < cost) {
            best = projected;
            cost = cameraCost;
        }
    }
    // Flat regions have no measurable optical direction. Preserve a plausible
    // depth/camera solution when available; never expand into a broad search on flat sky.
    if (detail < 0.012 || cost < 0.0015) {
        float certainty = 1.0 - smoothstep(0.025, 0.12, cost);
        if (detail < 0.012 && mapValid &&
            depthAgreement(predictedDepth, depthAt(ToDepth, projected)) > 0.7 &&
            patchCost(projected, h, v, c, a, b, d, e) < 0.035) best = projected;
        if ((depth >= SKY) != (depthAt(ToDepth, best) >= SKY)) certainty = 0.0;
        fragColor = vec4(best - uv, certainty * (detail < 0.012 ? 0.64 : 0.99), level);
        return;
    }

    // Four bounded stages (maximum 24 candidates). Matching is quarter-res;
    // the final one-pixel step is measured in full-resolution source pixels.
    float largeStep = clamp(float(textureSize(FromColor, 0).x) / 166.0, 6.0, 22.0);
    for (int stage = 0; stage < 4; ++stage) {
        float stride = stage == 0 ? largeStep : (stage == 1 ? largeStep * 0.50 : (stage == 2 ? 2.0 : 0.75));
        vec2 origin = best;
        // Diagonals are needed on coarse stages; the fine passes refine the axes.
        int count = stage < 2 ? 8 : 4;
        for (int i = 0; i < count; ++i) {
            vec2 candidate = origin + DIRECTIONS[i] * texel * stride;
            float error = patchCost(candidate, h, v, c, a, b, d, e);
            float preference = 0.00013 * length((candidate - (mapValid ? projected : uv)) / texel);
            if (error + preference < cost) {
                cost = error + preference;
                best = candidate;
            }
        }
    }
    // Use permissive depth matching for image motion (objects can move in Z),
    // while excluding obvious foreground/sky mismatches and weak patch matches.
    float matchDepth = depthAt(ToDepth, best);
    float surface = (depth >= SKY) == (matchDepth >= SKY) ? 1.0 : 0.0;
    float certainty = (1.0 - smoothstep(0.024, 0.13, cost)) * surface;
    if (baseCost < cost + 0.004 && length((best - uv) / texel) > 1.5) certainty *= 0.67;
    fragColor = vec4(best - uv, certainty, level);
}

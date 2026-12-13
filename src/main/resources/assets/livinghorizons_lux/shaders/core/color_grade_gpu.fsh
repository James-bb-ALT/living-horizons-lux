#version 150

uniform sampler2D SceneSampler;
uniform float Exposure;
uniform float Contrast;
uniform float Saturation;
uniform float Vibrance;
uniform float Temperature;
uniform float Tint;
uniform float Gamma;

in vec2 texCoord0;
out vec4 fragColor;

void main() {
    vec4 scene = texture(SceneSampler, texCoord0);
    vec3 col = scene.rgb * Exposure;

    // Temperature (cool blue <-> warm amber) & Tint (green <-> magenta)
    col.r *= 1.0 + Temperature * 0.18 + Tint * 0.10;
    col.g *= 1.0 - Tint * 0.12;
    col.b *= 1.0 - Temperature * 0.18 + Tint * 0.10;
    col = max(col, vec3(0.0));

    // Contrast around perceptual midpoint (0.5)
    col = max(vec3(0.0), (col - 0.5) * Contrast + 0.5);

    // Saturation + Vibrance (boosts muted colors more than already-saturated ones)
    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    float maxC = max(col.r, max(col.g, col.b));
    float minC = min(col.r, min(col.g, col.b));
    float sat = maxC - minC;
    float vibFactor = 1.0 + Vibrance * (1.0 - clamp(sat * 1.5, 0.0, 1.0));
    col = max(vec3(0.0), mix(vec3(luma), col, Saturation * vibFactor));

    // Gamma
    col = pow(clamp(col, 0.0, 1.0), vec3(1.0 / max(Gamma, 0.25)));

    fragColor = vec4(clamp(col, 0.0, 1.0), scene.a);
}

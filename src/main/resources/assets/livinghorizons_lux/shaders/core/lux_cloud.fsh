#version 150

in vec2 horizontalPosition;
in float faceLight;
uniform vec3 CloudSky;
uniform vec3 CloudSun;
uniform vec3 CloudDay;
uniform vec3 CloudShade;
uniform float CloudRange;
out vec4 fragColor;

void main() {
    float viewDistance = length(horizontalPosition);
    if (viewDistance >= CloudRange) discard;
    vec3 lit = mix(CloudShade, CloudDay, faceLight);
    // Same sun, dusk and weather palette on every layer, independent of mesh quality.
    lit = mix(vec3(.078, .094, .145), lit, CloudSun.x);
    lit = mix(lit, lit * vec3(1.22, .72, .54) + vec3(.074, .036, .018), CloudSun.y * (.3 + .55 * faceLight));
    lit = mix(lit, lit * vec3(.60, .65, .72), CloudSun.z * .75);
    float fog = smoothstep(CloudRange * .49, CloudRange, viewDistance);
    fragColor = vec4(mix(lit, CloudSky, fog), 1.0);
}

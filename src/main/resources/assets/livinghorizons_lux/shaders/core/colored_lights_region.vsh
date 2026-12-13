#version 150

in vec3 Position;
in vec2 UV0;

uniform vec2 RegionUvMin;
uniform vec2 RegionUvMax;

out vec2 texCoord0;

void main() {
    texCoord0 = mix(RegionUvMin, RegionUvMax, UV0);
    gl_Position = vec4(texCoord0 * 2.0 - 1.0, Position.z, 1.0);
}

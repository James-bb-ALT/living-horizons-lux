#version 150

uniform sampler2D CloudSampler;

in vec2 texCoord0;
out vec4 fragColor;

void main() {
    fragColor = texture(CloudSampler, texCoord0);
}

#version 150

in vec3 Position;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec2 CloudOffset;
out vec2 horizontalPosition;
out float faceLight;

void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    horizontalPosition = Position.xz + CloudOffset;
    faceLight = Color.r;
}

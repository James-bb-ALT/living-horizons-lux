#version 430 core
// Each byte holds a channel's transmission cap (high nibble) and light (low).
// Slices are 96x96, arranged in eight columns. Never sample across a tile seam.
layout(local_size_x=16, local_size_y=16) in;
layout(rgba8, binding=0) uniform writeonly image2D OutputAtlas;
uniform sampler2D InputAtlas;
uniform int FinalStep;

uvec3 readCell(ivec2 p) {
    return uvec3(texelFetch(InputAtlas, p, 0).rgb * 255.0 + 0.5);
}

void main() {
    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
    ivec2 cell = p % 96;
    ivec2 tile = p / 96;
    int y = tile.x + 8 * tile.y;
    uvec3 data = readCell(p);
    uvec3 cap = data >> 4u;
    uvec3 light = data & 15u;
    if (any(greaterThan(cap, light))) {
        uvec3 n = uvec3(0);
        if (cell.x > 0)  n = max(n, readCell(p - ivec2(1,0)) & 15u);
        if (cell.x < 95) n = max(n, readCell(p + ivec2(1,0)) & 15u);
        if (cell.y > 0)  n = max(n, readCell(p - ivec2(0,1)) & 15u);
        if (cell.y < 95) n = max(n, readCell(p + ivec2(0,1)) & 15u);
        if (y > 0) n = max(n, readCell(p + (tile.x == 0 ? ivec2(672,-96) : ivec2(-96,0))) & 15u);
        if (y < 47) n = max(n, readCell(p + (tile.x == 7 ? ivec2(-672,96) : ivec2(96,0))) & 15u);
        light = max(light, min(cap, max(n, uvec3(1)) - 1u));
    }
    uvec3 rgb = FinalStep != 0 ? light * 17u : (cap << 4u) | light;
    imageStore(OutputAtlas, p, vec4(vec3(rgb) / 255.0, 1.0));
}

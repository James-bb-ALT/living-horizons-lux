#version 150
// GLSL 1.50 fragment port of AMD FidelityFX FSR 1 FP32 EASU, v1.20210629.
// https://github.com/GPUOpen-Effects/FidelityFX-FSR/blob/master/ffx-fsr/ffx_fsr1.h
// FidelityFX Super Resolution Sample
//
// Copyright (c) 2021 Advanced Micro Devices, Inc. All rights reserved.
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files(the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and / or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions :
// The above copyright notice and this permission notice shall be included in
// all copies or substantial portions of the Software.
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
// THE SOFTWARE.

uniform sampler2D LowResSampler;
in vec2 texCoord0;
out vec4 fragColor;

vec3 loadTap(ivec2 p, ivec2 size) {
    return texelFetch(LowResSampler, clamp(p, ivec2(0), size-1), 0).rgb;
}
float luma(vec3 rgb) { return rgb.g + 0.5 * (rgb.r + rgb.b); }

void edge(inout vec2 dir, inout float strength, float w,
          float a, float b, float c, float d, float e) {
    vec2 gradient = vec2(d-b, e-a);
    dir += gradient * w;
    vec2 span = max(abs(vec2(d-c, e-c)), abs(vec2(c-b, c-a)));
    vec2 len = clamp(abs(gradient) / max(span, vec2(1e-6)), 0.0, 1.0);
    strength += dot(len, len) * w;
}
void tap(inout vec3 colors, inout float weights, vec2 off, vec3 c,
         vec2 dir, vec2 len, float lob) {
    vec2 v = vec2(dot(off, dir), dot(off, vec2(-dir.y, dir.x))) * len;
    float dist2 = min(dot(v, v), 1.0/lob);
    float wb = 0.4 * dist2 - 1.0;
    float wa = lob * dist2 - 1.0;
    float weight = (1.5625 * wb * wb - 0.5625) * wa * wa;
    colors += c * weight;
    weights += weight;
}

void main() {
    ivec2 size = textureSize(LowResSampler, 0);
    vec2 p = texCoord0 * vec2(size) - 0.5;
    ivec2 xy = ivec2(floor(p));
    vec2 q = fract(p);
    const ivec2 o[12] = ivec2[12](
        ivec2(0,-1), ivec2(1,-1), ivec2(-1,0), ivec2(0,0),
        ivec2(1,0), ivec2(2,0), ivec2(-1,1), ivec2(0,1),
        ivec2(1,1), ivec2(2,1), ivec2(0,2), ivec2(1,2)
    );
    vec3 rgb[12];
    float y[12];
    for (int i = 0; i < 12; i++) {
        rgb[i] = loadTap(xy + o[i], size);
        y[i] = luma(rgb[i]);
    }

    vec2 dir = vec2(0.0);
    float s = 0.0;
    edge(dir, s, (1.0-q.x)*(1.0-q.y), y[0], y[2], y[3], y[4], y[7]);
    edge(dir, s, q.x*(1.0-q.y), y[1], y[3], y[4], y[5], y[8]);
    edge(dir, s, (1.0-q.x)*q.y, y[3], y[6], y[7], y[8], y[10]);
    edge(dir, s, q.x*q.y, y[4], y[7], y[8], y[9], y[11]);
    dir = dot(dir,dir) < (1.0/32768.0) ? vec2(1.0, 0.0) : normalize(dir);
    s *= 0.5;
    s *= s;
    float stretch = 1.0 / max(abs(dir.x), abs(dir.y));
    vec2 len = vec2(mix(1.0, stretch, s), 1.0 - 0.5 * s);
    float lob = mix(0.5, 0.21, s);
    vec3 colors = vec3(0.0);
    float weights = 0.0;
    for (int i = 0; i < 12; i++) {
        tap(colors, weights, vec2(o[i])-q, rgb[i], dir, len, lob);
    }
    vec3 lo = min(min(rgb[3],rgb[4]),min(rgb[7],rgb[8]));
    vec3 hi = max(max(rgb[3],rgb[4]),max(rgb[7],rgb[8]));
    fragColor = vec4(clamp(colors / max(weights, 1e-6), lo, hi), 1.0);
}

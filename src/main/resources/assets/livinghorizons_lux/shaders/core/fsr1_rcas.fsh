#version 150
// GLSL 1.50 fragment port of AMD FidelityFX FSR 1 FP32 RCAS, v1.20210629.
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
uniform float Sharpness;
in vec2 texCoord0;
out vec4 fragColor;
vec3 loadTap(ivec2 p, ivec2 size) {
    return texelFetch(LowResSampler, clamp(p, ivec2(0), size-1), 0).rgb;
}
float luma(vec3 rgb) { return rgb.g + 0.5 * (rgb.r + rgb.b); }
void main() {
    ivec2 size = textureSize(LowResSampler, 0);
    ivec2 p = ivec2(texCoord0 * vec2(size));
    vec3 b = loadTap(p + ivec2( 0,-1), size);
    vec3 d = loadTap(p + ivec2(-1, 0), size);
    vec3 e = loadTap(p, size);
    vec3 f = loadTap(p + ivec2( 1, 0), size);
    vec3 h = loadTap(p + ivec2( 0, 1), size);

    vec3 lo = min(min(b,d), min(f,h));
    vec3 hi = max(max(b,d), max(f,h));
    vec3 hitMin = min(lo, e) / max(4.0 * hi, vec3(1e-6));
    vec3 hitMax = (max(hi, e) - 1.0) / max(4.0 * (1.0-lo), vec3(1e-6));
    vec3 l = max(-hitMin, hitMax);
    float lobe = clamp(max(l.x, max(l.y, l.z)), -0.1875, 0.0) * clamp(Sharpness, 0.0, 1.0);

    // RCAS optional denoise; avoids sharpening existing noise.
    vec4 ringY = vec4(luma(b), luma(d), luma(f), luma(h));
    float eY = luma(e);
    float loY = min(eY, min(min(ringY.x, ringY.y), min(ringY.z, ringY.w)));
    float hiY = max(eY, max(max(ringY.x, ringY.y), max(ringY.z, ringY.w)));
    float noise = abs(dot(ringY, vec4(0.25)) - eY) / max(hiY - loY, 1e-6);
    lobe *= mix(1.0, 0.5, clamp(noise, 0.0, 1.0));
    fragColor = vec4(clamp((e + lobe * (b+d+f+h)) / (1.0+4.0*lobe), 0.0, 1.0), 1.0);
}

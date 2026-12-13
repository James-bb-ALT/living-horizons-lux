"""Run with Python, moderngl and a desktop OpenGL context."""
import struct
from pathlib import Path
import moderngl as gl

ctx = gl.create_standalone_context(require=330)
root = Path(__file__).resolve().parents[1] / "src/main/resources/assets/livinghorizons_lux/shaders/core"
vs = (root / "fullscreen_quad.vsh").read_text(encoding="utf8")
quad = ctx.buffer(struct.pack("20f", -1,-1,0,0,0, 1,-1,0,1,0, -1,1,0,0,1, 1,1,0,1,1))


def program(name):
    return ctx.program(vertex_shader=vs, fragment_shader=(root / name).read_text(encoding="utf8"))


def draw(p, size, **values):
    target = ctx.simple_framebuffer(size, components=4)
    target.use()
    for name, value in values.items():
        p[name].value = value
    vao = ctx.vertex_array(p, [(quad, "3f 2f", "Position", "UV0")])
    vao.render(gl.TRIANGLE_STRIP)
    data = target.read(components=4)
    target.release()
    vao.release()
    return data


def depth(value, unit):
    tex = ctx.texture((1,1), 1, struct.pack("f", value), dtype="f4")
    tex.use(unit)
    return tex


p = program("clouds_gpu.fsh")
clear = depth(1, 0)
params = dict(InvViewProj=(1.7,0,0,0, 0,0.65,0,0, 0,0.7,-1,0, 0,0,0,1),
              CameraPos=(0,80,0), SunDir=(0,1,0), DayFactor=1, CloudDensity=1,
              CloudCoverage=0.65, CloudHeight=272, CloudDepth=1.2, VolumetricEnabled=1,
              CloudLayers=3, CirrusParams=(1,1), QualitySteps=8)
images = []
for style in (4, 5):
    params["CloudStyle"] = style
    data = draw(p, (480,270), **params)
    assert 0 < sum(x > 0 for x in data[3::4]) < 480*270
    assert data == draw(p, (480,270), **dict(params, CirrusParams=(0,0), QualitySteps=32))
    images.append(data)
assert images[0] != images[1]

# Both depth paths should fog the same point 160 blocks in front of the camera.
p = program("biome_fog_gpu.fsh")
scene = depth(0, 0)
params = dict(InvViewProj=(1,0,0,0, 0,1,0,0, 0,0,0,0, 0,0,-160,1),
              Forward=(0,0,-1), DepthSampler=1, LodDepth=2, HasLod=1, SunDir=(0,1,0),
              FogColor=(1,1,1), HorizonColor=(1,1,1), FogDensity=1)
near = depth(0.5, 1)
local = draw(p, (1,1), **params)
assert local[1] > 0
clear.use(1)
for far in (0, 1):
    params["LodClip"] = (100,400,far)
    lod = depth(0.5, 2)
    assert draw(p, (1,1), **params) == local
    empty = depth(far, 2)
    assert draw(p, (1,1), **params)[1] == 0
print(ctx.info["GL_RENDERER"], "cloud styles and biome fog OK")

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
              CameraPos=(0,80,0), SunDir=(0.7,0.5,0.4), DayFactor=1, CloudDensity=1,
              CloudCoverage=0.65, CloudHeight=272, CloudDepth=1.2, VolumetricEnabled=1,
              CloudLayers=3, CumulusParams=(1,1), StratusParams=(1,1), CirrusParams=(1,1), QualitySteps=8)
images = {}
for style in range(1, 6):
    params["CloudStyle"] = style

    def render(**changes):
        return draw(p, (320,180), **dict(params, **changes))

    data = render()
    assert 0 < sum(x > 0 for x in data[3::4]) < 320*180, style
    for name in ("CumulusParams", "StratusParams", "CirrusParams"):
        assert render(**{name: (0,0)}) != data, (style, name)
    assert render(CloudDensity=2) != data, style
    assert render(QualitySteps=32) != data, style
    assert len({render(CloudLayers=i) for i in range(1,7)}) == 6
    assert not any(render(CumulusParams=(0,0), StratusParams=(0,0), CirrusParams=(0,0)))
    images[style] = data
assert images[4] != images[5]

# At maximum density, upper decks must still appear through gaps in the lower deck.
for style in (1, 4, 5):
    params.update(CloudStyle=style, CloudDensity=2, CloudCoverage=0.55, CloudLayers=6,
                  CumulusParams=(1,2), StratusParams=(1,2), CirrusParams=(1,2), QualitySteps=16)
    low = render(StratusParams=(0,0), CirrusParams=(0,0))[3::4]
    middle = render(CirrusParams=(0,0))[3::4]
    full = render()[3::4]
    assert any(a == 0 and b > 0 for a, b in zip(low, middle)), style
    assert any(a == 0 and b > 0 for a, b in zip(middle, full)), style
    assert render(CloudDensity=1)[3::4] != full
    assert render(QualitySteps=6) != render(QualitySteps=32)

# Isolate each altitude. Moving the sampling field must equal displacing the
# camera horizontally by the layer's own speed, without a change in shape.
bands = ("CumulusParams", "StratusParams", "CirrusParams")
params.update(CloudLayers=3, CloudCoverage=0.65, CloudDensity=1, QualitySteps=16)
for style in (4, 5):
    params["CloudStyle"] = style
    for i, name in enumerate(bands):
        settings = {key: (int(key == name), 1) for key in bands}
        dx = 28 / (1 + 0.8 * i)
        shifted = render(CloudDrift=(28, 0), **settings)
        expected = render(CloudDrift=(0, 0), CameraPos=(dx, 80, 0), **settings)
        assert shifted == expected and any(shifted), (style, name)

# A fully occupied slab has no internal wall. Sample the underside every
# quarter block across eight columns. A cell transition must not cause a seam.
source = (root / "clouds_gpu.fsh").read_text(encoding="utf8")
source = source.replace("return fbm2(cell * 0.11 + vec2(3.7, 1.9)) >= 1.0 - coverage * 0.72;", "return true;")
slab = ctx.program(vertex_shader=vs, fragment_shader=source)
for style in (4, 5):
    params.update(CloudStyle=style, CloudLayers=1, SunDir=(0.8,0.6,0),
                  InvViewProj=(0.375,0,0,0, 0,0,0.1,0, 0,1,0,0, 0,0,0,1))
    strip = draw(slab, (576,1), **params)[0::4]
    jump = max(abs(a-b) for a,b in zip(strip,strip[1:]))
    print("Style", style, "largest adjacent red-channel step", jump)
    assert min(strip) > 0 and jump <= 2

# Both depth paths should fog the same point 160 blocks in front of the camera.
p = program("biome_fog_gpu.fsh")
scene = depth(0, 0)
params = dict(InvViewProj=(1,0,0,0, 0,1,0,0, 0,0,0,0, 0,0,-160,1),
              Forward=(0,0,-1), DepthSampler=1, LodDepth=2, HasLod=1, SunDir=(0,1,0),
              FogColor=(1,1,1), HorizonColor=(1,1,1), FogDensity=1)
near = depth(0.5, 1)
for density in (0.75, 0.75 * 1.25):
    params.update(FogDensity=density, MissingLodRange=0, HasLod=1)
    near.use(1)
    local = draw(p, (1,1), **params)
    assert local[1] > 0
    clear.use(1)
    for far in (0, 1):
        params["LodClip"] = (40,400,far)
        # Asymmetric depth catches accidental forward/reverse swaps.
        lod = depth(abs(far - 1/6), 2)
        assert draw(p, (1,1), **params) == local
        empty = depth(far, 2)
        assert draw(p, (1,1), **params)[1] == 0
    near.use(1)
    params.update(HasLod=0, MissingLodRange=128)
    assert draw(p, (1,1), **params)[1] == 0
print(ctx.info["GL_RENDERER"], "cloud styles and biome fog OK")

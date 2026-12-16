"""Standalone OpenGL 4.3 RGB propagation checks. Run with Python and moderngl."""
from pathlib import Path
from statistics import median
import moderngl as gl

ctx = gl.create_standalone_context(require=430)
root = Path(__file__).resolve().parents[1] / "src/main/resources/assets/livinghorizons_lux/shaders/core"
program = ctx.compute_shader((root / "light_volume.csh").read_text())
atlas, scratch = [ctx.texture((768, 576), 4) for _ in range(2)]
program["InputAtlas"] = 0


def index(x, y, z):
    return 4 * ((y // 8 * 96 + z) * 768 + y % 8 * 96 + x)


def set_cell(data, x, y, z, color):
    i = index(x, y, z)
    data[i:i+3] = bytes(color)


def run(data):
    atlas.write(data)
    src, dst = atlas, scratch
    for step in range(14):
        src.use(0)
        dst.bind_to_image(0, read=False, write=True)
        program["FinalStep"] = int(step == 13)
        program.run(48, 36, 1)
        ctx.memory_barrier()
        src, dst = dst, src
    assert src is atlas


def rgb(x, y, z):
    i = index(x, y, z)
    return tuple(result[i:i+3])


empty = bytearray([240, 240, 240, 255]) * (96 * 96 * 48)
data = empty.copy()
set_cell(data, 40, 7, 40, (15, 8, 4))
set_cell(data, 95, 2, 50, (15, 0, 0))
for y in range(48):
    for z in range(96):
        set_cell(data, 44, y, z, (0, 0, 0))
        set_cell(data, 38, y, z, (0, 240, 240))
run(data)
result = atlas.read()
assert rgb(40, 7, 40) == (255, 136, 68)
assert rgb(40, 8, 40) == (238, 119, 51)
assert rgb(40, 21, 40) == (17, 0, 0)
assert rgb(40, 22, 40) == (0, 0, 0)
assert rgb(45, 7, 40) == (0, 0, 0)
assert rgb(37, 7, 40) == (0, 85, 17)
assert rgb(0, 3, 50) == (0, 0, 0)
run(empty)
result = atlas.read()
assert not any(result[0::4]) and not any(result[1::4]) and not any(result[2::4])
print(ctx.info["GL_RENDERER"], "RGB propagation checks passed")
for i in range(20):
    run(data)
ctx.finish()
samples = []
for i in range(101):
    query = ctx.query(time=True)
    with query:
        run(data)
    samples.append(query.elapsed / 1e6)
print("Upload + 14 steps, GPU ms per update: median %.3f, p95 %.3f" %
      (median(samples), sorted(samples)[95]))

# Compile the actual terrain GLSL from the Embeddium patch and render a stone face.
import json
import re

patch = (root.parents[4] / "java/dev/lhlux/shader/EmbeddiumShaderPatcher.java").read_text(encoding="utf8")
section = patch[patch.index('+ "vec4 lhlux_vol_slice'):].split('";', 1)[0] + '"'
functions = "".join(json.loads(x) for x in re.findall(r'"[^"]*"', section))
vs = """#version 430
out vec3 v_LhLuxWorldRelPos;
uniform float cameraDistance;
void main() {
    vec2 xy = vec2(gl_VertexID == 1 ? 3 : -1, gl_VertexID == 2 ? 3 : -1);
    v_LhLuxWorldRelPos = vec3(xy, -cameraDistance);
    gl_Position = vec4(xy,0,1);
}
"""
fs = """#version 430
in vec3 v_LhLuxWorldRelPos;
uniform sampler2D u_LhLuxLightVolA, u_LhLuxLightVolB;
uniform vec3 u_LhLuxVolOffsetA, u_LhLuxVolOffsetB;
uniform vec4 u_LhLuxVolParams, u_LhLuxHeldCol, u_LhLuxHeldPos;
uniform int u_LhLuxShadowPass;
uniform float v_LhLuxSkyLight;
uniform vec3 texel, vertexLight;
out vec4 color;
""" + functions + """
void main() { color = vec4(lhlux_apply_colored_light(texel * vertexLight, texel), 1); }
"""
terrain = ctx.program(vertex_shader=vs, fragment_shader=fs)
target = ctx.simple_framebuffer((5, 5))
target.use()
vao = ctx.vertex_array(terrain, [])
terrain["u_LhLuxVolParams"].value = (0, 1, 0.25, 1)
terrain["u_LhLuxVolOffsetA"].value = (40.5, 7.5, 40.98)


def shade():
    atlas.use(0)
    vao.render(vertices=3)
    return tuple(target.read(viewport=(2, 2, 1, 1)))


run(empty)
terrain["cameraDistance"].value = 1
terrain["texel"].value = (1, 1, 1)
terrain["vertexLight"].value = (0.35,) * 3
neutral = shade()
assert neutral[0] == neutral[1] == neutral[2]
run(data)
red = shade()
assert red[0] > red[1] > red[2]
for distance in (4, 8, 16, 24, 32):
    terrain["cameraDistance"].value = distance
    terrain["u_LhLuxVolOffsetA"].value = (40.5, 7.5, 39.98 + distance)
    assert shade() == red, distance
terrain["cameraDistance"].value = 1
terrain["u_LhLuxVolOffsetA"].value = (40.5, 7.5, 40.98)
run(empty)
assert shade() == neutral
terrain["u_LhLuxHeldCol"].value = (0, 0.5, 1, 1)
terrain["u_LhLuxHeldPos"].value = (0, 0, 0, 10)
blue = shade()
assert blue[2] > blue[1] > blue[0]
print("Terrain RGB: neutral", neutral, "placed", red, "held", blue)

# Ordinary torch at the pack's radius and saturation, facing the centre of a flat quad.
terrain["u_LhLuxVolParams"].value = (0, 0.85, 0.247, 1)
terrain["u_LhLuxHeldCol"].value = (1, 11/15, 5/15, 0.45 + 0.55 * 14/15)
terrain["u_LhLuxHeldPos"].value = (0, 0, 0, 11.4 * 1.094)
terrain["cameraDistance"].value = 0.5
for light in (0.08, 0.95):
    terrain["vertexLight"].value = (light,) * 3
    pixels = []
    for gray in (0, 0.2, 0.5, 0.8, 0.95):
        terrain["texel"].value = (gray,) * 3
        pixels.append(shade())
    print("Torch", light, pixels)
    assert pixels[0] == (0, 0, 0)
    assert pixels[-1][0] < 255 and pixels[-1][0] - pixels[-2][0] >= 30
    assert all(a[0] < b[0] for a, b in zip(pixels, pixels[1:]))
    if light < 0.1:
        assert pixels[2][0] > pixels[2][1] > pixels[2][2]
        assert pixels[2][0] > 90
terrain["vertexLight"].value = (0.08,) * 3
terrain["texel"].value = (0.6,) * 3
reds = []
for distance in (0.5, 3, 6, 9, 13):
    terrain["cameraDistance"].value = distance
    reds.append(shade()[0])
assert all(a > b for a, b in zip(reds, reds[1:])), reds
assert reds[-1] == round(255 * 0.08 * 0.6)
print("Torch distance ramp", reds)

package dev.lhlux.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DhAtmosphereShaderPatchTest {
    private static final String FIXTURE = """
        uniform sampler2D DepthSampler;
        void main() {
            vec3 dir = pos / dist;
            if (!sky) { localLights(); }
            if (mist > 0.001) { float t = sky ? far : max(dist - 3.0, 0.0); }
            if (fogDensity > 0.0002) { float t = sky ? far * 0.25 : dist; }
            if (!sky && aerial > 0.001) {
                float above = dot(pos, upDir) + camHeight;
                vec3 through = exp(-beta * dist);
            }
        }
        """;

    @Test void masksOnlyDuplicateMistWhenNativeDhDepthCoversThePixel() {
        String patched = DhAtmosphereShaderPatch.apply(FIXTURE);
        assertTrue(patched.contains("sky && luxDhHasGeometry"));
        assertTrue(patched.contains("d != LuxDhFarDepth"));
        assertTrue(patched.contains("if ((!sky || luxLod) && aerial"));
        assertTrue(patched.contains("dot(dir * airDist, upDir)"));
        assertTrue(patched.contains("exp(-beta * airDist)"));
        assertTrue(patched.contains("if (!luxNativeFogOnLod && mist > 0.001)"));
        assertTrue(patched.contains("if (!sky) { localLights(); }"));
        assertTrue(patched.contains("if (!luxNativeFogOnLod && fogDensity > 0.0002)"));
        assertTrue(patched.contains("LuxDhEnabled == 0"));
        assertEquals(patched, DhAtmosphereShaderPatch.apply(patched));
    }

    @Test void rejectsUnknownOrAmbiguousShaderLayouts() {
        String missing = FIXTURE.replace("if (fogDensity > 0.0002) {", "{");
        assertEquals(missing, DhAtmosphereShaderPatch.apply(missing));
        String duplicate = FIXTURE + "\nvec3 dir = pos / dist;\n";
        assertEquals(duplicate, DhAtmosphereShaderPatch.apply(duplicate));
        assertNull(DhAtmosphereShaderPatch.apply(null));
    }
}

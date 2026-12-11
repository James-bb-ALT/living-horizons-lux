package dev.lhlux.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DhAtmosphereShaderPatchTest {
    private static final String FIXTURE = """
        uniform sampler2D DepthSampler;
        void main() {
            vec3 dir = pos / dist;
            if (!sky) { localLights(); }
            { float t = sky ? far : max(dist - 3.0, 0.0); }
            { float t = sky ? far * 0.25 : dist; }
            if (!sky && aerial > 0.001) {
                float above = dot(pos, upDir) + camHeight;
                vec3 through = exp(-beta * dist);
            }
        }
        """;

    @Test void routesOnlyAtmosphericTermsThroughDhDepth() {
        String patched = DhAtmosphereShaderPatch.apply(FIXTURE);
        assertTrue(patched.contains("sky && luxReconstructLod"));
        assertTrue(patched.contains("d == LuxDhFarDepth"));
        assertTrue(patched.contains("if (!luxSky && aerial"));
        assertTrue(patched.contains("max(luxAirDist - 3.0, 0.0)"));
        assertTrue(patched.contains("if (!sky) { localLights(); }"));
        assertEquals(patched, DhAtmosphereShaderPatch.apply(patched));
    }

    @Test void rejectsUnknownOrAmbiguousShaderLayouts() {
        String missing = FIXTURE.replace("vec3 through = exp(-beta * dist);", "");
        assertEquals(missing, DhAtmosphereShaderPatch.apply(missing));
        String duplicate = FIXTURE + "\nvec3 dir = pos / dist;\n";
        assertEquals(duplicate, DhAtmosphereShaderPatch.apply(duplicate));
        assertNull(DhAtmosphereShaderPatch.apply(null));
    }
}

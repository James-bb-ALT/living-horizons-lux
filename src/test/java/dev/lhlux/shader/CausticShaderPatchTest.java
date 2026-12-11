package dev.lhlux.shader;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CausticShaderPatchTest {
    private static final String STEP = "float t = time * 0.35 * (1.0 - 3.5 / float(n + 1));";
    private static final String INTENSITY = "return v > 0.6 ? 1.0 : v > 0.35 ? 0.5 : 0.0;";

    @Test
    void patchesTimeAndSoftensThresholdsExactlyOnce() {
        String source = STEP + "\n" + INTENSITY;
        String patched = CausticShaderPatch.apply(source);
        assertTrue(patched.contains("6.2831853 / 1024.0"));
        assertTrue(patched.contains("smoothstep"));
        assertEquals(patched, CausticShaderPatch.apply(patched));
    }

    @Test
    void leavesUnknownOrAmbiguousLayoutsUntouched() {
        assertEquals(STEP, CausticShaderPatch.apply(STEP));
        String ambiguous = STEP + STEP + INTENSITY;
        assertEquals(ambiguous, CausticShaderPatch.apply(ambiguous));
    }
}

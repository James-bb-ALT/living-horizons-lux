package dev.lhlux.post;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import static org.junit.jupiter.api.Assertions.*;

class UpscalerJitterTest {
    @Test
    void haltonJitterProduces8DistinctSubPixelSamplesWithinHalfTexel() {
        float[] ndc = new float[2];
        float[] uv = new float[2];
        Set<String> seen = new HashSet<>();
        int lowW = 1280;
        int lowH = 720;

        for (int i = 0; i < 8; i++) {
            SpatialResolutionScaler.computeJitterOffset(i, lowW, lowH, ndc, uv);
            float pxX = uv[0] * lowW;
            float pxY = uv[1] * lowH;
            assertTrue(pxX >= -0.5f && pxX <= 0.5f);
            assertTrue(pxY >= -0.5f && pxY <= 0.5f);
            assertEquals(uv[0] * 2.0f, ndc[0], 1e-6f);
            assertEquals(uv[1] * 2.0f, ndc[1], 1e-6f);
            seen.add(String.format("%.4f,%.4f", pxX, pxY));
        }
        assertEquals(8, seen.size());
    }
    @Test
    void shaderSamplingOffsetMatchesProjectionForPerspectiveAndOrthographicMatrices() {
        float jitterX = 0.00031f;
        float jitterY = -0.00078f;
        Matrix4f[] matrices = {
                new Matrix4f().perspective(1.0f, 16.0f / 9.0f, 0.05f, 512.0f),
                new Matrix4f().ortho(-3, 3, -2, 2, 0.05f, 512.0f)
        };
        for (Matrix4f projection : matrices) {
            Matrix4f jittered = new Matrix4f(projection);
            SpatialResolutionScaler.jitterProjection(jittered, jitterX, jitterY);
            for (float z : new float[]{-0.1f, -3, -150}) {
                Vector4f point = new Vector4f(0.2f, 0.6f, z, 1.0f);
                Vector4f before = projection.transform(new Vector4f(point));
                Vector4f after = jittered.transform(new Vector4f(point));
                assertEquals(jitterX, after.x / after.w - before.x / before.w, 2e-6f);
                assertEquals(jitterY, after.y / after.w - before.y / before.w, 2e-6f);
                assertEquals(before.z, after.z);
                assertEquals(before.w, after.w);
            }
        }
    }
}

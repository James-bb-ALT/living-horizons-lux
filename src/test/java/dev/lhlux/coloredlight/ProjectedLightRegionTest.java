package dev.lhlux.coloredlight;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProjectedLightRegionTest {
    @Test
    void distantVisibleSphereOnlyCoversPartOfTheTarget() {
        int w = 1920, h = 1080;
        ProjectedLightRegion region = new ProjectedLightRegion();
        Matrix4f projection = new Matrix4f().perspective(1.0f, w / (float) h, 0.05f, 400.0f);
        region.project(projection, new float[]{3, -2, -24, 3}, 1, w, h);
        assertFalse(region.isEmpty());
        assertTrue((long) region.width() * region.height() < (long) w * h / 8);
        // Sample the sphere surface and require every visible projected point inside the bounds.
        for (int i = 0; i <= 180; i += 3) {
            double t = Math.PI * i / 180.0;
            for (int j = 0; j < 360; j += 3) {
                double p = Math.PI * j / 180.0;
                Vector4f v = projection.transform(new Vector4f(
                        3 + (float) (3 * Math.sin(t) * Math.cos(p)),
                        -2 + (float) (3 * Math.sin(t) * Math.sin(p)),
                        -24 + (float) (3 * Math.cos(t)), 1));
                float px = (v.x / v.w + 1) * w / 2;
                float py = (v.y / v.w + 1) * h / 2;
                assertTrue(px >= region.minX() && px < region.maxX());
                assertTrue(py >= region.minY() && py < region.maxY());
            }
        }
    }

    @Test
    void offscreenAndBehindCameraVolumesAreSkippedButNearEyeFallsBackToFullTarget() {
        Matrix4f projection = new Matrix4f().perspective(1.0f, 1.0f, 0.05f, 200.0f);
        ProjectedLightRegion region = new ProjectedLightRegion();
        region.project(projection, new float[]{100, 0, -12, 1, 0, 0, 12, 1}, 2, 100, 100);
        assertTrue(region.isEmpty());
        region.project(projection, new float[]{0, 0, -1, 2}, 1, 100, 100);
        assertEquals(100, region.width());
        assertEquals(100, region.height());
    }
}

package dev.lhlux.coloredlight;

import org.joml.Matrix4fc;

/** Conservative screen bounds for a union of camera-relative light spheres. */
final class ProjectedLightRegion {
    private int minX, minY, maxX, maxY;

    void project(Matrix4fc viewProjection, float[] lights, int count, int width, int height) {
        minX = width;
        minY = height;
        maxX = maxY = 0;
        for (int i = 0; i < count; i++) {
            int k = i * 4;
            float x = lights[k], y = lights[k + 1], z = lights[k + 2], r = lights[k + 3];
            float loX = Float.POSITIVE_INFINITY, loY = Float.POSITIVE_INFINITY;
            float hiX = Float.NEGATIVE_INFINITY, hiY = Float.NEGATIVE_INFINITY;
            int positive = 0;
            boolean nearEyePlane = false;
            // A perspective divide maps a positive-w box into the convex hull of its
            // projected vertices. The enclosing cube is conservative for the light sphere.
            for (int corner = 0; corner < 8; corner++) {
                float px = x + ((corner & 1) == 0 ? -r : r);
                float py = y + ((corner & 2) == 0 ? -r : r);
                float pz = z + ((corner & 4) == 0 ? -r : r);
                float w = viewProjection.m03() * px + viewProjection.m13() * py
                        + viewProjection.m23() * pz + viewProjection.m33();
                if (!Float.isFinite(w)) {
                    full(width, height);
                    return;
                }
                if (w <= 0.0f) {
                    continue;
                }
                positive++;
                if (w < 1.0e-4f) {
                    nearEyePlane = true;
                    continue;
                }
                float sx = (viewProjection.m00() * px + viewProjection.m10() * py
                        + viewProjection.m20() * pz + viewProjection.m30()) / w;
                float sy = (viewProjection.m01() * px + viewProjection.m11() * py
                        + viewProjection.m21() * pz + viewProjection.m31()) / w;
                if (!Float.isFinite(sx) || !Float.isFinite(sy)) {
                    full(width, height);
                    return;
                }
                loX = Math.min(loX, sx);
                loY = Math.min(loY, sy);
                hiX = Math.max(hiX, sx);
                hiY = Math.max(hiY, sy);
            }
            if (positive == 0) {
                continue;
            }
            if (positive != 8 || nearEyePlane) {
                // A light volume crossing the eye plane can contribute anywhere on-screen.
                full(width, height);
                return;
            }
            if (loX > 1.0f || loY > 1.0f || hiX < -1.0f || hiY < -1.0f) {
                continue;
            }
            minX = Math.min(minX, lower(loX, width));
            minY = Math.min(minY, lower(loY, height));
            maxX = Math.max(maxX, upper(hiX, width));
            maxY = Math.max(maxY, upper(hiY, height));
        }
    }

    private void full(int width, int height) {
        minX = minY = 0;
        maxX = width;
        maxY = height;
    }

    // Pad raster quantization and the fallback fragment shader's derivative quad.
    private static int lower(float ndc, int size) {
        return Math.max(0, (int) Math.floor((Math.max(-1.0f, ndc) * 0.5 + 0.5) * size) - 2);
    }

    private static int upper(float ndc, int size) {
        return Math.min(size, (int) Math.ceil((Math.min(1.0f, ndc) * 0.5 + 0.5) * size) + 2);
    }

    int minX() { return minX; }
    int minY() { return minY; }
    int maxX() { return maxX; }
    int maxY() { return maxY; }
    int width() { return Math.max(0, maxX - minX); }
    int height() { return Math.max(0, maxY - minY); }
    boolean isEmpty() { return width() == 0 || height() == 0; }
}

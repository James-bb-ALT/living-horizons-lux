package dev.lhlux.cloud;

/** Pure world-space cloud field; CPU meshing samples it at the selected quality. */
final class CloudShape {
    static final int TILE = 12;
    static final int STEP_Y = 4;
    static final int MAX_STEPS = 10;

    enum Style {
        CUMULUS(0.0039, 1.0, .67, 10, 0xFFF1DF, 0x8798BE),
        STRATUS(0.0030, 1.65, .36, 4, 0xECF2FF, 0x748293),
        TOWERING(0.0048, .78, .53, 10, 0xFFF3EA, 0x6A7391);

        final double frequency, stretch, detail;
        final int height;
        final int daylight, shade;

        Style(double frequency, double stretch, double detail, int height, int daylight, int shade) {
            this.frequency = frequency;
            this.stretch = stretch;
            this.detail = detail;
            this.height = height;
            this.daylight = daylight;
            this.shade = shade;
        }
    }

    enum Quality {
        LOW(16, 320), BALANCED(12, 500), HIGH(8, 720);
        final int cell, radius;

        Quality(int cell, int radius) {
            this.cell = cell;
            this.radius = radius;
        }
    }

    record Column(int base, int top) {
        boolean contains(int y) {
            return y >= base && y < top;
        }
    }

    static Column sample(Style style, int layer, double wx, double wz, float coverage) {
        int seed = 304832 + layer * 68701;
        double x = wx * style.frequency / style.stretch;
        double z = wz * style.frequency;
        double coarse = noise(x, z, seed);
        double middle = noise(x * 2.6 + 1.7, z * 2.6 + .4, seed + 412);
        double edge = noise(x * 5.8 - .4, z * 5.8 + 2.17, seed + 1329);
        double density = (coarse * .74 + middle * .26) * (1 - .27 * style.detail)
                + edge * (.27 * style.detail);
        // Altitude families cover less sky but use the very same style and lighting.
        double threshold = .67 - .31 * coverage + layer * .045;
        if (density <= threshold) return new Column(0, 0);
        double core = Math.min(1, (density - threshold) / .34);
        int height = 1 + (int) ((style.height - 1) * Math.pow(core, .72));
        int base = style == Style.STRATUS ? 0 : Math.max(0, (int) ((1 - core) * 1.8) - 1);
        return new Column(base, Math.min(MAX_STEPS, base + height));
    }

    /** A chunk-distance budget measures X/Z, regardless of the strata's height. */
    static float horizontalTileDistanceSquared(float x, float z, int width) {
        float dx = Math.max(x, Math.max(0, -x - width));
        float dz = Math.max(z, Math.max(0, -z - width));
        return dx * dx + dz * dz;
    }

    private static double noise(double x, double z, int seed) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double u = smooth(x - ix), v = smooth(z - iz);
        return lerp(v, lerp(u, hash(ix, iz, seed), hash(ix + 1, iz, seed)),
                lerp(u, hash(ix, iz + 1, seed), hash(ix + 1, iz + 1, seed)));
    }

    private static double hash(int x, int z, int seed) {
        int v = seed ^ (x * 0x9E3779B9) ^ (z * 0x85EBCA77);
        v ^= v >>> 16;
        v *= 0x7FEB352D;
        v ^= v >>> 15;
        v *= 0x846CA68B;
        return ((v ^ (v >>> 16)) >>> 8) * 0x1.0p-24;
    }

    private static double smooth(double x) { return x * x * (3 - 2 * x); }
    private static double lerp(double t, double a, double b) { return a + t * (b - a); }

    private CloudShape() {}
}

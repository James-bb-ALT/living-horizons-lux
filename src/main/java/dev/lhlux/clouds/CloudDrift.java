package dev.lhlux.clouds;

/** Integrate only new game ticks. Changing wind or speed never rotates the previous displacement. */
final class CloudDrift {
    private double lastTick = Double.NaN;
    private double x, z;

    void advance(double tick, float windX, float windZ, float speed) {
        double elapsed = tick - lastTick;
        lastTick = tick;
        // Ignore world changes and long gaps when the pass wasn't rendering.
        if (!(elapsed > 0 && elapsed <= 20)) return;
        double distance = elapsed * (0.28 / 20.0) * speed;
        x += windX * distance;
        z += windZ * distance;
    }

    float x() { return (float) x; }
    float z() { return (float) z; }
}

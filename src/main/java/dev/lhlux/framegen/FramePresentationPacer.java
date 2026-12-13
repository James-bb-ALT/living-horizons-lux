package dev.lhlux.framegen;

/** Pure, bounded two-swap policy; a generated frame is expendable, a real frame never is. */
final class FramePresentationPacer {
    static final long SAFETY = 1_500_000L;
    static final long MAX_GPU_WAIT = 800_000L;
    static final int MIN_REFRESH = 90;
    private static final int WARMUP = 3;
    private static final long UNOBSERVED = Long.MIN_VALUE;
    private long lastReal = UNOBSERVED;
    private long generated = UNOBSERVED;
    private long period;
    private int stable;
    private int cooldown;

    void setRefresh(int hz) {
        long next = hz >= MIN_REFRESH ? 1_000_000_000L / hz : 0;
        if (next != period) {
            period = next;
            reset();
        }
    }

    void reset() {
        lastReal = generated = UNOBSERVED;
        stable = 0;
        cooldown = 0;
    }

    long budget(long now) {
        if (period == 0 || cooldown > 0 || stable < WARMUP || lastReal == UNOBSERVED) return 0;
        long elapsed = now - lastReal;
        if (elapsed < 0 || elapsed >= period - SAFETY) return 0;
        return period - SAFETY - elapsed;
    }

    void generated(long now) { generated = now; }

    void rejected() { cooldown = 12; }

    boolean isCoolingDown() { return cooldown > 0; }

    void real(long now) {
        if (cooldown > 0) cooldown--;
        if (period != 0 && lastReal != UNOBSERVED) {
            long start = generated == UNOBSERVED ? lastReal : generated;
            long interval = now - start;
            boolean stableReal = interval >= period * 3 / 4 && interval <= period * 5 / 4;
            boolean stableGenerated = generated == UNOBSERVED ||
                    (generated - lastReal >= period * 3 / 4 && generated - lastReal <= period * 5 / 4);
            stable = stableReal && stableGenerated ? Math.min(stable + 1, WARMUP) : 0;
        }
        lastReal = now;
        generated = UNOBSERVED;
    }
}

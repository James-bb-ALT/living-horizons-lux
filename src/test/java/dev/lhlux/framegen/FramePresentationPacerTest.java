package dev.lhlux.framegen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FramePresentationPacerTest {
    private static final long REFRESH_NS = 1_000_000_000L / 120;
    private static final long BASE = -1_000_000_000L;

    @Test
    void requiresThreeStableRealIntervalsAndSpareTimeBeforeNextRefresh() {
        FramePresentationPacer p = new FramePresentationPacer();
        p.setRefresh(120);
        p.real(BASE);
        p.real(BASE + REFRESH_NS);
        p.real(BASE + 2 * REFRESH_NS);
        assertEquals(0, p.budget(BASE + 2 * REFRESH_NS + 100_000));
        long last = BASE + 3 * REFRESH_NS;
        p.real(last);
        assertTrue(p.budget(last + 2_000_000) > 0);
        assertEquals(0, p.budget(last + REFRESH_NS - FramePresentationPacer.SAFETY));
        assertEquals(0, p.budget(last - 1));
    }

    @Test
    void stableGeneratedSwapDoesNotBreakRealCadence() {
        FramePresentationPacer p = warmed();
        p.generated(BASE + 4 * REFRESH_NS);
        p.real(BASE + 5 * REFRESH_NS);
        assertTrue(p.budget(BASE + 5 * REFRESH_NS + 1_000_000) > 0);
    }

    @Test
    void burstAndStallSuspendExtraPresentation() {
        FramePresentationPacer p = warmed();
        p.generated(BASE + 3 * REFRESH_NS + 100_000);
        p.real(BASE + 4 * REFRESH_NS);
        assertEquals(0, p.budget(BASE + 4 * REFRESH_NS + 1_000_000));
        p = warmed();
        p.real(BASE + 8 * REFRESH_NS);
        assertEquals(0, p.budget(BASE + 8 * REFRESH_NS + 1_000_000));
    }

    @Test
    void gpuMissTriggersBackoffWhileRealFramesContinue() {
        FramePresentationPacer p = warmed();
        p.rejected();
        for (int n = 4; n < 15; n++) {
            p.real(BASE + n * REFRESH_NS);
            assertEquals(0, p.budget(BASE + n * REFRESH_NS + 1_000_000));
        }
        p.real(BASE + 15 * REFRESH_NS);
        assertTrue(p.budget(BASE + 15 * REFRESH_NS + 1_000_000) > 0);
    }

    @Test
    void modeCycleNeverEnablesLegacyValuesAndRefreshChangesResetCadence() {
        assertSame(FrameGenMode.OPTICAL_FLOW_2X, FrameGenMode.OFF.next());
        assertSame(FrameGenMode.DEPTH_CAMERA_2X, FrameGenMode.OPTICAL_FLOW_2X.next());
        assertSame(FrameGenMode.OFF, FrameGenMode.DEPTH_CAMERA_2X.next());
        assertFalse(FrameGenMode.valueOf("INTERPOLATED_2X").isEnabled());
        FramePresentationPacer p = warmed();
        p.setRefresh(60);
        p.real(BASE + 4 * REFRESH_NS);
        assertEquals(0, p.budget(BASE + 4 * REFRESH_NS + 1_000_000));
        p.setRefresh(144);
        assertEquals(0, p.budget(BASE + 4 * REFRESH_NS + 1_000_000));
    }

    private static FramePresentationPacer warmed() {
        FramePresentationPacer result = new FramePresentationPacer();
        result.setRefresh(120);
        for (int n = 0; n <= 3; n++) result.real(BASE + n * REFRESH_NS);
        return result;
    }
}

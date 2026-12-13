package dev.lhlux.clouds;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CloudDriftTest {
    @Test void directionAndSpeedOnlyAffectFutureMotion() {
        CloudDrift d = new CloudDrift();
        d.advance(199990, 1, 0, 1);
        d.advance(200010, 1, 0, 1);
        d.advance(200030, 0, 1, 1);
        d.advance(200050, 1, 0, 0);
        d.advance(200050, 1, 0, 3);
        assertEquals(.28f, d.x(), 1e-6f);
        assertEquals(.28f, d.z(), 1e-6f);
    }

    @Test void stableAtHighWorldAgeAndDifferentFrameRates() {
        for (int fps : new int[]{20, 60, 144}) {
            CloudDrift d = new CloudDrift();
            for (int i = 0; i <= fps * 10; i++)
                d.advance(1e9 + i * 20.0 / fps, 1, 0, 1);
            assertEquals(2.8f, d.x(), 1e-5f);
        }
    }
}

package dev.lhlux.coloredlight;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ColoredLightReopeningTest {
    @Test
    void openingUnlitBlockRelightsItFromItsExistingNeighbor() {
        ColoredLightStorage storage = new ColoredLightStorage();
        ColoredLightPropagator propagator = new ColoredLightPropagator();
        int cyan = Rgb4Color.pack(4, 13, 15);
        boolean[] open = {false};
        ColoredLightPropagator.BlockQuery tunnel = new ColoredLightPropagator.BlockQuery() {
            @Override public boolean isOpaque(int x, int y, int z) {
                return y != 0 || z != 0 || x < 0 || x > 2 || (x == 1 && !open[0]);
            }
            @Override public int getEmissionRgb4(int x, int y, int z) {
                return x == 0 && y == 0 && z == 0 ? cyan : 0;
            }
            @Override public int getFilterRgb4(int x, int y, int z) { return Rgb4Color.pack(15, 15, 15); }
            @Override public int minY() { return 0; }
            @Override public int maxY() { return 1; }
        };

        storage.setLight(0, 0, 0, cyan);
        propagator.enqueueIncrease(0, 0, 0, cyan);
        propagator.propagate(storage, tunnel, 100, (x, y, z) -> {});
        assertEquals(0, storage.getLight(1, 0, 0));

        open[0] = true;
        propagator.reseedFromNeighbors(storage, 1, 0, 0);
        propagator.propagate(storage, tunnel, 100, (x, y, z) -> {});
        assertEquals(14, Rgb4Color.blue(storage.getLight(1, 0, 0)));
        assertEquals(13, Rgb4Color.blue(storage.getLight(2, 0, 0)));
    }
}

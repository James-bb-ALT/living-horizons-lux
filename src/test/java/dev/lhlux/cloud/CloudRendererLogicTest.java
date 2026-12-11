package dev.lhlux.cloud;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class CloudRendererLogicTest {
    @Test void yieldsWheneverAnotherProviderMayOwnThePass() {
        assertEquals(CloudOwnership.Status.STOCK, state(false, false, true, false, true, true, true, false));
        assertEquals(CloudOwnership.Status.EXTERNAL, state(true, true, true, true, true, true, true, false));
        assertEquals(CloudOwnership.Status.DH_UNAVAILABLE, state(true, false, true, false, false, false, true, false));
        assertEquals(CloudOwnership.Status.DH_CLOUDS, state(true, false, true, true, true, false, true, false));
        assertEquals(CloudOwnership.Status.DH_OVERRIDE, state(true, false, true, true, false, true, true, false));
        assertEquals(CloudOwnership.Status.NO_SLOT, state(true, false, false, true, false, true, false, false));
        assertEquals(CloudOwnership.Status.FABULOUS, state(true, false, false, true, false, false, true, true));
        assertEquals(CloudOwnership.Status.READY, state(true, false, true, true, false, false, true, false));
    }

    @Test void stylesActuallyDifferAndCoverageIsMonotonicForAllLayers() {
        var styles = new HashSet<List<Integer>>();
        for (var style : CloudShape.Style.values()) {
            for (int layer = 0; layer < 3; layer++) {
                int holes = 0, clouds = 0;
                List<Integer> signature = new ArrayList<>();
                for (int x = -300; x < 300; x += 11) {
                    for (int z = -300; z < 300; z += 13) {
                        var low = CloudShape.sample(style, layer, x, z, .35f);
                        var high = CloudShape.sample(style, layer, x, z, .75f);
                        assertEquals(high, CloudShape.sample(style, layer, x, z, .75f));
                        assertTrue(high.top() >= low.top());
                        if (high.top() == high.base()) holes++;
                        else clouds++;
                        assertTrue(high.top() <= CloudShape.MAX_STEPS);
                        signature.add(high.top() - high.base());
                    }
                }
                assertTrue(holes > 0 && clouds > 0);
                assertTrue(styles.add(signature), "Style/layer has a duplicate shape");
            }
        }
    }

    @Test void horizontalRangeDoesNotDropHighLayersAtLowChunkDistance() {
        float radius = 8 * 16 * .82f;
        float distanceSquared = CloudShape.horizontalTileDistanceSquared(28, -24, 96);
        assertTrue(distanceSquared < radius * radius);
        // A ground-level camera would incorrectly reject the same tile if the
        // higher layer's altitude entered the radius/fog calculation.
        float upperLayerY = 212 + 55 - 64;
        assertTrue(distanceSquared + upperLayerY * upperLayerY > radius * radius);
        assertTrue(CloudShape.horizontalTileDistanceSquared(125, -24, 96) > radius * radius);
    }

    @Test void adjacentTilesDoNotEmitOverlappingInternalFaces() {
        for (int layer = 0; layer < 3; layer++) {
            final int index = layer;
            List<Integer> leftY = seam(index, -1, 0, CloudShape.TILE * 12);
            List<Integer> rightY = seam(index, 0, 0, 0);
            assertFalse(leftY.isEmpty() && rightY.isEmpty());
            var left = new HashSet<>(leftY);
            assertTrue(rightY.stream().noneMatch(left::contains), "Two faces occupy the same grid seam voxel");
        }
    }

    private static List<Integer> seam(int layer, int tx, int tz, int seamX) {
        List<Integer> found = new ArrayList<>();
        List<float[]> quad = new ArrayList<>(4);
        CloudMesh.emit(CloudShape.Style.CUMULUS, layer, tx, tz, 12, .8f, (x,y,z,light) -> {
            quad.add(new float[] {x,y,z,light});
            if (quad.size() != 4) return;
            if (quad.stream().allMatch(v -> v[0] == seamX)) {
                int lo = (int) quad.stream().mapToDouble(v -> v[1]).min().orElseThrow();
                int hi = (int) quad.stream().mapToDouble(v -> v[1]).max().orElseThrow();
                int zz = (int) quad.stream().mapToDouble(v -> v[2]).min().orElseThrow();
                for (int yv = lo; yv < hi; yv += CloudShape.STEP_Y) found.add(zz * 64 + yv);
            }
            quad.clear();
        });
        return found;
    }

    private static CloudOwnership.Status state(boolean enabled, boolean ext, boolean dh,
                                                boolean available, boolean clouds, boolean override,
                                                boolean slot, boolean fabulous) {
        return CloudOwnership.evaluate(enabled, ext, dh, available, clouds, override, slot, fabulous);
    }
}

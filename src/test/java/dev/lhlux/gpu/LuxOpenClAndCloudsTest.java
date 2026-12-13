package dev.lhlux.gpu;

import dev.lhlux.clouds.CloudStyle;
import dev.lhlux.config.LuxAddonConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LuxOpenClAndCloudsTest {

    @Test
    void openClCacheKeyIsDeterministicAndSensitiveToDriver() {
        String k1 = LuxOpenClRuntime.computeCacheKey("src", "-cl-mad-enable", "NVIDIA", "RTX 4070", "555.0");
        String k2 = LuxOpenClRuntime.computeCacheKey("src", "-cl-mad-enable", "NVIDIA", "RTX 4070", "555.0");
        String k3 = LuxOpenClRuntime.computeCacheKey("src", "-cl-mad-enable", "NVIDIA", "RTX 4070", "560.0");
        assertEquals(k1, k2);
        assertNotEquals(k1, k3);
    }

    @Test
    void cloudStyleCyclesIncludingBlockyVoxelAndRounded() {
        assertEquals(CloudStyle.CIRRUS_FLAT, CloudStyle.fromId("cirrus_flat"));
        assertEquals(CloudStyle.VOLUMETRIC_DEPTH, CloudStyle.fromId("volumetric_depth"));
        assertEquals(CloudStyle.BLOCKY_VOXEL, CloudStyle.fromId("blocky_voxel"));
        assertEquals(CloudStyle.BLOCKY_ROUNDED, CloudStyle.fromId("blocky_rounded"));
        assertEquals(CloudStyle.HYBRID, CloudStyle.fromId("unknown_style"));
        assertEquals(CloudStyle.BLOCKY_ROUNDED, CloudStyle.BLOCKY_VOXEL.next());
    }

    @Test
    void configSanitizesNewCloudAndLightRefreshBounds() {
        LuxAddonConfig cfg = new LuxAddonConfig();
        cfg.cloudLayers = 99;
        cfg.cloudResolutionScale = 0.05f;
        cfg.cloudQualitySteps = 99;
        cfg.cloudDensity = -5.0f;
        cfg.cloudDepth = 10.0f;
        cfg.cumulusDensity = 5.0f;
        cfg.stratusDensity = -1.0f;
        cfg.cirrusDensity = 9.0f;
        cfg.coloredLightRefreshInterval = 99;
        cfg.biomeFogDensity = 99.0f;
        cfg.astroStarBrightness = -1.0f;
        cfg.sanitize();

        assertEquals(6, cfg.cloudLayers);
        assertEquals(0.25f, cfg.cloudResolutionScale, 1e-4f);
        assertEquals(32, cfg.cloudQualitySteps);
        assertEquals(0.1f, cfg.cloudDensity, 1e-4f);
        assertEquals(3.0f, cfg.cloudDepth, 1e-4f);
        assertEquals(2.0f, cfg.cumulusDensity, 1e-4f);
        assertEquals(0.0f, cfg.stratusDensity, 1e-4f);
        assertEquals(2.0f, cfg.cirrusDensity, 1e-4f);
        assertEquals(8, cfg.coloredLightRefreshInterval);
        assertEquals(2.5f, cfg.biomeFogDensity, 1e-4f);
        assertEquals(0.2f, cfg.astroStarBrightness, 1e-4f);
    }
}

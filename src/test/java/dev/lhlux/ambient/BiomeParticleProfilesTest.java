package dev.lhlux.ambient;

import org.junit.jupiter.api.Test;

import static dev.lhlux.ambient.BiomeParticleProfiles.*;
import static org.junit.jupiter.api.Assertions.*;

class BiomeParticleProfilesTest {
    private Style pick(String path) {
        return choose(path, false, false, true, false, false, false, false, false, false, false, false);
    }

    @Test void recognizesRealModPackBiomesByHabitat() {
        assertEquals(Style.FLOWERS, pick("flower_fields"));
        assertEquals(Style.FLOWERS, pick("sakura_grove"));
        assertEquals(Style.WETLAND, pick("old_growth_bayou"));
        assertEquals(Style.WETLAND, pick("orchid_swamp"));
        assertEquals(Style.AUTUMN, pick("autumnal_maple_forest"));
        assertEquals(Style.VOLCANIC, pick("volcanic_crater"));
        assertEquals(Style.SNOW, pick("snowy_cherry_grove"));
        assertEquals(Style.DRY, pick("ancient_sands"));
    }

    @Test void separatesAirWaterAndCavesAndUsesTagsForUnknownPaths() {
        assertEquals(Style.LUSH_CAVE, choose("bioshroom_caves", true, false, false, false,
                false, false, false, false, false, false, false));
        assertEquals(Style.NONE, choose("plains", true, false, false, false,
                false, false, false, false, false, false, false));
        assertEquals(Style.WATER, choose("unknown", false, true, true, false,
                false, false, false, false, false, false, false));
        assertEquals(Style.FOREST, choose("unfamiliar_name", false, false, false, false,
                false, false, false, false, false, true, false));
    }

    @Test void particlesChangeWithBiomeTimeAndWater() {
        assertEquals(Effect.PINK_POLLEN, effect(Style.FLOWERS, false, false, true, .3f));
        assertNull(effect(Style.FIELD, true, false, false, .5f));
        assertEquals(Effect.FIREFLY, effect(Style.WETLAND, true, true, false, .5f));
        assertEquals(Effect.SPORE, effect(Style.WETLAND, true, false, false, .5f));
        assertEquals(Effect.SNOW, effect(Style.SNOW, false, false, false, .5f));
        assertEquals(Effect.ASH, effect(Style.VOLCANIC, false, false, false, .5f));
    }

    @Test void capsBudgetAndRespectsWeatherGraphicsAndNativeParticles() {
        float normal = chance(Style.FLOWERS, 1f, false, false, 0f, true, false);
        assertEquals(normal / 2, chance(Style.FLOWERS, 1f, true, false, 0f, true, false), 1e-6f);
        assertEquals(normal * .35f, chance(Style.FLOWERS, 1f, false, true, 0f, true, false), 1e-6f);
        assertTrue(chance(Style.FLOWERS, 1f, false, false, 1f, true, false) < normal);
        assertTrue(chance(Style.MOUNTAIN, 1f, false, false, 0f, true, false) < normal);
        assertEquals(1f, chance(Style.FLOWERS, 99f, false, false, 0f, true, false));
        assertEquals(0f, chance(Style.FLOWERS, 0f, false, false, 0f, true, false));
        assertEquals(0f, chance(Style.FLOWERS, Float.NaN, false, false, 0f, true, false));
    }
}

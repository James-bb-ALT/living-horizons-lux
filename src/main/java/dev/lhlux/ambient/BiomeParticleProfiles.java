package dev.lhlux.ambient;

/** Client ambience policy, separate from the Minecraft adapter. Rates are successful candidates per second. */
final class BiomeParticleProfiles {
    static final float MAX_PROFILE_RATE = 2.4f;
    static final float MAX_DENSITY = 2f;
    static final float ATTEMPT_CHANCE = MAX_PROFILE_RATE * MAX_DENSITY / 20f;

    enum Style {
        FIELD(1.65f), FLOWERS(2.4f), FOREST(0.85f), AUTUMN(1.6f),
        JUNGLE(1.35f), WETLAND(1.25f), DRY(1.1f), SNOW(1.55f),
        MOUNTAIN(0.55f), VOLCANIC(1.4f), WATER(1.1f), COAST(0.65f),
        LUSH_CAVE(1.3f), MINERAL_CAVE(0.45f), NONE(0f);

        final float rate;
        Style(float rate) { this.rate = rate; }
    }

    enum Effect { POLLEN, PINK_POLLEN, DUST, LEAF, SPORE, FIREFLY, SNOW, ASH, UNDERWATER, BUBBLE, GLINT }

    private BiomeParticleProfiles() {}

    static Style choose(String path, boolean underground, boolean underwater, boolean nearWater,
                        boolean cold, boolean ocean, boolean river, boolean beach, boolean mountain,
                        boolean jungle, boolean forest, boolean dryClimate) {
        if (underwater) return ocean || river || nearWater ? Style.WATER : Style.NONE;
        // Cave types take effect when actually sheltered; a cave extending to daylight must not emit cave particles there.
        if (underground) {
            if (any(path, "lush_cave", "bioshroom", "fungal_cave", "mycotoxic")) return Style.LUSH_CAVE;
            if (any(path, "cave", "prismachasm", "deep_dark", "underground")) return Style.MINERAL_CAVE;
            return Style.NONE;
        }
        if (any(path, "volcan", "ashen", "scorch", "basalt")) return Style.VOLCANIC;
        if (cold || any(path, "snow", "wintry", "frozen", "snowy", "glacier", "ice_marsh", "tundra")) return Style.SNOW;
        if (any(path, "swamp", "marsh", "bog", "bayou", "fen", "mangrove", "wetland")) return Style.WETLAND;
        if (ocean || river || beach) return nearWater || beach ? Style.COAST : Style.NONE;
        if (any(path, "autumn", "maple", "deciduous", "redwood")) return Style.AUTUMN;
        if (any(path, "flower", "meadow", "bloom", "sakura", "cherry", "lavender")) return Style.FLOWERS;
        if (any(path, "desert", "badlands", "dune", "sands", "scrubland") || dryClimate) return Style.DRY;
        if (jungle || any(path, "rainforest", "jungle", "tropical")) return Style.JUNGLE;
        if (mountain || any(path, "mountain", "cliffs", "peaks", "alpine", "highland")) return Style.MOUNTAIN;
        if (forest || any(path, "forest", "woodland", "grove", "taiga")) return Style.FOREST;
        return Style.FIELD;
    }

    static Effect effect(Style style, boolean night, boolean nearWater, boolean pink, float roll) {
        return switch (style) {
            case FIELD -> night ? null : Effect.POLLEN;
            case FLOWERS -> night ? (roll < .12f ? Effect.FIREFLY : null)
                    : (pink ? Effect.PINK_POLLEN : Effect.POLLEN);
            case FOREST -> night ? (roll < .22f ? Effect.FIREFLY : null)
                    : (roll < .7f ? Effect.LEAF : Effect.POLLEN);
            case AUTUMN -> roll < .8f ? Effect.LEAF : (night ? null : Effect.POLLEN);
            case JUNGLE -> night && roll < .42f ? Effect.FIREFLY : (roll < .75f ? Effect.SPORE : Effect.LEAF);
            case WETLAND -> night && nearWater && roll < .7f ? Effect.FIREFLY : Effect.SPORE;
            case DRY -> Effect.DUST;
            case SNOW -> Effect.SNOW;
            case MOUNTAIN -> roll < .28f ? Effect.SNOW : Effect.DUST;
            case VOLCANIC -> roll < .82f ? Effect.ASH : Effect.DUST;
            case WATER -> roll < .30f ? Effect.BUBBLE : Effect.UNDERWATER;
            case COAST -> night ? null : Effect.DUST;
            case LUSH_CAVE -> Effect.SPORE;
            case MINERAL_CAVE -> roll < .25f ? Effect.GLINT : Effect.DUST;
            case NONE -> null;
        };
    }

    static float chance(Style style, float density, boolean reduced, boolean existingAmbient, float rain,
                        boolean surface, boolean nearWater) {
        if (!Float.isFinite(density) || density <= 0f) return 0f;
        float rate = style.rate * Math.min(density, MAX_DENSITY);
        if (reduced) rate *= .5f;
        if (existingAmbient) rate *= .35f;
        if (surface && rain > .15f) {
            rate *= switch (style) {
                case SNOW -> 1f;
                case WETLAND, JUNGLE -> .72f;
                case FLOWERS, FIELD, DRY, COAST -> .25f;
                default -> .55f;
            };
        }
        if (style == Style.WETLAND && !nearWater) rate *= .68f;
        return Math.min(1f, rate / (MAX_PROFILE_RATE * MAX_DENSITY));
    }

    static boolean any(String path, String... needles) {
        for (String needle : needles) if (path.contains(needle)) return true;
        return false;
    }
}

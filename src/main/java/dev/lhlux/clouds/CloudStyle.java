package dev.lhlux.clouds;

/**
 * Configurable cloud rendering styles for Living Horizons: Lux.
 *
 * - OFF: Vanilla / Living Horizons default clouds
 * - CIRRUS_FLAT: Multi-layered crisp translucent flat clouds (Cirrus-inspired)
 * - VOLUMETRIC_DEPTH: 3D depth-extruded raymarched cumulus clouds with sunlit tops & shaded bottoms
 * - HYBRID: Low volumetric 3D cumulus + mid stratocumulus + high-altitude flat cirrus layers
 * - BLOCKY_VOXEL: Crisp Minecraft-style voxel clouds (flat or 3D volumetric extruded)
 * - BLOCKY_ROUNDED: Blocky voxel clouds with smooth SDF-rounded corners (Immersive VFX / Complementary style)
 */
public enum CloudStyle {
    OFF("off"),
    CIRRUS_FLAT("cirrus_flat"),
    VOLUMETRIC_DEPTH("volumetric_depth"),
    HYBRID("hybrid"),
    BLOCKY_VOXEL("blocky_voxel"),
    BLOCKY_ROUNDED("blocky_rounded");

    private final String id;

    CloudStyle(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    public CloudStyle next() {
        CloudStyle[] vals = values();
        return vals[(ordinal() + 1) % vals.length];
    }

    public static CloudStyle fromId(String id) {
        if (id == null) return HYBRID;
        for (CloudStyle s : values()) {
            if (s.id.equalsIgnoreCase(id) || s.name().equalsIgnoreCase(id)) {
                return s;
            }
        }
        return HYBRID;
    }
}

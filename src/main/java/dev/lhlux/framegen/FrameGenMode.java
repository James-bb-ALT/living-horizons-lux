package dev.lhlux.framegen;

/** Legacy enum values are retained to read existing configs and migrate them to OFF. */
public enum FrameGenMode {
    OFF("Off"),
    OPTICAL_FLOW_2X("Optical flow 2x (experimental)"),
    DEPTH_CAMERA_2X("Depth + camera motion 2x (experimental)"),
    TFR_2X("Off (legacy mode)"),
    TFR_3X("Off (legacy mode)"),
    TFR_ADAPTIVE("Off (legacy mode)"),
    INTERPOLATED_2X("Off (legacy mode)");

    private final String label;

    FrameGenMode(String label) { this.label = label; }

    public String translationKey() {
        return switch (this) {
            case OPTICAL_FLOW_2X -> "optical";
            case DEPTH_CAMERA_2X -> "depth";
            default -> "off";
        };
    }

    public String label() { return label; }

    public boolean isEnabled() {
        return this == OPTICAL_FLOW_2X || this == DEPTH_CAMERA_2X;
    }

    public FrameGenMode next() {
        return switch (this) {
            case OPTICAL_FLOW_2X -> DEPTH_CAMERA_2X;
            case DEPTH_CAMERA_2X -> OFF;
            default -> OPTICAL_FLOW_2X;
        };
    }
}

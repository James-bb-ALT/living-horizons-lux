package dev.lhlux.post;

/**
 * Spatial & Temporal Upscaler modes for Render Scale (LSR).
 */
public enum UpscalerMode {
    TEMPORAL_TAAU("TAAU (camera-based)"),
    // Keep serialized name for existing Forge configs. The implementation is FSR 1, not NIS.
    NIS_FSR1("FSR 1 (EASU + RCAS)"),
    LSR_CAS("LSR (adaptive sharpen)"),
    NATIVE_DLSS_FSR("Native DLSS / FSR (DLL)");

    private final String label;

    UpscalerMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public UpscalerMode next() {
        UpscalerMode[] values = values();
        return values[(ordinal() + 1) % values.length];
    }
}

package dev.lhlux.shader;

/** Make the native LH caustic phase continuous across its packed 1024-second clock wrap. */
public final class CausticShaderPatch {
    private static final String STEP = "float t = time * 0.35 * (1.0 - 3.5 / float(n + 1));";
    private static final String INTENSITY = "return v > 0.6 ? 1.0 : v > 0.35 ? 0.5 : 0.0;";

    private CausticShaderPatch() {}

    public static String apply(String source) {
        if (source == null || !once(source, STEP) || !once(source, INTENSITY)) return source;
        // Integer cycles (-143, -43, -10, 7) are nearest to LH's original rates.
        return source.replace(STEP, """
                float luxCycles = n == 0 ? -143.0 : (n == 1 ? -43.0 : (n == 2 ? -10.0 : 7.0));
                        float t = time * (6.2831853 / 1024.0) * luxCycles;""")
                .replace(INTENSITY, "return 0.5 * smoothstep(0.31, 0.41, v) + 0.5 * smoothstep(0.54, 0.65, v);");
    }

    private static boolean once(String source, String anchor) {
        int first = source.indexOf(anchor);
        return first >= 0 && source.indexOf(anchor, first + anchor.length()) < 0;
    }
}

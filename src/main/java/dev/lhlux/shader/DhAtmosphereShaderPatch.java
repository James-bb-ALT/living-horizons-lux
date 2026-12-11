package dev.lhlux.shader;

/** Excludes native-fogged LOD pixels from the local mist terms, never from the other WorldLight effects. */
public final class DhAtmosphereShaderPatch {
    private static final String MARKER = "luxDhHasGeometry";
    private static final String UNIFORMS = "uniform sampler2D DepthSampler;";
    private static final String POSITION = "vec3 dir = pos / dist;";
    private static final String MIST = "if (mist > 0.001) {";
    private static final String GROUND = "if (fogDensity > 0.0002) {";

    private static final String DECLARATIONS = """
            uniform int LuxDhEnabled;
            uniform sampler2D LuxDhDepth;
            uniform float LuxDhFarDepth;

            bool luxDhHasGeometry(vec2 uv) {
                if (LuxDhEnabled == 0) return false;
                ivec2 size = textureSize(LuxDhDepth, 0);
                if (any(lessThanEqual(size, ivec2(0)))) return false;
                ivec2 pixel = clamp(ivec2(uv * vec2(size)), ivec2(0), size - ivec2(1));
                float d = texelFetch(LuxDhDepth, pixel, 0).r;
                // Match DH's compositor: forward and reverse depth use different clear values.
                return d != LuxDhFarDepth && d >= 0.0 && d <= 1.0;
            }
            """;

    private DhAtmosphereShaderPatch() {}

    public static String apply(String source) {
        if (source == null || source.contains(MARKER)) return source;
        for (String anchor : new String[]{UNIFORMS, POSITION, MIST, GROUND}) {
            int first = source.indexOf(anchor);
            if (first < 0 || source.indexOf(anchor, first + anchor.length()) >= 0) return source;
        }
        return source.replace(UNIFORMS, UNIFORMS + "\n" + DECLARATIONS)
                .replace(POSITION, POSITION + "\n    bool luxNativeFogOnLod = sky && luxDhHasGeometry(texCoord);")
                .replace(MIST, "if (!luxNativeFogOnLod && mist > 0.001) {")
                .replace(GROUND, "if (!luxNativeFogOnLod && fogDensity > 0.0002) {");
    }
}

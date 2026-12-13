package dev.lhlux.shader;

/** Extend aerial perspective onto DH terrain without applying local shadows or duplicating native mist. */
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
            uniform vec3 LuxDhClip;

            bool luxDhHasGeometry(vec2 uv, out float viewZ) {
                viewZ = 0.0;
                if (LuxDhEnabled == 0) return false;
                ivec2 size = textureSize(LuxDhDepth, 0);
                if (any(lessThanEqual(size, ivec2(0)))) return false;
                ivec2 pixel = clamp(ivec2(uv * vec2(size)), ivec2(0), size - ivec2(1));
                float d = texelFetch(LuxDhDepth, pixel, 0).r;
                // Match DH's compositor: forward and reverse depth use different clear values.
                if (!(d != LuxDhFarDepth && d >= 0.0 && d <= 1.0)) return false;
                float f = abs(LuxDhFarDepth - d);
                viewZ = LuxDhClip.x * LuxDhClip.y / mix(LuxDhClip.x, LuxDhClip.y, f);
                return true;
            }
            """;

    private DhAtmosphereShaderPatch() {}

    public static String apply(String source) {
        if (source == null || source.contains(MARKER)) return source;
        String aerial = "if (!sky && aerial > 0.001) {";
        String height = "float above = dot(pos, upDir) + camHeight;";
        String through = "vec3 through = exp(-beta * dist);";
        for (String anchor : new String[]{UNIFORMS, POSITION, MIST, GROUND, aerial, height, through}) {
            int first = source.indexOf(anchor);
            if (first < 0 || source.indexOf(anchor, first + anchor.length()) >= 0) return source;
        }
        return source.replace(UNIFORMS, UNIFORMS + "\n" + DECLARATIONS)
                .replace(POSITION, POSITION + """

                    float luxViewZ = 0.0;
                    bool luxLod = sky && luxDhHasGeometry(texCoord, luxViewZ);
                    bool luxNativeFogOnLod = luxLod && LuxDhClip.z > 0.5;
                    """)
                .replace(aerial, "if ((!sky || luxLod) && aerial > 0.001) {"
                        + "\n        float airDist = luxLod ? luxViewZ / max(-dir.z, 0.0001) : dist;")
                .replace(height, "float above = dot(dir * airDist, upDir) + camHeight;")
                .replace(through, "vec3 through = exp(-beta * airDist);")
                .replace(MIST, "if (!luxNativeFogOnLod && mist > 0.001) {")
                .replace(GROUND, "if (!luxNativeFogOnLod && fogDensity > 0.0002) {");
    }
}

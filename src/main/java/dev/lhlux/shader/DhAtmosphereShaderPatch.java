package dev.lhlux.shader;

/** Adds DH depth only to the atmospheric terms of a supported LH WorldLight shader. */
public final class DhAtmosphereShaderPatch {
    private static final String MARKER = "LuxDhInverseProjection";
    private static final String UNIFORMS = "uniform sampler2D DepthSampler;";
    private static final String POSITION = "vec3 dir = pos / dist;";
    private static final String MIST = "float t = sky ? far : max(dist - 3.0, 0.0);";
    private static final String GROUND = "float t = sky ? far * 0.25 : dist;";
    private static final String AERIAL = "if (!sky && aerial > 0.001) {";
    private static final String HEIGHT = "float above = dot(pos, upDir) + camHeight;";
    private static final String TRANSMITTANCE = "vec3 through = exp(-beta * dist);";

    private static final String DECLARATIONS = """
            uniform int LuxDhEnabled;
            uniform sampler2D LuxDhDepth;
            uniform mat4 LuxDhInverseProjection;
            uniform int LuxDhZeroToOne;
            uniform float LuxDhFarDepth;

            bool luxReconstructLod(vec2 uv, out vec3 view) {
                view = vec3(0.0);
                if (LuxDhEnabled == 0) return false;
                ivec2 size = textureSize(LuxDhDepth, 0);
                if (any(lessThanEqual(size, ivec2(0)))) return false;
                ivec2 pixel = clamp(ivec2(uv * vec2(size)), ivec2(0), size - ivec2(1));
                float d = texelFetch(LuxDhDepth, pixel, 0).r;
                if (d == LuxDhFarDepth || isnan(d) || isinf(d)) return false;
                float ndc = LuxDhZeroToOne != 0 ? d : d * 2.0 - 1.0;
                vec4 p = LuxDhInverseProjection * vec4(uv * 2.0 - 1.0, ndc, 1.0);
                if (abs(p.w) < 1e-8) return false;
                view = p.xyz / p.w;
                return view.z < 0.0 && !any(isnan(view)) && !any(isinf(view));
            }
            """;

    private DhAtmosphereShaderPatch() {}

    public static String apply(String source) {
        if (source == null || source.contains(MARKER)) return source;
        // All-or-nothing: a resource-pack override or changed LH version must not get a partial patch.
        for (String anchor : new String[]{UNIFORMS, POSITION, MIST, GROUND, AERIAL, HEIGHT, TRANSMITTANCE}) {
            int first = source.indexOf(anchor);
            if (first < 0 || source.indexOf(anchor, first + anchor.length()) >= 0) return source;
        }
        return source.replace(UNIFORMS, UNIFORMS + "\n" + DECLARATIONS)
                .replace(POSITION, POSITION + "\n" + """
                            vec3 luxLodPos = vec3(0.0);
                            bool luxLod = sky && luxReconstructLod(texCoord, luxLodPos);
                            bool luxSky = sky && !luxLod;
                            vec3 luxAirPos = luxLod ? luxLodPos : pos;
                            float luxAirDist = luxLod ? length(luxLodPos) : dist;
                        """)
                .replace(MIST, "float t = luxSky ? far : max(luxAirDist - 3.0, 0.0);")
                .replace(GROUND, "float t = luxSky ? far * 0.25 : luxAirDist;")
                .replace(AERIAL, "if (!luxSky && aerial > 0.001) {")
                .replace(HEIGHT, "float above = dot(luxAirPos, upDir) + camHeight;")
                .replace(TRANSMITTANCE, "vec3 through = exp(-beta * luxAirDist);");
    }
}

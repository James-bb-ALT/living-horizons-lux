package dev.lhlux.coloredlight;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.lhlux.render.LuxComputeShader;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;

/** Render thread only. Fourteen single-cell steps cover all nonzero RGB4 contributions. */
final class VolumeCompute {
    private final LuxComputeShader shader = new LuxComputeShader("light_volume", "shaders/core/light_volume.csh");
    private int scratch;

    boolean available() {
        return shader.ensureCompiled();
    }

    void propagate(int atlas) {
        if (scratch == 0) scratch = ColoredLightVolume.createAtlasTexture();
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int image = GL30.glGetIntegeri(GL42.GL_IMAGE_BINDING_NAME, 0);
        int level = GL30.glGetIntegeri(GL42.GL_IMAGE_BINDING_LEVEL, 0);
        int layer = GL30.glGetIntegeri(GL42.GL_IMAGE_BINDING_LAYER, 0);
        boolean layered = GL30.glGetIntegeri(GL42.GL_IMAGE_BINDING_LAYERED, 0) != 0;
        int access = GL30.glGetIntegeri(GL42.GL_IMAGE_BINDING_ACCESS, 0);
        int format = GL30.glGetIntegeri(GL42.GL_IMAGE_BINDING_FORMAT, 0);
        try {
            shader.bind();
            for (int step = 0; step < 14; step++) {
                boolean even = (step & 1) == 0;
                shader.bindTexture("InputAtlas", 0, even ? atlas : scratch);
                shader.setInt("FinalStep", step == 13 ? 1 : 0);
                GL42.glBindImageTexture(0, even ? scratch : atlas, 0, false, 0, org.lwjgl.opengl.GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
                shader.dispatch(ColoredLightVolume.ATLAS_W / 16, ColoredLightVolume.ATLAS_H / 16, 1);
                GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT
                        | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            }
        } finally {
            GL42.glBindImageTexture(0, image, level, layered, layer, access, format);
            GlStateManager._glUseProgram(program);
        }
    }

    void destroy() {
        if (scratch != 0) GlStateManager._deleteTexture(scratch);
        scratch = 0;
        shader.destroy();
    }
}

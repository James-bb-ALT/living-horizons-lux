package dev.lhlux.mixin.embeddium;

import dev.lhlux.shader.EmbeddiumShaderPatcher;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Living Horizons cancels getShaderSource at RETURN. Patch the returned text at its consumer. */
@Mixin(value = ShaderLoader.class, remap = false)
public abstract class EmbeddiumShaderLoaderMixin {
    @ModifyArg(method = "loadShader", at = @At(value = "INVOKE",
            target = "Lme/jellysquid/mods/sodium/client/gl/shader/ShaderParser;parseShader(Ljava/lang/String;Lme/jellysquid/mods/sodium/client/gl/shader/ShaderConstants;)Ljava/lang/String;"),
            index = 0, require = 1)
    private static String lhlux$patchTerrainShaders(String source) {
        return EmbeddiumShaderPatcher.patchTerrainSource(source);
    }
}

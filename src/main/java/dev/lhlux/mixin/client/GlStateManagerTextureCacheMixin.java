package dev.lhlux.mixin.client;

import com.mojang.blaze3d.platform.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Expands GlStateManager's hardcoded 12-unit TextureState cache to 32 units so high texture
 * bindings (e.g. CSM shadow maps on 6-7 and 3D Light Volume atlases on 8-9) stay tracked safely.
 */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerTextureCacheMixin {
    @ModifyConstant(method = "<clinit>", constant = @Constant(intValue = 12), require = 0)
    private static int lhlux$expandTextureStateCache(int original) {
        return 32;
    }
}

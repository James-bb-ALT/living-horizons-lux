package dev.lhlux.compat;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthRange;
import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingApi;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiFogFalloff;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiHeightFogDirection;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiHeightFogMixMode;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeFogRenderEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import dev.lhlux.LivingHorizonsLuxMod;
import org.lwjgl.opengl.GL11C;

/** The only class linking DH. Instantiated only when the mod is present. */
final class DhAtmosphereEvents extends DhApiBeforeFogRenderEvent {
    private boolean warned;

    static void register() {
        var result = DhApiEventRegister.on(DhApiBeforeFogRenderEvent.class, new DhAtmosphereEvents());
        if (!result.success) {
            LivingHorizonsLuxMod.LOGGER.warn("Could not register DH atmosphere bridge: {}", result.message);
        }
    }

    @Override
    public void beforeRender(DhApiCancelableEventParam<EventParam> event) {
        try {
            if (event.isEventCanceled() || event.value == null || !DhAtmosphere.allowed()) return;
            EventParam param = event.value;
            DhApiRenderParam render = param.getRenderParam();
            if (render == null) return;
            LivingAtmosphereState.Sample sample = LivingAtmosphereState.sample(render.partialTicks);
            if (sample == null) return;
            if (DhAtmosphere.wantsDepth()) {
                DhAtmosphere.Depth current = capture(render);
                if (current != null) {
                    DhAtmosphere.capture(current);
                    // The patched WorldLight pass will shade these same pixels. Never run both fog passes.
                    event.cancelEvent();
                    return;
                }
            }
            var fog = param.getFogRenderParam();
            // Fallback: use DH's native pass and only change this frame's parameters, not the user's config.
            fog.setFogColor(sample.color());
            fog.setFarFogFalloff(EDhApiFogFalloff.EXPONENTIAL);
            fog.setFarFogDensity(.65f + 1.1f * sample.haze() + .9f * sample.mist());
            if (sample.groundDensity() > .0002f) {
                fog.setHeightFogDirection(EDhApiHeightFogDirection.BELOW_SET_HEIGHT);
                fog.setHeightFogBaseHeight(sample.groundTop());
                fog.setHeightFogMixingMode(EDhApiHeightFogMixMode.MAX);
                fog.setHeightFogFalloff(EDhApiFogFalloff.EXPONENTIAL);
                fog.setHeightFogStartPercent(0);
                fog.setHeightFogEndPercent(.08f);
                fog.setHeightFogMinThickness(0);
                fog.setHeightFogMaxThickness(Math.min(.85f, sample.groundDensity() * 12f));
                fog.setHeightFogDensity(1f + sample.groundDensity() * 30f);
            }
        } catch (RuntimeException | LinkageError error) {
            if (!warned) {
                warned = true;
                LivingHorizonsLuxMod.LOGGER.warn("Skipping DH atmosphere integration on an incompatible renderer", error);
            }
        }
    }

    private static DhAtmosphere.Depth capture(DhApiRenderParam render) {
        var proxy = DhApi.Delayed.renderProxy;
        if (proxy == null || proxy.getRenderingApi() != EDhApiRenderingApi.OPEN_GL) return null;
        var texture = proxy.getDhDepthTextureGlId();
        if (!texture.success || texture.payload == null || texture.payload <= 0 || !GL11C.glIsTexture(texture.payload)) return null;
        var inverse = render.dhProjectionMatrix.copy();
        if (!inverse.canInvert()) return null;
        inverse.invert();
        float[] matrix = inverse.getValuesAsArray();
        for (float element : matrix) if (!Float.isFinite(element)) return null;
        return new DhAtmosphere.Depth(texture.payload, proxy.getDepthDirection().farDepth,
                proxy.getDepthRange() == EDhApiDepthRange.ZERO_TO_POS_ONE, matrix);
    }
}

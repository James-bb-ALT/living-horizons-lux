package dev.lhlux.compat;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeApplyShaderRenderEvent;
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
        // The fog event precedes the final LOD composite. Refresh after all terrain passes,
        // including transparent water, even when native fog did not run.
        var apply = DhApiEventRegister.on(DhApiBeforeApplyShaderRenderEvent.class, new CompositeDepth());
        if (!apply.success) LivingHorizonsLuxMod.LOGGER.warn("DH composite depth unavailable: {}", apply.message);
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
            // Clear days can have zero native mist. Depth is still needed by both aerial passes.
            if (DhAtmosphere.wantsDepth() && render.nearClipPlane > 0 && render.farClipPlane > render.nearClipPlane) {
                DhAtmosphere.capture(capture(render));
            }
            LivingAtmosphereState.Sample sample = LivingAtmosphereState.sample(render.partialTicks);
            if (sample == null) return;
            var fog = param.getFogRenderParam();
            // Native DH fog is never canceled. Adjust only this frame, never user settings.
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

    private static final class CompositeDepth extends DhApiBeforeApplyShaderRenderEvent {
        private boolean logged;
        private boolean failed;

        @Override
        public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
            try {
                var r = event.value;
                if (r == null || event.isEventCanceled() || !DhAtmosphere.wantsDepth()
                        || !DhAtmosphere.allowed() || !(r.nearClipPlane > 0 && r.farClipPlane > r.nearClipPlane)) return;
                var depth = capture(r);
                if (depth == null) return;
                DhAtmosphere.capture(depth);
                if (!logged) {
                    LivingHorizonsLuxMod.LOGGER.info("Lux received DH composite depth for biome fog");
                    logged = true;
                }
            } catch (RuntimeException | LinkageError ex) {
                if (!failed) LivingHorizonsLuxMod.LOGGER.warn("DH composite depth unavailable", ex);
                failed = true;
            }
        }
    }

    private static boolean isNativeFogEnabled() {
        var configs = DhApi.Delayed.configs;
        if (configs == null) return false;
        // Use the common public API. If DH's own toggle is off, it can still render
        // vanilla fog in special cases, but we do not mask an unconfirmed pass.
        var enabled = configs.graphics().fog().enableDhFog();
        Boolean override = enabled.getApiValue();
        return Boolean.TRUE.equals(override != null ? override : enabled.getTrueValue());
    }

    private static DhAtmosphere.Depth capture(DhApiRenderParam render) {
        var proxy = DhApi.Delayed.renderProxy;
        if (proxy == null || proxy.getRenderingApi() != EDhApiRenderingApi.OPEN_GL) return null;
        var texture = proxy.getDhDepthTextureGlId();
        if (!texture.success || texture.payload == null || texture.payload <= 0 || !GL11C.glIsTexture(texture.payload)) return null;
        return new DhAtmosphere.Depth(texture.payload, proxy.getDepthDirection().farDepth,
                render.nearClipPlane, render.farClipPlane, isNativeFogEnabled());
    }
}

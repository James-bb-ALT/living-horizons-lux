# Unified Lux clouds (Forge 1.20.1)

Open **F8 → Lux Clouds** to opt in. Minecraft **Video Settings → Clouds** must be Fast or Fancy; use Fast or Fancy overall graphics (Fabulous uses its own cloud framebuffer). This version uses a single Overworld cloud pass in place of the normal vanilla/Embeddium pass. It leaves other dimensions alone. Stock rendering remains the default for existing installations.

Styles apply to **every** enabled altitude: Cumulus gives stepped puffs and warm faces, Stratus uses shallower streaks and a cooler palette, and Towering makes taller shapes with stronger shade. Style is independent of quality. Quality controls voxel sampling and maximum radius; layer count, coverage, altitude, separation, and wind are separate settings. The low tier is a cached voxel shell, not a secondary flat plane. Every tier uses the same bounded tile cache, three mesh uploads maximum per frame, frustum and distance rejection, and a single common lighting/fog shader. Intracloud and terrain shadow casting, ray marching, temporal history and weather simulation are not part of this pass.

## Distant Horizons / other providers

* On DH **3.4.1** (public API major 7), turn off **Advanced Options → Graphics → Generic Object Rendering → Enable Cloud Rendering**. Also turn off **Advanced Options → Graphics → Override Vanilla Settings** (which may affect more than clouds) and re-enable Clouds in Minecraft. Lux reads these values but never rewrites them. The Lux screen explains why it yielded rather than drawing a competing pass.
* Lux caps its render radius within vanilla render distance when DH is loaded. This initial implementation uses the Minecraft depth target, not a reprojection of DH LOD depth; correct cloud occlusion by far DH-only terrain is not claimed. Unknown/unreadable DH configurations retain the existing renderer.
* Active Iris/Oculus shader packs and detected Better Clouds, Simple Clouds, Create: Sky or other cloud-provider mods remain in charge. This feature is not a prerequisite for, or dependent on, Better Clouds. With an unrecognized cloud-provider mod, leave Lux Clouds off rather than stacking renderers.
* Turn off the optional **Living Horizons cloud shadows** if the vanilla shadow pattern is visible. Lux does not currently replace the ground shadow mask.

## Manual play-test checklist

On one repeatable seed and camera path, compare stock and all three Lux quality tiers (including 1 and 3 layers), with matching resolution, time and render distance. Check GPU frame time median/p95 and 1% lows after a warm-up, and separately record tile warm-up after teleportation or rapid turns. Verify no duplicate renderer when switching an Iris/Oculus shader pack live, disabling the feature, enabling DH clouds, or entering unsupported dimensions. Compare daytime, dusk, night and rain from ground level and from above/within the layers. Verify silhouettes against near mountains and glass with DH off/on and Embeddium off/on. Inspect the cap and note any DH-only ridge still intersecting the visible cloud range.

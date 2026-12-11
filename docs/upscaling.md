# Render scale and upscaling

F3 displays the pass that actually ran and the internal and output sizes
(e.g. `FSR1-EASU+RCAS 1920x1080 -> 2560x1440`). If there is no upscale,
it shows why instead of displaying the requested percentage.

- **FSR 1** runs the AMD EASU spatial reconstruction algorithm (12 taps) and
  optionally RCAS on the resolved image. This is a GLSL 1.50 port of the MIT
  reference, not NVIDIA NIS; the older serialized mode name is retained so
  existing configurations still load.
- **TAAU** uses the camera matrices and current/previous opaque depth. It
  cannot track independently moving objects, translucent materials, or particle
  velocities. Prefer FSR 1 if ghosting is more distracting than spatial aliasing.
- **LSR** is the cheapest spatial fallback, with adaptive sharpening. It
  is not a vendor SDK.

This change does not enable Lux's upscaler under an external shaderpack,
Fabulous graphics, or active Distant Horizons. DH owns separate LOD
color/depth framebuffers and can composite at native dimensions; resizing
only Minecraft's main framebuffer breaks viewport coverage. A compatible
path needs a coordinated target-size and color/depth composition contract
and has to be validated with the actual DH build and renderer.

To compare on the same world, load chunks first and use the same camera
path and graphics settings. Run 100% native, then 75% and 67%, with frame
generation off. Check the real dimensions in F3 and compare median and
95th-percentile frame times rather than assuming that a lower resolution
means higher FPS. Look at thin geometry, foliage, camera pans, and
foreground reveals; compare screens and the HUD with rendering unchanged.

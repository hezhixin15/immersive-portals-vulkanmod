## 6.0.7

- Skip ordinary portals completely outside the screen edges using independent screen-space checks.
- Reuse cached portal images for stable views while still compositing all visible openings every frame, and immediately refresh the largest view on camera movement.
- Retain the previous dimension's foreground chunk builder pool for up to three seconds to speed up quick returns through portals.
- Skip the four-page welcome screen at startup.

## 6.0.6-vulkan.1 (unofficial VulkanMod fork)

Based on upstream 6.0.6. Changes in this fork:

- Portal rendering runs on VulkanMod with no OpenGL context: per-dimension terrain renderer
  bridge, chunk status routing, framebuffer compositing without stencil, oblique near-plane
  clipping instead of `glClipPlane`.
- The Vulkan portal cache batches the screen-area projection for three or four visible portals in an
  optional Rust 1.101.0 kernel. The Java implementation validates the result and remains the
  automatic fallback when the Windows x64 DLL is unavailable or fails its digest/ABI check.
- Translucent layers are re-sorted per portal view, and the in-portal water/translucent layer
  is no longer mirrored (VulkanMod encodes the Y flip in the viewport height sign).
- Indirect draw is kept across portal passes instead of falling back to the direct path.
- The client now skips the four-page introduction on startup.
- The Vulkan renderer checks screen edges independently of VulkanMod's terrain frustum.
  Quick returns can reuse the previous dimension's chunk builder pool for three seconds.
- Camera movement immediately refreshes the largest opening. Stationary views target 240 Hz
  or 60 Hz for small secondary views. Invalid or stale images override the
  two-pass budget. Secondary targets scale with projected area and delay shrinking for
  two seconds to avoid repeated framebuffer allocation during round trips.
- A portal completely hidden behind a nearer portal is skipped instead of costing a full
  world render.
- The temporary terrain probes and diagnostic classes are gone; no always-on reflection in
  hot paths.
- The cache scheduler and native kernel only run with VulkanMod.

---

## 6.0.6 (upstream)

Changed Sodium compat to Sodium 0.6.0 and Iris compat to 1.8.0. Note that this version is experimental.

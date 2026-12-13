# Mali Lab

Experimental Mali GPU compatibility research for iDroid on Android ARM64. This is an independent downstream modification of [iDroid](https://github.com/tiann/iDroid), not an official release.

## Status
Version 0.4.2 is based on iDroid v0.4 (b3ab055). The source archive is being prepared for publication; this repository does not yet contain the implementation.

Research targets include Immortalis-G925 Vulkan capability detection, descriptor fallback compatibility, frame pacing, and touch input reliability. Stable 120 FPS and hardware rendering correctness are not verified.

## Upstream credits
- [iDroid](https://github.com/tiann/iDroid) and its contributors.
- [reims-vgpu](https://github.com/steelbrain/reims-vgpu) and [metal2vulkan](https://github.com/steelbrain/metal2vulkan) contributors.
- iDroid PR #94 is a basis for the descriptor fallback changes.

Upstream copyright notices and component licenses must be preserved. No Apple firmware is distributed here.

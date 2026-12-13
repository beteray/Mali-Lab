# Mali Lab 0.4.2

Experimental downstream iDroid project for Android ARM64, targeting Vulkan compatibility on Mali/Immortalis GPUs. Based on iDroid v0.4 (b3ab055).

## Status

- Descriptor fallback for drivers without nullDescriptor, based on upstream PR #94.
- 60/120 Hz display options, CPU recovery mode and frame timing diagnostics.
- Touch event handling improvements in 0.4.2.
- Hardware rendering correctness, keyboard stability and sustained 120 FPS remain unverified.

## Build and attribution

See [0.4.1 build notes](Mali-Lab-0.4.1.md), [0.4.2 notes](Mali-Lab-0.4.2.md) and [upstream README](UPSTREAM-README.md). Builds require external pinned dependencies and an official iDroid APK; this archive is not a standalone reproducible build. No Apple firmware is included.

Independent downstream project, not affiliated with Apple or iDroid. Credit to [iDroid](https://github.com/tiann/iDroid), [reims-vgpu](https://github.com/steelbrain/reims-vgpu), [metal2vulkan](https://github.com/steelbrain/metal2vulkan) and their contributors. Preserve all component licenses and copyright notices. See LICENSE and TRADEMARKS.md.

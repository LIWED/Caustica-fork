# Third-Party Notices

Caustica's project-owned code is licensed under `LGPL-3.0-or-later`. This file
documents third-party components and license boundaries that are not changed by
Caustica's license.

## NVIDIA DLSS / NGX SDK

Caustica can build and distribute release artifacts that include NVIDIA DLSS/NGX
SDK runtime components, including DLSS Ray Reconstruction and Frame Generation
libraries. These NVIDIA components are proprietary third-party software and are
not licensed under the LGPL.

The NVIDIA SDK components remain subject to the NVIDIA RTX SDKs license:

<https://github.com/NVIDIA/DLSS/blob/main/LICENSE.txt>

The license text supplied with the SDK used for this release is included in
[docs/licenses/NVIDIA-DLSS-LICENSE.txt](docs/licenses/NVIDIA-DLSS-LICENSE.txt).
Mod JARs include the same text at `META-INF/NVIDIA-DLSS-LICENSE.txt`.

The LGPL license grant for Caustica does not grant rights to NVIDIA SDK
components. Redistribution and use of those components must comply with
NVIDIA's license terms.

This software contains source code provided by NVIDIA Corporation.

Bundled NVIDIA SDK runtime libraries may include files matching:

- `caustica/natives/windows-x64/nvngx_dlssd.dll`
- `caustica/natives/windows-x64/nvngx_dlssg.dll`
- `caustica/natives/linux-x64/libnvidia-ngx-dlssd.so*`
- `caustica/natives/linux-x64/libnvidia-ngx-dlssg.so*`

Caustica's `ngxshim` native library is project-owned glue code and follows
Caustica's project license unless otherwise noted.

## HPWater

Caustica adapts interactive ripples, caustics and underwater scattering from
[HPWater by AshenOneArt](https://github.com/AshenOneArt/HPWater) for Vulkan
ray tracing. Covered source files and their modifications remain available
under the Mozilla Public License 2.0. See the [license text](https://github.com/AshenOneArt/HPWater/blob/main/LICENSE)
or `META-INF/HPWater-LICENSE.txt` in the mod JAR.

The [source for Caustica 0.6.3](https://github.com/LIWED/Caustica-fork/tree/v0.6.3)
includes the [water shaders](https://github.com/LIWED/Caustica-fork/blob/v0.6.3/shaders/world/hpwater.slang)
and [simulation code](https://github.com/LIWED/Caustica-fork/blob/v0.6.3/src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtHpWater.java).

## HanPi Volume Cloud

The optional low-cloud daylight diffusion and cloud profiles use an
independent Slang implementation based on the phi_fwd derivation and profile design by
[HanPi Volume Cloud / AshenOneArt](https://github.com/AshenOneArt/HPVolumeCloud).
Copyright (c) 2026 AshenOneArt. The attribution and license are included
in `META-INF/HPVolumeCloud-LICENSE.txt`. No Unity HDRP code or textures
are bundled for this model.

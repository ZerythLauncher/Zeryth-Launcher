# Zeryth Launcher

![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)
![Unofficial](https://img.shields.io/badge/status-unofficial%20fork-orange)

> **An independently maintained fork of Zalith Launcher 2, with Zalith Controls 1 support, a built-in controls editor, and a Rust engine.**

Zeryth Launcher is an unofficial Minecraft: Java Edition launcher for Android. It is built on **[Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2)** and adds Zalith Controls 1 support with a built-in editor, plus an integrated Rust-engine option.

Zeryth is maintained independently by **Rami1l**. It is a fork of an existing body of work, not a launcher written from scratch. The original projects and their contributors deserve credit for the code, ideas, infrastructure, and features this project depends on.

> [!IMPORTANT]
> **Unofficial community project.** Zeryth Launcher is not an official Zalith Launcher product and is not affiliated with, endorsed by, or sponsored by the Zalith Launcher team, Mojang Studios, or Microsoft. "Minecraft" is a trademark of Mojang Synergies AB. All other names and trademarks belong to their respective owners.

**Contents:** [About](#about-the-project) · [Features](#features) · [Requirements](#requirements) · [Origins](#project-origins-and-acknowledgements) · [Building](#building-from-source) · [License](#license-and-third-party-notices) · [Contributing](#contributing-and-reporting-issues) · [Credits](#credits)

---

## About the project

Zeryth exists to maintain, develop, and distribute this fork of the Zalith Launcher 2 codebase. Its foundation comes from the **Zalith Launcher 2** developers and contributors. Its fork-specific functionality is the work added in Zeryth.

That distinction matters. Zeryth does not claim authorship of Zalith Launcher 2, the original Zalith Launcher, Starling, Horizon, or the work of their contributors. It brings these pieces together, preserves their required notices, and maintains its own changes as an independent fork.

Zeryth may differ from upstream in features, implementation, release schedule, compatibility, and priorities. Upstream updates are not necessarily merged immediately, and a problem in Zeryth may not exist upstream. Report problems specific to this fork in this repository's issue tracker. Report problems in an original project to that project's own repository.

> [!NOTE]
> **Security.** Download builds only from this repository's [releases page](https://github.com/ZerythLauncher/Zeryth-Launcher/releases). Be cautious of mirrors, re-uploaded APKs, and websites that imitate the Zalith Launcher name; the Zalith Launcher team has publicly warned about such sites.

## Features

Zeryth inherits the launcher foundation and existing functionality of **Zalith Launcher 2**. The sections below describe what this fork adds.

### Zalith Controls 1

- Support for Zalith Controls 1 layouts, the control-layout format of the original Zalith Launcher.
- A built-in editor for creating and editing those layouts.

### Integrated Rust engine

Zeryth includes a separate Rust-engine option alongside the standard launcher. The engine is based on [Starling](https://github.com/starling-client/starling), the Android port of [Horizon](https://github.com/horizon-rust/horizon), which reimplements Minecraft: Java Edition in Rust and runs natively, without a Java virtual machine.

- Supports both **Zalith Controls 1** and **Zalith Controls 2** layouts.
- Provides **MCPE-style touch controls**.
- Supports mods built for the engine through its compilation-based mod system (see the note below).
- Includes a built-in store for browsing and installing Rust-engine mods.

> [!NOTE]
> **Compatibility.** MCPE-style touch controls and the built-in mod store belong to the Rust engine, not the standard launcher.
>
> **Mod safety.** Native Rust-engine mods (`.smod`) are compiled into the game and run as part of it. Install only mods you trust. As documented by Starling, native-mod compilation currently targets ARM64 devices and needs an internet connection.

## Requirements

- **Android 8.0 (API 26) or newer.**
- **Your own copy of Minecraft: Java Edition**, obtained legally and used under its applicable terms. Zeryth does not distribute Minecraft, and this repository contains no Minecraft game files, assets, or proprietary game code.
- **Rust engine:** the engine targets **Minecraft: Java Edition 26.3** (the version Horizon and Starling currently support), a compatible graphics driver, and a Microsoft account that owns the game or offline play. Starling's documentation lists roughly 2 GB of free storage; see the [Starling repository](https://github.com/starling-client/starling) for current device and architecture notes.

---

## Project origins and acknowledgements

Zeryth is built on the work of several independent open-source projects. Each has its own authors, history, scope, and license. The descriptions below explain the project's origins. They do not imply that these projects are part of Zeryth or endorse it.

### [Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2): launcher foundation

The primary foundation of this project, developed by **MovTery** and its contributors. It uses PojavLauncher as its launching core and Jetpack Compose with Material Design 3 for its interface. Zalith Launcher 2 is a completely different project from the original Zalith Launcher.

**License:** GPL-3.0, with additional terms (see [below](#additional-terms-stated-by-zalith-launcher-2)).

### [Zalith Launcher](https://github.com/ZalithLauncher/ZalithLauncher): original project

The original Zalith Launcher, also based on PojavLauncher. It was archived by its owner on April 11, 2026 and succeeded by Zalith Launcher 2. Its control-layout format is the basis of the Zalith Controls 1 compatibility in this fork.

**License:** GPL-3.0

### [Starling](https://github.com/starling-client/starling): Android Rust-engine port

Starling, formerly Horizon Android, is an Android port of Horizon. It was co-founded by **JuanLuci** (founder of Starling) and **Vasysik** (founder of Horizon Android), and it is the upstream project for the Rust-engine work incorporated here.

**License:** MIT, for the project's original work. Dependencies keep their own licenses.

### [Horizon](https://github.com/horizon-rust/horizon): Rust game engine

Horizon is a from-scratch rewrite of Minecraft: Java Edition in Rust, founded by **Ludovic Marie** and built by the Horizon Team and its contributors. Starling is a fork of Horizon.

**License:** GNU LGPL, version 3 or later, for the project's original work. Code merged before Horizon moved away from MIT remains available under the MIT license.

### PojavLauncher and HMCL

Zalith Launcher 2 uses [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher) as its core launching engine. The original Zalith Launcher also used parts of [HMCL](https://github.com/HMCL-dev/HMCL) (GPL-3.0). Credit belongs to both projects' developers and contributors.

---

## Building from source

### Requirements (launcher)

- A recent version of Android Studio.
- Android SDK:
  - Minimum API level: **26**
  - Target API level: **35**
- **JDK 11**

### Build steps

```bash
git clone https://github.com/ZerythLauncher/Zeryth-Launcher.git
cd Zeryth-Launcher
```

The default branch is `Zeryth-Main`. Open the project in Android Studio, let Gradle sync, and build with the IDE.

### Requirements (Rust engine)

The Rust engine needs additional tooling. At the time of writing, Starling documents these requirements:

- Rust 1.90 or newer with the `aarch64-linux-android` target, and [cargo-ndk](https://github.com/bbqsrc/cargo-ndk)
- Android SDK build-tools 35.0.0, platform 36, and NDK r28c
- JDK 25 and Python 3.10 or newer

These can change. Check the "Build from source" section of the [Starling repository](https://github.com/starling-client/starling) for the current list.

---

## License and third-party notices

Zeryth is distributed under the **GNU General Public License, version 3.0 (GPL-3.0)**. See the [`LICENSE`](LICENSE) file for the full text.

Copyright © 2026 **Rami1l** for the original modifications and additions made in Zeryth Launcher. Copyright in upstream code remains with its respective authors.

This project contains or is derived from work associated with the following projects:

| Project | License |
| --- | --- |
| Zalith Launcher 2 | GPL-3.0, with additional terms |
| Zalith Launcher | GPL-3.0 |
| Starling | MIT (original work) |
| Horizon | LGPL-3.0-or-later (original work); earlier contributions under MIT |

Original copyright and license notices of third-party components must be retained. Components derived from Starling and Horizon keep their applicable MIT and LGPL notices. This README does not replace the license files and notices distributed with the source code.

### Additional terms stated by Zalith Launcher 2

Zalith Launcher 2 adds the following terms under Section 7 of GPL-3.0. They apply to modified versions such as this one:

1. **Name and labeling.** A modified version must be renamed so that it is distinguishable from the original. It must not include the name "ZalithLauncher" or the abbreviation "ZL", or a name similar enough to cause confusion. It must also clearly mark itself as an **unofficial modified version** on its launch screen or main interface.
2. **Copyright notices.** You must not remove the copyright notices displayed by the program.
3. **User Agreement and Privacy Policy.** These documents are proprietary to the Zalith Launcher project and are **not** covered by GPL-3.0. They ship only with official builds. Modified versions must not bundle, copy, or imitate them.

Zeryth uses a distinct name and does not present itself as an official Zalith Launcher release. Preserve all applicable upstream notices when redistributing or modifying this codebase, and check the upstream [license section](https://github.com/ZalithLauncher/ZalithLauncher2#-license) for the current wording of these terms.

---

## Open-source libraries

Zeryth inherits the open-source libraries used by Zalith Launcher 2. Notable examples include:

- LWJGL, Mesa, SDL3, sdl2-compat, ANGLE
- NG-GL4ES, MobileGlues, SimpleFPEWrapper
- MMKV, OpenNBT, OkHttp, Okio, Ktor, Gson
- Media3, Navigation 3, Coil
- Process Phoenix, Reorderable, StringFog, XZ for Java
- proxy-client-android, sora-editor, tm4e

Some of these are copyleft or have their own conditions, for example MobileGlues (LGPL-2.1), SimpleFPEWrapper and proxy-client-android (LGPL-3.0), sora-editor (LGPL-2.1), and tm4e (EPL-2.0). This list is not exhaustive. The Zalith Launcher 2 README keeps the full table of libraries, copyright holders, and licenses; consult it and the notices included in this repository for complete attribution.

---

## Contributing and reporting issues

Bug reports, suggestions, and pull requests are welcome. Before opening an issue, check whether it is specific to Zeryth or already present in an upstream project.

When reporting a bug, include:

- Your device and Android version.
- The Zeryth version or commit you are using.
- Whether you were using the standard launcher or the Rust engine.
- Steps to reproduce the problem and relevant logs.

**Issue tracker:** [Zeryth repository issues](https://github.com/ZerythLauncher/Zeryth-Launcher/issues)

When contributing code, keep pull requests focused on a single feature or fix, and document significant changes clearly.

---

## Disclaimer

Zeryth Launcher is an unofficial, independently maintained project. It is not an official Minecraft product and is not approved by or associated with Mojang Studios or Microsoft. It contains no Minecraft game files, assets, or proprietary Minecraft code. You are responsible for supplying and using your own legitimate copy of Minecraft: Java Edition, in accordance with the [Minecraft EULA](https://www.minecraft.net/en-us/eula).

The names and work of Zalith Launcher 2, Zalith Launcher, Starling, Horizon, PojavLauncher, HMCL, and their respective contributors are acknowledged here solely to identify the project's origins and dependencies. Their inclusion does not imply sponsorship, approval, or a formal partnership.

This software is provided as is, without warranty. Use it at your own risk.

---

## Credits

With appreciation to the people and communities whose work makes this project possible:

- **MovTery** and the **Zalith Launcher 2** contributors: launcher foundation and upstream development.
- The **Zalith Launcher** team: the original project and controls format.
- **JuanLuci** and **Vasysik**: Starling.
- **Ludovic Marie**, the **Horizon Team**, and the Horizon contributors: Horizon.
- The **PojavLauncher** and **HMCL** developers and contributors.
- All developers and maintainers of the open-source libraries and tools used by the upstream projects.

Zeryth is maintained independently by **Rami1l**. This fork exists to maintain and build upon the work above, not to take credit for it.

---

## Links

- **Zeryth source repository:** [GitHub](https://github.com/ZerythLauncher/Zeryth-Launcher)
- **Zalith Launcher 2:** [GitHub](https://github.com/ZalithLauncher/ZalithLauncher2)
- **Original Zalith Launcher (archived):** [GitHub](https://github.com/ZalithLauncher/ZalithLauncher)
- **Starling:** [GitHub](https://github.com/starling-client/starling)
- **Horizon:** [GitHub](https://github.com/horizon-rust/horizon) · [Website](https://playhorizon.dev)

---

<p align="center">
  <strong>Zeryth Launcher</strong><br />
  Independently maintained by <strong>Rami1l</strong>.<br />
  Built upon the work of its upstream projects and contributors.
</p>

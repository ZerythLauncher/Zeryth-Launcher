# Zeryth Launcher

> ⚠️ **UNOFFICIAL MODIFIED VERSION**

Zeryth Launcher is an unofficial fork of **Zalith Launcher 2**. This project is **not affiliated with or endorsed by** the Zalith Launcher developers, Mojang Studios, or Microsoft.

Built upon the solid foundation of Zalith Launcher 2, Zeryth Launcher aims to provide a refined Minecraft launcher for Android with new features, improved customization, performance enhancements, and a modern user experience. It runs Minecraft: Java Edition through the original ZL2 runtime, and additionally ships an embedded **Rust engine** (Starling/Sunrise) with its launcher areas rebuilt natively inside Zeryth's version manager.

---

# 📋 What's New In This Fork?

Zeryth Launcher inherits all features from **Zalith Launcher 2**. This section lists **only the major features, improvements, and changes made specifically for Zeryth Launcher.**

## Rust Engine (Starling/Sunrise)

- Embedded Rust engine (**Starling/Sunrise v0.9.2**), built from pinned upstream source with rustc 1.99.1 (matching upstream's build identity) and a small display-name patch ("Zeryth" instead of "Starling" in visible texts). See `docs/starling-update-checklist.md` for the update procedure.
- The engine's built-in launcher UI is stripped from the launch path: Rust instances launch **straight into the game** in an isolated `:game` process, and **Quit Game returns to Zeryth Launcher**.
- All former launcher areas live in the Rust instance's **version manager**, styled with Zeryth's own components:
  - **Mods (store)** — browse the Sunrise registry (icons, details, screenshots, versions), install with size/SHA-256 verification and revocation/refusal handling, install from HTTPS link, import files.
  - **Installed** — dedicated mod manager (enable toggles via `sunrise-mods.txt`, delete, import).
  - **Resource Packs / Shaders** — shared folders with the Java manager screens.
  - **Engine Settings** — Video / Launcher / Theme / Controls / Experimental / Diagnostics built with the exact Java settings cards, global settings search, and ZL2 sub-page animations. Defaults include the ZL2 monochrome theme and a config-repair pass for legacy configs.
- **Account federation**: Zeryth accounts (Microsoft / Ely.by) sync into the engine's sealed profile store at launch, and engine profiles can be imported back into Zeryth accounts.
- Native mod store libraries load in-engine (identity pinned to upstream commit + rustc 1.99.1); compiled native builds keep the engine's own loading guards.
- CI: patched engine libs are cached by pin+patch hash for fast repeat builds; dispatching with `build_engine_source=false` falls back to the SHA-256-verified official release libraries.

## 🚧 Planned Features

- [x] Built-In File Manager
- [x] Ely.by Login Option
- [x] Built-In Mobile Glues and Kopper Zink Renderer (plus SimpleFPEWrapper)
- [x] Built-In Video Player
- [x] Zalith Launcher 1 Controls Support
- [ ] Crash Doctor — plain-language crash/mod-failure diagnosis on next launch, with one-tap fixes (driver fallback, mod update/disable, memory-saving settings)
- [ ] ZL2-only engine features — small patches shipped in our engine build (Back-to-Zeryth pause button, baked-in ZL2 default theme, live engine logs in Zeryth's log viewer)
- [ ] Instance Playsets — shareable snapshots of a whole instance (mods, packs, options, touch, theme) with hash-verified restore from the registry
- [ ] Mod Conflict Doctor — pre-launch analysis of the installed mod set (duplicate ids, namespace/keybind collisions, version/API mismatches) with suggested disables
- [ ] Session Dashboard — last-session FPS graph, crash summary, failed-mod list, and one-tap bug-report bundles (ZL2 + engine logs, secrets redacted)
- [ ] Registry Auto-Update — per-instance store mod updates when the registry index changes, with rollback backups
- [ ] Cross-Engine Controls Studio — convert layouts between Zalith Controls and Sunrise touch presets, and auto-generate buttons from mod keybinds
- [ ] Pack & Shader Previews — resource-pack texture previews and `.sshader` option editing inside Zeryth before enabling in-game
- [ ] Built-In Screen Recorder
- [ ] Customizable Main Screen Mode
- [ ] Version Profile System
- [ ] Zalith Launcher 1 Controls Editor

> More features will be added as development continues.

---

# 🔗 Upstream Projects

Zeryth Launcher is based on the work of the following open-source projects:

### Primary Upstream
- Zalith Launcher 2

Repository:
https://github.com/ZalithLauncher/ZalithLauncher2

**License:** GPL-3.0

### Rust Engine
- Starling / Sunrise (pinned v0.9.2, built from source in CI)

Repository:
https://github.com/starling-client/starling

**License:** PolyForm Shield 1.0 + Sunrise Additional Terms (upstream). Zeryth Launcher remains GPL-3.0; engine components retain their upstream licensing and attribution terms.

If you're looking for the original experience, please consider supporting the upstream project.

---

# 🌐 Language & Translation Support

Zeryth Launcher currently inherits translations from Zalith Launcher 2.

Translation improvements are welcome through pull requests.

---

# 📦 Build Instructions (For Developers)

## Requirements

- Android Studio (latest recommended) or a JDK 21 toolchain for Gradle
- Android SDK
  - Minimum API Level: 26
  - Target API Level: 34
  - Compile SDK: 37
- Java source compatibility: 17
- For the Rust engine source build (CI default): Rust **1.99.1** (pinned, matching upstream), Android NDK 28.2.13676358, `cargo-ndk`

## Build Steps

```bash
git clone https://github.com/ZerythLauncher/Zeryth-Launcher.git
```

Open the project in Android Studio and build normally, or use CI (`.github/workflows/`) — push builds produce Release APKs; the engine libraries are built from the pinned Starling source (patched display name, libs cached between runs) with an official-libs fallback via the `build_engine_source` workflow input. See `docs/starling-update-checklist.md` before bumping the engine pin.

---

# 📜 License

Copyright © 2026 **Rami1l**

Licensed under the **GNU General Public License v3.0 (GPL-3.0)**.

This project contains source code derived from:

- Zalith Launcher 2
- Starling/Sunrise (Rust engine, built from pinned upstream source)

All modifications remain licensed under GPL-3.0 (engine components retain their upstream licenses — Starling/Sunrise under PolyForm Shield 1.0 + Sunrise Additional Terms, which require attribution; see upstream `LICENSES/`).

See the included `LICENSE` file for the complete license.

---

# 📚 Open Source Libraries & Licenses

Zeryth Launcher inherits numerous open-source libraries from its upstream projects, including:

- PojavLauncher
- HMCL
- OpenJDK
- LWJGL
- Mesa
- GL4ES
- SDL
- CommonMark
- Starling/Sunrise Rust engine and crates

Please refer to the upstream projects for the complete list of libraries and their respective licenses.

---

# 🤝 Contributing

Contributions are welcome!

Before contributing:

1. Check existing issues and pull requests.
2. Follow the project's coding style.
3. Keep pull requests focused on a single feature or fix.
4. Document significant changes clearly.

---

# ⚠️ Support & Disclaimer

- This is an **unofficial community fork**.
- Official support should be requested from the upstream Zalith Launcher projects.
- Please report bugs through this repository's issue tracker.
- Use this software at your own risk.
- Zeryth Launcher is **not affiliated with Mojang Studios, Microsoft, or Zalith Launcher 2.**

Minecraft is a trademark of Mojang Studios.

---

# 🔒 Security & Privacy

- Download releases only from the official Zeryth Launcher repository.
- Be cautious of unofficial mirrors or modified APKs.
- Report security issues responsibly through GitHub Issues.

---

# ❤️ Credits

Zeryth Launcher would not exist without the incredible work of the open-source community.

Special thanks to:

- Zalith Launcher 2 Developers
- Zalith Launcher Team
- Starling contributors — JuanLuci (Starling, formerly Horizon Android) and Vasysik
- Sunrise/Horizon contributors — Ludovic Marie and the Sunrise/Horizon contributors
- PojavLauncher Developers
- HMCL Developers
- OpenJDK Contributors
- LWJGL Developers
- Mesa Team
- GL4ES Developers
- SDL Developers
- Every contributor to the Minecraft Android launcher ecosystem

Thank you for making Minecraft on Android possible.

---

# 🔗 Contact & Links

**Zeryth Launcher**
https://github.com/ZerythLauncher/Zeryth-Launcher

**Primary Upstream (Zalith Launcher 2)**
https://github.com/ZalithLauncher/ZalithLauncher2

---

**Zeryth Launcher** is an independent community fork created to extend and improve the Zalith Launcher experience while respecting and preserving the work of its upstream projects.

Made with ❤️ by **Rami1l**

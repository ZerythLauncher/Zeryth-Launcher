# Zeryth Launcher

> ⚠️ **UNOFFICIAL MODIFIED VERSION**

**Zeryth Launcher** is an unofficial fork of **Zalith Launcher 2** for Android, with Zalith Controls 1 support, a built-in controls editor, and a Rust engine.

This project is **not affiliated with or endorsed by** the Zalith Launcher team, Mojang Studios, or Microsoft. Fork developer: **Rami1l**.

---

# 📋 Features

Zeryth Launcher inherits all features from **Zalith Launcher 2**. This section lists **only what is added in this fork.**

- [x] Zalith Controls 1 Support and a Built-In Editor for Them
- [x] Rust Engine with Zalith Controls 2 and 1 Support, MCPE Touch Controls, Mods via Compiling, and a Built-In Mod Store

---

# 🦀 Rust Engine

Zeryth Launcher includes a separate **Rust engine** alongside the standard launcher.

- Supports **Zalith Controls 1** and **Zalith Controls 2** layouts
- **MCPE-style touch controls** (Rust engine only)
- **Mods via compiling**: mods are compiled to run on the engine
- **Built-in mod store** for browsing and installing Rust engine mods

> MCPE touch controls and the mod store only work with the Rust engine, not the regular launcher.

You need your own legally obtained copy of Minecraft: Java Edition. This project does not include any Minecraft files.

---

# 🔗 Upstream Projects

### Zalith Launcher 2 (launcher base)
https://github.com/ZalithLauncher/ZalithLauncher2

Developed by **MovTery** and the Zalith Launcher contributors. Uses PojavLauncher as its core launching engine, with a UI built on Jetpack Compose and Material Design 3.

**License:** GPL-3.0

### ZalithLauncher (Zalith 1, controls format)
https://github.com/ZalithLauncher/ZalithLauncher

The original Zalith Launcher, whose control layouts Zeryth supports. A separate project from Zalith Launcher 2.

### Starling (Rust engine source)
https://github.com/starling-client/starling

The Android port of Horizon, by its co-founders **JuanLuci** and **Vasysik**.

**License:** MIT

### Horizon (the game Starling is built on)
https://github.com/horizon-rust/horizon

A rewrite of Minecraft: Java Edition in Rust, by **Ludovic Marie** and the Horizon contributors.

**License:** MIT

---

# 📦 Build Instructions

## Requirements

- Android Studio (recent version)
- Android SDK
  - Minimum API Level: 26
  - Target API Level: 35
- JDK 11

The Rust engine has its own build requirements (Rust toolchain and Android NDK). See the [Starling repository](https://github.com/starling-client/starling) for details.

## Build Steps

```bash
git clone https://github.com/ZerythLauncher/Zeryth-Launcher.git
```

Open the project in Android Studio and build.

---

# 📜 License

Copyright © 2026 **Rami1l**

Licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See `LICENSE`.

This project is derived from:

- Zalith Launcher 2 (GPL-3.0)
- Starling (MIT)
- Horizon (MIT)

Components derived from Starling and Horizon keep their original MIT copyright notices.

### Additional terms from Zalith Launcher 2 (GPLv3 Section 7)

1. Modified versions must not use the name "ZalithLauncher" or its abbreviation "ZL", or any name close enough to cause confusion.
2. Modified versions must clearly state in the app that they are an **unofficial modified version**.
3. Original copyright notices must not be removed.

---

# 📚 Open Source Libraries

Zeryth Launcher inherits the libraries used by Zalith Launcher 2, including:

- LWJGL
- Mesa
- MMKV
- NBT
- NG-GL4ES
- OkHttp
- Media3
- Navigation 3
- Process Phoenix
- Reorderable
- StringFog
- XZ for Java
- proxy-client-android

The full list with copyright notices and licenses is in the [Zalith Launcher 2 README](https://github.com/ZalithLauncher/ZalithLauncher2#-license).

---

# 🤝 Contributing

Bug reports, ideas and pull requests are welcome. When reporting a bug, include your device, Android version and logs.

- Issues: https://github.com/ZerythLauncher/Zeryth-Launcher/issues

---

# ⚠️ Disclaimer

Zeryth Launcher is not an official Minecraft product. It is not approved by or associated with Mojang or Microsoft, and it contains no Minecraft code, assets or game files.

---

# ❤️ Credits

- **MovTery** and the Zalith Launcher 2 contributors
- The ZalithLauncher (Zalith 1) team
- **JuanLuci** and **Vasysik**, developers of Starling
- **Ludovic Marie** and the Horizon contributors
- The PojavLauncher developers

---

# 🔗 Links

**Zeryth Launcher:** https://github.com/ZerythLauncher/Zeryth-Launcher
**Zalith Launcher 2:** https://github.com/ZalithLauncher/ZalithLauncher2
**Starling:** https://github.com/starling-client/starling

Made with ❤️ by **Rami1l**

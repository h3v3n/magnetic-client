# Magnetic Ecosystem — Client & Launcher

High-performance **Fabric PvP Client** and **Tauri + Rust Desktop Launcher** for modern Minecraft (`26.1.2` & `26.3`), built around a clean **Obsidian Liquid Glass** UI, minimal memory overhead, and ~**580–600 FPS** real-world gameplay performance (compared to ~200 FPS in Lunar Client on equivalent hardware).

---

## Key Highlights

### Performance First (~580–600 FPS vs ~200 FPS in Lunar Client)
* **Zero Electron / Chromium bloat:** Magnetic Launcher is written in **Rust + Tauri v2** (~14 MB release binary) instead of Electron, leaving CPU and RAM free for the game.
* **Lightweight Client Architecture:** Written directly on **Fabric + Java 25** with custom batched `GuiElementRenderState` rendering, analytical SDF 9-slice rounded corners, and a lazy-initialized **Dual-Kawase** blur pipeline — no heavy Swing/AWT/Polyfrost UI layers.
* **Curated Optimization Stack:** Built-in one-click Modrinth synchronization installs and configures compatible releases of **Sodium**, **Sodium Extra**, **Reese's Sodium Options**, **Iris**, **Lithium**, **FerriteCore**, **ImmediatelyFast**, **EntityCulling**, **MoreCulling**, **C2ME**, **ModernFix**, **Noisium**, **BadOptimizations**, **ThreadTweak**, and **Dynamic FPS**.

### Supported Minecraft Versions
| Version | Status | Notes |
| --- | --- | --- |
| **Minecraft `26.1.2` (Fabric)** | **Default** | Primary PvP profile with GLFW keybind normalization, full Dual-Kawase Liquid Glass HUD/menus, and bundled optimization mods |
| **Minecraft `26.3` (Fabric)** | Supported | Secondary profile built from shared `src/client` + versioned `src/client_26_3` compatibility layer |

### Core Features
* **Embedded Zero-Download Client JARs:** Both `magnetic-reworked-26.1.2.jar` and `magnetic-reworked-26.3.jar` are bundled inside `launcher/src-tauri` (`include_bytes!` + Tauri `bundle.resources`) and automatically unpacked into the active profile's `mods/` directory on launch (verified via SHA-256 / SHA-1).
* **Obsidian Liquid Glass Client UI:** Analytical SDF shaders (`rounded_glass.vsh` / `.fsh`) + real-time subtle/strong Dual-Kawase blur (`MagneticBlurRenderer`) + 180 ms exponential motion (`MotionEngine`) with automatic Iris Shaders fallback guards.
* **Modular Client Suite (`Right Shift`):**
  * **HUD Editor & Widgets:** Armor Status, Potion Effects, Coordinates + Nether converter, Biome, Boss Bar, Combo Counter, CPS histogram, Custom Image/Text, Day Counter, Direction Compass, Keystrokes, Mouse Strokes, Ping/Server, Player Skin Preview, Scoreboard, Screenshot Preview + clipboard copy, System Telemetry (FPS/RAM/CPU/GPU), Clock, Media Player controls.
  * **Visual, PvP & QoL:** Waypoints (3D beams + auto-death), Loot Beams, Custom Hitboxes, Block Highlight, Dynamic Lights, Item Physics, Nametags, Low Fire & Overlays, Time/Weather Changer, Fullbright, Color Saturation, Particles Multiplier, Smooth Sneak & 1.7 Animations, Modern Blurred Hotbar/Inventory, Custom Crosshair, Damage Tint, Shield Status, Freelook, Smooth Zoom, FOV Changer, Toggle Sprint, Chat Visuals (`[xN]` stacking + copy), Autotext Macros, Confirm Disconnect, Custom Biome/Dimension `.ogg` Music.
* **Launcher Capabilities:** Microsoft OAuth (device code) & Offline accounts, interactive 3D skin & cosmetics stage (`skinview3d`), Cosmetica API integration & local cape import, Modrinth browser + pack snapshot creator, live bidirectional `bridge.json` sync with the running client, and built-in English (`en_US`, default) / Polish (`pl_PL`) localization in both Launcher and Client.

---

## Architecture

```text
magnetic-ecosystem/
├── client/                         # Multi-version Fabric mod (Java 25)
│   ├── versions/                   # Version profiles (26.1.2.properties, 26.3.properties)
│   └── src/
│       ├── main/                   # Shared common entrypoint & LauncherBridge IPC
│       ├── client/                 # Version-agnostic HUD, modules, UI, i18n, music, waypoints
│       ├── client_26_1_2/          # MC 26.1.2 Mixins, Render2D, Dual-Kawase Blur, GLFW compat
│       └── client_26_3/            # MC 26.3 Mixins, Render2D, Dual-Kawase Blur, SDL compat
├── launcher/                       # Desktop Launcher (TypeScript/Vite + Rust/Tauri v2)
│   ├── src/                        # UI views, skinview3d stage, i18n (en_US / pl_PL)
│   └── src-tauri/
│       ├── embedded/               # Compile-time embedded magnetic-reworked-*.jar
│       ├── resources/              # Tauri bundle.resources client JARs
│       └── src/                    # Installer, Modrinth, Runner, Auth, Cosmetics, Config, Bridge
├── .github/workflows/release.yml   # CI/CD: builds 26.1.2 & 26.3 JARs -> Windows NSIS .exe + Linux
├── build-all.sh                    # Local build helper (client JARs + launcher binary)
└── build-release.sh                # Full Linux release + AppImage + dist/ helper
```

All user data (profiles, shared Mojang assets & libraries, accounts, cosmetics, and `bridge.json`) is stored dynamically inside `~/.magnetic-client/` (`%USERPROFILE%\.magnetic-client\` on Windows) resolved via `directories::BaseDirs`.

---

## Installation

### End Users (Windows & Linux Releases)
1. Download the latest installer from **GitHub Releases**:
   * **Windows:** `Magnetic Launcher_<version>_x64-setup.exe` (NSIS installer — runs without external dependencies and auto-installs WebView2 bootstrapper if needed).
   * **Linux:** `.AppImage`, `.deb`, or standalone `magnetic-launcher` binary.
2. Ensure **Java 25+** (e.g. Eclipse Temurin 25 or Microsoft OpenJDK 25) is installed; the launcher detects it automatically across `JAVA_HOME`, standard system directories, and `PATH`.
3. Launch **Magnetic Launcher**, add an account (Microsoft or Offline), and click **Play** on the default **Magnetic `26.1.2` Fabric** profile (or switch to **`26.3`**).

---

## Building from Source

### Prerequisites
* **Java 25 JDK**
* **Node.js 20+** and **npm**
* **Rust toolchain** (`rustup` / `cargo`)
* Platform prerequisites for [Tauri v2](https://v2.tauri.app/start/prerequisites/) (WebView2 + MSVC Build Tools on Windows; `libwebkit2gtk-4.1-dev` / `libssl-dev` / `libgtk-3-dev` on Ubuntu/Debian)

### 1. Build Both Client JARs (`26.1.2` & `26.3`)
```bash
cd client
./gradlew build -PmcVersion=26.1.2 --no-daemon
./gradlew build -PmcVersion=26.3 --no-daemon
```
Outputs are written to `client/build/libs/magnetic-reworked-26.1.2.jar` and `client/build/libs/magnetic-reworked-26.3.jar`.

### 2. Sync JARs & Build Launcher
```bash
# From repository root (Linux/macOS):
./build-all.sh
```
Or manually:
1. Copy `client/build/libs/magnetic-reworked-26.1.2.jar` and `magnetic-reworked-26.3.jar` into `launcher/src-tauri/embedded/` and `launcher/src-tauri/resources/` (plus `magnetic-reworked.jar` as a copy of `26.1.2`).
2. Build the launcher:
   ```bash
   cd launcher
   npm ci
   npm run build
   npx tauri build
   ```

---

## Automated Releases (GitHub Actions)

Pushing a version tag (e.g. `git tag v0.1.0 && git push origin v0.1.0`) or triggering **Build & Release** manually via `workflow_dispatch` runs [.github/workflows/release.yml](.github/workflows/release.yml):
1. **`build-client` (`ubuntu-latest`, Java 25):** Compiles both `magnetic-reworked-26.1.2.jar` and `magnetic-reworked-26.3.jar` and uploads them as workflow artifacts.
2. **`build-windows` (`windows-latest`):** Downloads both JAR artifacts into `launcher/src-tauri/embedded/` & `resources/`, builds the native **Windows NSIS `.exe` installer** (`tauri-apps/tauri-action` / `npx tauri build --bundles nsis`), and publishes release assets.
3. **`build-linux` (`ubuntu-latest`):** Downloads both JAR artifacts, builds `.deb` and `.AppImage` packages (with native binary fallback), and uploads them alongside the Windows installer.

# CPUC — Crystal PvP Utility Client

> **100% legit, frosted-glass Crystal PvP utility client for Minecraft 26.2 (Fabric) — with Sodium bundled out of the box.**

![Status](https://img.shields.io/badge/Stage-Alpha%20v0.4.1-00E5CC?style=flat-square)
![Minecraft](https://img.shields.io/badge/Minecraft-26.2%20Fabric-3B82F6?style=flat-square)
![Java](https://img.shields.io/badge/Java-25-F59E0B?style=flat-square)
![Sodium](https://img.shields.io/badge/Sodium-0.9.4%20Bundled-10B981?style=flat-square)
![License](https://img.shields.io/badge/License-All%20Rights%20Reserved-EF4444?style=flat-square)

CPUC is a modern, **zero-cheat / zero-macro** Crystal PvP client built natively for **Minecraft 26.2** using custom Blaze3D `#version 330` SDF & Dual-Kawase frosted-glass shaders (`~0.03 ms` GPU cost), **52 legit PvP modules**, an **Interactive Visual Keyboard** that rebinds both Vanilla & Multi-Action CPUC controls, and a built-in **1-Click Walled CPvP Practice Arena** for Quick Anchoring & Double-Handing.

---

## Screenshots

| Title Screen & First-Boot Guide | Frosted-Glass ClickGUI |
| :---: | :---: |
| ![First-Boot Tutorial](docs/screenshots/tutorial.png) | ![ClickGUI Aurora](docs/screenshots/clickgui.png) |

| Interactive Visual Keyboard | Training Lab & Built-in Guide |
| :---: | :---: |
| ![Visual Keyboard](docs/screenshots/visual_keyboard.png) | ![Training Lab](docs/screenshots/training_lab.png) |

| Live Walled CPvP Practice Arena |
| :---: |
| ![In-Game Practice Arena](docs/screenshots/practice_arena.png) |

---

## Core Features

### Frosted-Glass UI & Menus
- **Custom Prismatic Precision Screens**: Custom frosted-glass **Title**, **Pause**, **Multiplayer** (opens on **Featured PvP** first — PvPHQ, Hypixel, MCPvP Club, PvP Legacy, Minemen, Hoplite — and remembers your last tab), **Singleplayer** (with 1-click **`⚡ CPvP Practice`**), and **Loading / Connecting / Progress** overlays.
- **Full Keyboard Navigation**: Navigate every CPUC menu mouseless with **`Tab`**, Arrow keys, `Enter`, and `Esc`.
- **Theme Studio & Profiles**: 10 handcrafted presets + custom HSV color picker + compact `CPUC1:` share codes for instant config sharing.
- **First-Boot Skippable Tutorial**: Quick 4-step walkthrough on first launch (skippable anytime via `Skip` or `Esc`, replayable via `? Guide`).

### Interactive Visual Keyboard & Multi-Action Keybinds
- **Direct Vanilla Key Rebinding**: Click any key or mouse button (`LMB`–`MB5`) in **ClickGUI → Keybinds** → `+ Add Action` → **`Vanilla Key`** to bind controls like `X → Hotbar Slot 9`, `Swap Offhand`, `Sprint`, or unbind existing vanilla keys directly.
- **Multi-Action CPUC Binds**: Stack multiple CPUC actions (Toggle/Enable/Disable modules, switch themes/profiles, or start training drills) onto a single key with Toggle or Hold mode.

### Focused 2-Mode CPvP Training & 1-Click Practice Arena
- **Quick Anchoring**: Free-flow Respawn Anchor speed tracker (`Place → Charge → Detonate`) with split ms (`P→C`, `C→D`), rolling average, `S+`/`S`/`A`/`B` grades, PB tracking, and non-blocking Wasted Glowstone warnings.
- **Quick Toteming**:
  - **Offhand Re-Totem**: Real Auto-Pop in Practice World (plus live fight stopwatch & Anywhere Flash Drill) timing until a fresh Totem is actually back in your offhand (`F`-swap, inventory hover+`F`, or drag).
  - **Double-Handing**: Rapid pop cadence (`1.2–2.4s` primary + **`0.25–0.45s`** follow-up 2nd pop + configurable `0.5x–2.0x` Speed slider) training hotbar Totem hotkey survival.
  - **Escalating Speed**: Pops speed up with every clean rep in your streak.
- **Indestructible 33×33 Walled Practice Arena (`Singleplayer → ⚡ CPvP Practice`)**:
  - Enclosed Obsidian & Reinforced Deepslate duel box (100% blast-proof against Anchors & Crystals).
  - **Moving Target Bot (`Strafe` / `Stand` / `Off`)**: `Strafe` carries a Netherite Sword, circles/jumps at 3–5 blocks, and rushes in for light knockback taps; `Stand` keeps full knockback/hit-crystal physics (`NoAI=false`).
  - **Hotbar-Safe Auto-Restock**: Only stocks consumables & spare Totems in your **main inventory (`9–35`)** while alive and restores your hotbar on death/respawn (with **`Save Kit`** to save your personal 9-slot layout).

### Combat HUD, Clarity & PvP Polish
- **18 Draggable & Resizable HUD Widgets**: Totem Pop Counter, Crystal Supply, Armor Durability, Target HUD, AppleSkin-style **Saturation HUD**, Potion Effects, Cooldowns, Keystrokes & CPS, Toggle Sprint, Attack Reach & Combo, Coords & Compass, Scoreboard, Bossbar, Inventory Preview, Mini-Map Radar, Telemetry Pills, and Training overlays — all with magnetic snap corner-merging.
- **Clarity & Visuals**: 12-style pixel-crisp **Custom Crosshair** (with live Day/Night preview), **Lower In-World 3D Ground Fire** (`y = 8.5`), Low Fire Overlay, Low Shield, Clean Totem Overlay, Particle Cleaner, Fullbright, Time/Weather, Fog Cleaner, Custom Hitboxes, Crystal Visuals, Hit Color, Block Outline, Smooth Zoom (with instant sensitivity restore), Freelook, SnapLook, and Clean First-Boot PvP Defaults (**Damage Tilt `0%`**, **HurtCam `0.0x`**, **FOV Effects `20%`**, **View Bobbing `OFF`**).
- **Sodium Bundled**: Ships unmodified **Sodium `0.9.4-beta.1+mc26.2`** via Fabric Jar-in-Jar for smooth high-FPS gameplay out of the box (if you install a newer Sodium manually in `mods/`, Fabric Loader automatically uses the newer version).

---

## Installation

### Requirements
- **Minecraft**: `26.2`
- **Mod Loader**: Fabric Loader `0.19.3+`
- **Java**: Java `25`
- **Required Dependency**: [Fabric API `0.145.1+` for MC 26.2](https://modrinth.com/mod/fabric-api)

### Steps
1. Download the latest `cpuc-*.jar` from [**Releases**](https://github.com/leaper1150/cpuc/releases).
2. Drop **CPUC** and **Fabric API** into your Minecraft `26.2` `mods/` folder *(Sodium is already bundled inside CPUC!)*.
3. Launch Minecraft — press **`Right Shift`** for ClickGUI or **`Right Control`** for HUD Editor.

---

## Default Controls

| Key | Action |
| :--- | :--- |
| **`Right Shift`** | Open ClickGUI |
| **`Right Control`** | Open HUD Layout Editor |
| **`C`** *(Hold)* | Smooth Zoom (+ scroll wheel to adjust depth) |
| **`Left Alt`** *(Hold)* | Freelook |
| **`V`** *(Hold)* | SnapLook (180° rear glance) |
| **`Tab` / Arrows** | Mouseless menu navigation |
| **`/cpuc train`** | Singleplayer Practice Arena commands (`anchor`, `totem`, `doublehand`, `bot`, `autopop`, `restock`, `savekit`, `reset`) |

---

## License & Third-Party Credits

### CPUC License
Copyright © 2026 **Leaper1150**. **All Rights Reserved.**
- You may download and play unmodified official releases of CPUC for personal, non-commercial use.
- Modpacks on official platforms may include CPUC **only by linking** to official releases on `https://github.com/leaper1150/cpuc` with credit to **Leaper1150**.
- **Redistributing, re-uploading, mirroring, or distributing modified builds without written permission from Leaper1150 is prohibited.**
- See [`LICENSE`](LICENSE) for full terms.

### Bundled Third-Party Software (Separate Licenses)
CPUC's license does **not** restrict or sublicense any third-party components. All bundled software retains its original license:
- **Sodium** (`0.9.4-beta.1+mc26.2`) by JellySquid & CaffeineMC — licensed under [**PolyForm Shield License 1.0.0**](https://polyformproject.org/licenses/shield/1.0.0) (verbatim copy included in [`LICENSES/SODIUM_LICENSE.md`](LICENSES/SODIUM_LICENSE.md); source: https://github.com/CaffeineMC/sodium).
- **RaphiMC MinecraftAuth** — Apache License 2.0.
- **Space Grotesk, Inter, JetBrains Mono** — SIL Open Font License 1.1.
- See [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md) for complete attributions.

*Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.*

# CPUC

![Status](https://img.shields.io/badge/Stage-Alpha%20v0.4.2-00E5CC?style=flat-square)
![Minecraft](https://img.shields.io/badge/Minecraft-26.2%20Fabric-3B82F6?style=flat-square)
![Java](https://img.shields.io/badge/Java-25-F59E0B?style=flat-square)
![Sodium](https://img.shields.io/badge/Sodium-0.9.4%20Included-10B981?style=flat-square)

A legit Crystal PvP utility client for Minecraft 26.2 (Fabric). Sodium is already included in the jar so you don't need to download it separately.

Still in alpha (`v0.4.2-alpha`). Everything in here is legit (HUDs, visuals, keybinds, training modes, and QoL stuff) with no cheats or macros.

## Screenshots

| First-Boot Guide | Mod Menu |
| :---: | :---: |
| ![First-Boot Guide](docs/screenshots/tutorial.png) | ![Mod Menu](docs/screenshots/clickgui.png) |

| Visual Keyboard | Training Tab |
| :---: | :---: |
| ![Visual Keyboard](docs/screenshots/visual_keyboard.png) | ![Training Tab](docs/screenshots/training_lab.png) |

| Practice Arena |
| :---: |
| ![Practice Arena](docs/screenshots/practice_arena.png) |

## What's in it

### Menus & Customization
- Custom Title, Pause, Multiplayer, Singleplayer, and Loading screens.
- Multiplayer opens on Featured servers first (PvPHQ, Hypixel, MCPvP Club, PvP Legacy, Minemen, Hoplite) and remembers whichever tab you used last.
- Full keyboard navigation in menus with `Tab`, arrow keys, `Enter`, and `Esc`.
- 10 theme presets + custom color picker, and profile share codes (`CPUC1:`) if you want to send your config to someone.
- Skippable guide on first launch.

### Visual Keyboard & Keybinds
- Open the Keybinds tab to see a full keyboard and mouse layout (`LMB`-`MB5`).
- Click any key and bind it directly to vanilla Minecraft controls (like `X` to Hotbar Slot 9, Swap Offhand, Sprint, etc.) or unbind existing vanilla keys.
- You can also bind one key to trigger multiple CPUC actions at once (toggle/enable/disable mods, switch themes/profiles, or start training).

### Training & Practice Arena
Click **Singleplayer -> CPvP Practice** to jump into a walled obsidian arena built for practicing.
- **Quick Anchoring**: Automatically times your Place -> Charge -> Detonate speed with split ms, grades, PB tracking, and a warning if you double-click glowstone.
- **Offhand Re-Totem**: Pops your offhand totem and times how fast you put a fresh one back in your offhand (`F` swap or inventory hover + `F`).
- **Double-Handing**: Separate mode that keeps your offhand stocked between reps and fires a fast second pop (`0.25-0.45s` later) so you can practice hotkeying to a hotbar totem in time. Has a speed slider too.
- **Escalating Mode**: Pops get faster as your streak goes up.
- **Target Bot**: `Strafe` mode moves around, jumps, and occasionally rushes in with a sword. `Stand` mode stays in place with normal knockback physics so you can hit-crystal it. Or turn it `Off`.
- **Auto-Restock**: Refills supplies and spare totems in your main inventory while you're alive without messing with your hotbar, then restores your hotbar when you die. Use `Save Kit` to save your own hotbar layout.

### HUD & Visuals
- 18 draggable and resizable HUD widgets: Totem Pop Counter, Crystal Supply, Armor Durability, Target HUD, Saturation HUD (AppleSkin style), Potion Effects, Cooldowns, Keystrokes & CPS, Toggle Sprint, Reach & Combo, Coords & Compass, Scoreboard, Bossbar, Inventory Preview, Minimap, FPS/Ping pills, and Training timers.
- Custom crosshair with 12 styles and a live day/night preview.
- Lower ground fire texture so burning floors don't block your screen.
- Low fire overlay, low shield, clean totem pop overlay, particle cleaner, fullbright, time/weather changer, fog cleaner, custom hitboxes, crystal visuals, hit color, block outline, smooth zoom, freelook, and snaplook.
- On first boot, damage tilt is set to 0%, view bobbing is turned off, and FOV effects are lowered to 20% (you can change them back in Settings anytime).

## Install

You need:
- Minecraft **26.2**
- **Fabric Loader** `0.19.3+`
- **Java 25**
- **[Fabric API](https://modrinth.com/mod/fabric-api)** `0.145.1+` for MC 26.2

Steps:
1. Grab the latest jar from [Releases](https://github.com/leaper1150/cpuc/releases).
2. Drop CPUC and Fabric API into your `mods` folder. Sodium is already inside CPUC (if you already have a newer version of Sodium in `mods`, Fabric will just use the newer one).
3. Launch the game. Press `Right Shift` for the mod menu or `Right Control` to move HUD elements around.

## Controls

| Key | What it does |
| :--- | :--- |
| `Right Shift` | Mod menu |
| `Right Control` | HUD editor |
| `C` (hold) | Zoom (scroll wheel changes zoom level) |
| `Left Alt` (hold) | Freelook |
| `V` (hold) | SnapLook (180 look behind) |
| `Tab` / Arrows | Move around menus without a mouse |
| `/cpuc train` | Practice arena commands (`anchor`, `totem`, `doublehand`, `bot`, `autopop`, `restock`, `savekit`, `reset`) |

## Credits & Third-Party Licenses

CPUC's license is in the [`LICENSE`](LICENSE) tab. Third-party mods and libraries keep their own licenses:

- **[Sodium](https://github.com/CaffeineMC/sodium)** (`0.9.4-beta.1+mc26.2`) by JellySquid and CaffeineMC contributors. Included unmodified via Fabric Jar-in-Jar under the [PolyForm Shield License 1.0.0](https://polyformproject.org/licenses/shield/1.0.0) (copy in [`LICENSES/SODIUM_LICENSE.md`](LICENSES/SODIUM_LICENSE.md)).
- **[RaphiMC MinecraftAuth](https://github.com/RaphiMC/MinecraftAuth)** (Apache 2.0)
- **[Fabric Loader & Fabric API](https://fabricmc.net/)** (Apache 2.0)
- **Fonts**: [Space Grotesk](https://github.com/floriankarsten/space-grotesk), [Inter](https://github.com/rsms/inter), and [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) (SIL OFL 1.1)
- More details in [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

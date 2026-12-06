# Third-Party Licenses & Attributions

CPUC's own restrictive `All Rights Reserved` license applies **only** to CPUC's original code, shaders, UI, and assets. All bundled and dependent third-party components remain strictly governed by their own licenses below, with zero relicensing or sublicensing:

---

## Bundled Components (Included in the CPUC JAR)

1. **Sodium (`maven.modrinth:sodium:mc26.2-0.9.4-beta.1-fabric`)**
   - **Author**: JellySquid (jellysquid3) & CaffeineMC Contributors
   - **Homepage / Source**: https://github.com/CaffeineMC/sodium
   - **License**: **PolyForm Shield License 1.0.0** — https://polyformproject.org/licenses/shield/1.0.0
   - **Full License Text**: Included verbatim in [`LICENSES/SODIUM_LICENSE.md`](LICENSES/SODIUM_LICENSE.md) (and packaged inside `CPUC`'s JAR).
   - **Compliance Note**: CPUC bundles unmodified Sodium via Fabric Jar-in-Jar solely to provide players high-FPS rendering out of the box. CPUC is a Crystal PvP utility/HUD/training client and does not compete with Sodium or CaffeineMC products.

2. **RaphiMC MinecraftAuth (`net.raphimc:MinecraftAuth`)**
   - **Source**: https://github.com/RaphiMC/MinecraftAuth
   - **License**: Apache License 2.0

3. **Bundled Typography Fonts**
   - **Space Grotesk** — SIL Open Font License 1.1 (https://github.com/floriankarsten/space-grotesk)
   - **Inter** — SIL Open Font License 1.1 (https://github.com/rsms/inter)
   - **JetBrains Mono** — SIL Open Font License 1.1 (https://github.com/JetBrains/JetBrainsMono)

---

## Runtime & Ecosystem Dependencies

- **Fabric Loader & Fabric API** — Apache License 2.0 (https://fabricmc.net/)
- **JOML** — MIT License (provided by Minecraft runtime)
- **Google Gson** — Apache License 2.0 (provided by Minecraft runtime)
- **LWJGL 3** — BSD 3-Clause License (provided by Minecraft runtime)

---

## Community Inspiration
- **Hitbox Plus** (MIT), **uku's Armor HUD** (MIT), **Marlow's Crystal Optimizer** (MIT), **AppleSkin** (Unlicense/Public Domain) — community Crystal PvP UX patterns and clean Fabric 26.2 compatibility conventions.

package dev.cpuc.engine.render;

/**
 * Semantic identifiers for CPUC's procedural vector/SDF icon library.
 * Each icon can also be hot-swapped via {@code <gameDir>/config/cpuc/assets/icons/<name>.png}.
 */
public enum IconId {
    HUD,
    COMBAT,
    VISUALS,
    CLARITY,
    ANIMATIONS,
    CAMERA,
    CHAT,
    SYSTEM,
    KEYBINDS,
    PROFILES,
    THEME,
    SEARCH,
    GEAR,
    LOCK,
    RESET,
    CLOSE,
    PIN,
    SHIELD,
    CRYSTAL,
    EYE,
    SUN,
    SOUND;

    public String overrideKey() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}

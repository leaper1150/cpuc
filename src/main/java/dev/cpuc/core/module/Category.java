package dev.cpuc.core.module;

/**
 * Primary module categories shown in CPUC's ClickGUI sidebar and command/search filters.
 */
public enum Category {
    HUD("HUD", "HUD // OVERLAYS", "hud"),
    COMBAT("Combat", "COMBAT // CPVP", "combat"),
    VISUALS("Visuals", "VISUALS // SHADERS", "visuals"),
    CLARITY("Clarity", "CLARITY // FOCUS", "clarity"),
    ANIMATIONS("Animations", "ANIMATIONS // MOTION", "animations"),
    CAMERA("Camera", "CAMERA // OPTICS", "camera"),
    CHAT_QOL("Chat & QoL", "CHAT & QOL // UTILITY", "chat_qol"),
    TRAINING("Training", "TRAINING // CPVP LAB", "crystal"),
    SYSTEM("System", "SYSTEM // CORE", "system");

    private final String displayName;
    private final String kicker;
    private final String iconKey;

    Category(String displayName, String kicker, String iconKey) {
        this.displayName = displayName;
        this.kicker = kicker;
        this.iconKey = iconKey;
    }

    public String displayName() {
        return displayName;
    }

    public String kicker() {
        return kicker;
    }

    public String iconKey() {
        return iconKey;
    }
}

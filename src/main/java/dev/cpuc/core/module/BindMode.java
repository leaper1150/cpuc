package dev.cpuc.core.module;

/**
 * Activation semantics for any CPUC keybind (global or module-bound).
 */
public enum BindMode {
    TOGGLE("Toggle"),
    HOLD("Hold");

    private final String displayName;

    BindMode(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}

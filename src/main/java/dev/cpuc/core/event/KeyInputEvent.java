package dev.cpuc.core.event;

/**
 * Dispatched on raw keyboard or mouse button press/release/repeat events from GLFW.
 */
public final class KeyInputEvent extends CancellableEvent {
    private final int keyCode;
    private final int scanCode;
    private final int action;
    private final int modifiers;
    private final boolean mouse;
    private final boolean screenOpen;

    public KeyInputEvent(int keyCode, int scanCode, int action, int modifiers, boolean mouse, boolean screenOpen) {
        this.keyCode = keyCode;
        this.scanCode = scanCode;
        this.action = action;
        this.modifiers = modifiers;
        this.mouse = mouse;
        this.screenOpen = screenOpen;
    }

    public int getKeyCode() {
        return keyCode;
    }

    public int getScanCode() {
        return scanCode;
    }

    public int getAction() {
        return action;
    }

    public int getModifiers() {
        return modifiers;
    }

    public boolean isMouse() {
        return mouse;
    }

    public boolean isScreenOpen() {
        return screenOpen;
    }
}

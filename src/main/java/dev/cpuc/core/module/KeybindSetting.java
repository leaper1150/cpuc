package dev.cpuc.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Objects;

/**
 * Keybind setting supporting GLFW keyboard codes (32..348), GLFW mouse buttons (0..7),
 * and {@link #UNBOUND} (-1), along with {@link BindMode#TOGGLE} / {@link BindMode#HOLD}.
 */
public final class KeybindSetting extends Setting<Integer> {
    public static final int UNBOUND = -1;
    public static final int MAX_MOUSE_BUTTON = 7;

    private final BindMode defaultBindMode;
    private BindMode bindMode;

    public KeybindSetting(String id, String name, String description, int defaultKeyCode, BindMode defaultBindMode) {
        super(id, name, description, sanitizeKey(defaultKeyCode));
        this.defaultBindMode = Objects.requireNonNull(defaultBindMode, "defaultBindMode");
        this.bindMode = this.defaultBindMode;
    }

    public KeybindSetting(String id, String name, int defaultKeyCode, BindMode defaultBindMode) {
        this(id, name, "", defaultKeyCode, defaultBindMode);
    }

    public KeybindSetting(String id, String name, int defaultKeyCode) {
        this(id, name, "", defaultKeyCode, BindMode.TOGGLE);
    }

    private static int sanitizeKey(int code) {
        return code < 0 ? UNBOUND : code;
    }

    @Override
    protected Integer sanitize(Integer candidate) {
        if (candidate == null) {
            return UNBOUND;
        }
        return sanitizeKey(candidate);
    }

    public int getKeyCode() {
        return get();
    }

    public boolean isBound() {
        return getKeyCode() != UNBOUND;
    }

    public boolean isMouseButton() {
        int code = getKeyCode();
        return code >= 0 && code <= MAX_MOUSE_BUTTON;
    }

    public void unbind() {
        set(UNBOUND);
    }

    public BindMode getBindMode() {
        return bindMode;
    }

    public BindMode getDefaultBindMode() {
        return defaultBindMode;
    }

    public void setBindMode(BindMode bindMode) {
        Objects.requireNonNull(bindMode, "bindMode");
        if (this.bindMode != bindMode) {
            this.bindMode = bindMode;
            notifyListeners(get());
        }
    }

    @Override
    public void reset() {
        boolean modeChanged = this.bindMode != this.defaultBindMode;
        this.bindMode = this.defaultBindMode;
        super.reset();
        if (modeChanged) {
            notifyListeners(get());
        }
    }

    @Override
    public JsonElement serialize() {
        JsonObject obj = new JsonObject();
        obj.addProperty("key", getKeyCode());
        obj.addProperty("mode", bindMode.name());
        return obj;
    }

    @Override
    public void deserialize(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return;
        }
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("key") && obj.get("key").isJsonPrimitive() && obj.get("key").getAsJsonPrimitive().isNumber()) {
                set(obj.get("key").getAsInt());
            }
            if (obj.has("mode") && obj.get("mode").isJsonPrimitive() && obj.get("mode").getAsJsonPrimitive().isString()) {
                try {
                    setBindMode(BindMode.valueOf(obj.get("mode").getAsString().trim().toUpperCase()));
                } catch (IllegalArgumentException ignored) {
                    // Preserve existing mode on unknown value
                }
            }
        } else if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            set(element.getAsInt());
        }
    }
}

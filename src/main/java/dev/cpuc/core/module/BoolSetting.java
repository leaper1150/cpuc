package dev.cpuc.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

public final class BoolSetting extends Setting<Boolean> {
    public BoolSetting(String id, String name, String description, boolean defaultValue) {
        super(id, name, description, defaultValue);
    }

    public BoolSetting(String id, String name, boolean defaultValue) {
        this(id, name, "", defaultValue);
    }

    @Override
    protected Boolean sanitize(Boolean candidate) {
        return candidate != null && candidate;
    }

    public boolean isEnabled() {
        return Boolean.TRUE.equals(get());
    }

    public void toggle() {
        set(!isEnabled());
    }

    @Override
    public JsonElement serialize() {
        return new JsonPrimitive(isEnabled());
    }

    @Override
    public void deserialize(JsonElement element) {
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean()) {
            set(element.getAsBoolean());
        }
    }
}

package dev.cpuc.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class ModeSetting<E extends Enum<E>> extends Setting<E> {
    private final Class<E> enumClass;
    private final List<E> modes;

    public ModeSetting(String id, String name, String description, E defaultValue) {
        super(id, name, description, Objects.requireNonNull(defaultValue, "defaultValue"));
        this.enumClass = defaultValue.getDeclaringClass();
        E[] constants = enumClass.getEnumConstants();
        if (constants == null || constants.length == 0) {
            throw new IllegalArgumentException("Enum has no constants: " + enumClass.getName());
        }
        this.modes = List.copyOf(Arrays.asList(constants));
    }

    public ModeSetting(String id, String name, E defaultValue) {
        this(id, name, "", defaultValue);
    }

    @Override
    protected E sanitize(E candidate) {
        return candidate != null ? candidate : getDefault();
    }

    public Class<E> getEnumClass() {
        return enumClass;
    }

    public List<E> getModes() {
        return modes;
    }

    public int getIndex() {
        return modes.indexOf(get());
    }

    public void next() {
        int nextIdx = (getIndex() + 1) % modes.size();
        set(modes.get(nextIdx));
    }

    public void previous() {
        int prevIdx = (getIndex() - 1 + modes.size()) % modes.size();
        set(modes.get(prevIdx));
    }

    public boolean setByName(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String trimmed = name.trim();
        for (E mode : modes) {
            if (mode.name().equalsIgnoreCase(trimmed) || mode.toString().equalsIgnoreCase(trimmed)) {
                set(mode);
                return true;
            }
        }
        return false;
    }

    public String getDisplayName() {
        E current = get();
        String str = current.toString();
        if (!str.equals(current.name())) {
            return str;
        }
        // Prettify SCREAMING_SNAKE_CASE into Title Case
        String[] parts = current.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return sb.toString();
    }

    @Override
    public JsonElement serialize() {
        return new JsonPrimitive(get().name());
    }

    @Override
    public void deserialize(JsonElement element) {
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            setByName(element.getAsString());
        }
    }
}

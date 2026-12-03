package dev.cpuc.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

public final class StringSetting extends Setting<String> {
    private final int maxLength;
    private final String placeholder;

    public StringSetting(String id, String name, String description, String defaultValue, int maxLength, String placeholder) {
        super(id, name, description, truncate(defaultValue == null ? "" : defaultValue, Math.max(1, maxLength)));
        this.maxLength = Math.max(1, maxLength);
        this.placeholder = placeholder == null ? "" : placeholder;
    }

    public StringSetting(String id, String name, String defaultValue, int maxLength) {
        this(id, name, "", defaultValue, maxLength, "");
    }

    public StringSetting(String id, String name, String defaultValue) {
        this(id, name, "", defaultValue, 128, "");
    }

    private static String truncate(String s, int maxLen) {
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    @Override
    protected String sanitize(String candidate) {
        String safe = candidate == null ? "" : candidate;
        if (maxLength <= 0) {
            return safe;
        }
        return truncate(safe, maxLength);
    }

    public int getMaxLength() {
        return maxLength;
    }

    public String getPlaceholder() {
        return placeholder;
    }

    @Override
    public JsonElement serialize() {
        return new JsonPrimitive(get());
    }

    @Override
    public void deserialize(JsonElement element) {
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            set(element.getAsString());
        }
    }
}

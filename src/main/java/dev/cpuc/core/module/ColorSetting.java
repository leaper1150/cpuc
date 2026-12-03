package dev.cpuc.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;

public final class ColorSetting extends Setting<Integer> {
    private final boolean defaultSyncWithThemeAccent;
    private boolean syncWithThemeAccent;

    public ColorSetting(String id, String name, String description, int defaultArgb, boolean defaultSyncWithThemeAccent) {
        super(id, name, description, defaultArgb);
        this.defaultSyncWithThemeAccent = defaultSyncWithThemeAccent;
        this.syncWithThemeAccent = defaultSyncWithThemeAccent;
    }

    public ColorSetting(String id, String name, int defaultArgb, boolean defaultSyncWithThemeAccent) {
        this(id, name, "", defaultArgb, defaultSyncWithThemeAccent);
    }

    public ColorSetting(String id, String name, int defaultArgb) {
        this(id, name, "", defaultArgb, false);
    }

    @Override
    protected Integer sanitize(Integer candidate) {
        return candidate == null ? 0xFFFFFFFF : candidate;
    }

    public int getArgb() {
        return get();
    }

    public boolean isSyncWithThemeAccent() {
        return syncWithThemeAccent;
    }

    public boolean isDefaultSyncWithThemeAccent() {
        return defaultSyncWithThemeAccent;
    }

    public void setSyncWithThemeAccent(boolean sync) {
        if (this.syncWithThemeAccent != sync) {
            this.syncWithThemeAccent = sync;
            notifyListeners(get());
        }
    }

    /**
     * Resolves the effective ARGB color, syncing RGB channels with the active theme's primary accent
     * while preserving this setting's alpha channel when {@link #isSyncWithThemeAccent()} is enabled.
     */
    public int resolveColor(Theme theme) {
        int raw = get();
        if (syncWithThemeAccent && theme != null) {
            return ColorMath.withAlpha(theme.accentPrimary(), ColorMath.alpha(raw));
        }
        return raw;
    }

    @Override
    public void reset() {
        boolean changedSync = this.syncWithThemeAccent != this.defaultSyncWithThemeAccent;
        this.syncWithThemeAccent = this.defaultSyncWithThemeAccent;
        super.reset();
        if (changedSync) {
            notifyListeners(get());
        }
    }

    @Override
    public JsonElement serialize() {
        JsonObject obj = new JsonObject();
        obj.addProperty("color", ColorMath.toHexArgb(get()));
        obj.addProperty("sync", syncWithThemeAccent);
        return obj;
    }

    @Override
    public void deserialize(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return;
        }
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("sync") && obj.get("sync").isJsonPrimitive()) {
                setSyncWithThemeAccent(obj.get("sync").getAsBoolean());
            }
            if (obj.has("color") && obj.get("color").isJsonPrimitive()) {
                var prim = obj.get("color").getAsJsonPrimitive();
                if (prim.isString()) {
                    set(ColorMath.parseHex(prim.getAsString(), get()));
                } else if (prim.isNumber()) {
                    set(prim.getAsInt());
                }
            }
        } else if (element.isJsonPrimitive()) {
            var prim = element.getAsJsonPrimitive();
            if (prim.isString()) {
                set(ColorMath.parseHex(prim.getAsString(), get()));
            } else if (prim.isNumber()) {
                set(prim.getAsInt());
            }
        }
    }
}

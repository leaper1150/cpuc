package dev.cpuc.core.module;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Base class for all CPUC feature and HUD modules.
 */
public abstract class Module {
    private final String id;
    private final String name;
    private final String description;
    private final Category category;
    private final boolean defaultEnabled;
    private final boolean serverSensitive;
    private final String serverSensitiveWarning;
    private final float cardSeed;
    private final KeybindSetting keybind;

    private final List<Setting<?>> settings = new ArrayList<>();
    private final Map<String, Setting<?>> settingsById = new LinkedHashMap<>();
    private final List<Consumer<Boolean>> stateListeners = new CopyOnWriteArrayList<>();

    private boolean enabled;

    protected Module(
        String id,
        String name,
        String description,
        Category category,
        boolean defaultEnabled,
        boolean serverSensitive,
        String serverSensitiveWarning,
        int defaultKeybind,
        BindMode defaultBindMode
    ) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Module id must not be blank");
        }
        this.id = id.trim();
        this.name = Objects.requireNonNull(name, "name");
        this.description = description == null ? "" : description;
        this.category = Objects.requireNonNull(category, "category");
        this.defaultEnabled = defaultEnabled;
        this.enabled = defaultEnabled;
        this.serverSensitive = serverSensitive;
        this.serverSensitiveWarning = serverSensitive
            ? (serverSensitiveWarning == null || serverSensitiveWarning.isBlank()
                ? "Disabled automatically when Competitive Safe Mode is enabled."
                : serverSensitiveWarning)
            : "";
        this.cardSeed = computeCardSeed(this.id);
        this.keybind = new KeybindSetting("keybind", "Keybind", "Toggle or hold key for " + this.name, defaultKeybind, defaultBindMode);
    }

    protected Module(String id, String name, String description, Category category, boolean defaultEnabled) {
        this(id, name, description, category, defaultEnabled, false, "", KeybindSetting.UNBOUND, BindMode.TOGGLE);
    }

    protected Module(String id, String name, String description, Category category) {
        this(id, name, description, category, false, false, "", KeybindSetting.UNBOUND, BindMode.TOGGLE);
    }

    /**
     * Deterministic pseudo-random seed in [0, 1) derived from module id via FNV-1a + finalizer mix.
     * Used by the prism shader card renderer so every module has a distinct, stable visual signature.
     */
    public static float computeCardSeed(String id) {
        int hash = 0x811C9DC5;
        byte[] bytes = id.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            hash ^= (b & 0xFF);
            hash *= 0x01000193;
        }
        hash ^= (hash >>> 16);
        hash *= 0x7FEB352D;
        hash ^= (hash >>> 15);
        hash *= 0x846CA68B;
        hash ^= (hash >>> 16);
        return (hash & 0x00FFFFFF) / (float) 0x01000000;
    }

    protected <S extends Setting<?>> S register(S setting) {
        Objects.requireNonNull(setting, "setting");
        if (settingsById.containsKey(setting.getId())) {
            throw new IllegalArgumentException("Duplicate setting id '" + setting.getId() + "' on module '" + id + "'");
        }
        settings.add(setting);
        settingsById.put(setting.getId(), setting);
        return setting;
    }

    protected BoolSetting boolSetting(String id, String name, String description, boolean defaultValue) {
        return register(new BoolSetting(id, name, description, defaultValue));
    }

    protected NumberSetting numberSetting(String id, String name, String description, double defaultValue, double min, double max, double step, String unit) {
        return register(new NumberSetting(id, name, description, defaultValue, min, max, step, unit));
    }

    protected <E extends Enum<E>> ModeSetting<E> modeSetting(String id, String name, String description, E defaultValue) {
        return register(new ModeSetting<>(id, name, description, defaultValue));
    }

    protected ColorSetting colorSetting(String id, String name, String description, int defaultArgb, boolean syncWithThemeAccent) {
        return register(new ColorSetting(id, name, description, defaultArgb, syncWithThemeAccent));
    }

    protected StringSetting stringSetting(String id, String name, String description, String defaultValue, int maxLength, String placeholder) {
        return register(new StringSetting(id, name, description, defaultValue, maxLength, placeholder));
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Category getCategory() {
        return category;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isDefaultEnabled() {
        return defaultEnabled;
    }

    public boolean isServerSensitive() {
        return serverSensitive;
    }

    public String getServerSensitiveWarning() {
        return serverSensitiveWarning;
    }

    public float getCardSeed() {
        return cardSeed;
    }

    public KeybindSetting getKeybind() {
        return keybind;
    }

    public List<Setting<?>> getSettings() {
        return Collections.unmodifiableList(settings);
    }

    public Optional<Setting<?>> getSetting(String settingId) {
        if (settingId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(settingsById.get(settingId));
    }

    public boolean isEffectivelyEnabled(boolean competitiveSafeMode) {
        if (!enabled) {
            return false;
        }
        return !(serverSensitive && competitiveSafeMode);
    }

    public void setEnabled(boolean enabled) {
        if (this.enabled == enabled) {
            return;
        }
        this.enabled = enabled;
        if (enabled) {
            onEnable();
        } else {
            onDisable();
        }
        for (Consumer<Boolean> listener : stateListeners) {
            listener.accept(enabled);
        }
    }

    public void toggle() {
        setEnabled(!this.enabled);
    }

    public void onEnable() {
        // Override in subclasses for lifecycle hooks
    }

    public void onDisable() {
        // Override in subclasses for lifecycle hooks
    }

    public void resetToDefaults() {
        setEnabled(defaultEnabled);
        keybind.reset();
        for (Setting<?> setting : settings) {
            setting.reset();
        }
    }

    public void addStateListener(Consumer<Boolean> listener) {
        stateListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeStateListener(Consumer<Boolean> listener) {
        stateListeners.remove(listener);
    }
}

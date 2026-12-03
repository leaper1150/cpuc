package dev.cpuc.core.module;

import com.google.gson.JsonElement;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Strongly-typed module/client setting with validation, conditional visibility, change listeners,
 * and JSON serialization support.
 */
public abstract class Setting<T> {
    private final String id;
    private final String name;
    private final String description;
    private final T defaultValue;
    private T value;
    private BooleanSupplier visibility = () -> true;
    private final List<Consumer<T>> changeListeners = new CopyOnWriteArrayList<>();

    protected Setting(String id, String name, String description, T defaultValue) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Setting id must not be blank");
        }
        this.id = id.trim();
        this.name = Objects.requireNonNull(name, "name");
        this.description = description == null ? "" : description;
        this.defaultValue = sanitize(defaultValue);
        this.value = this.defaultValue;
    }

    protected abstract T sanitize(T candidate);

    public abstract JsonElement serialize();

    public abstract void deserialize(JsonElement element);

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public T get() {
        return value;
    }

    public T getDefault() {
        return defaultValue;
    }

    public void set(T candidate) {
        T sanitized = sanitize(candidate);
        if (!Objects.equals(this.value, sanitized)) {
            this.value = sanitized;
            notifyListeners(sanitized);
        }
    }

    public void reset() {
        set(defaultValue);
    }

    public boolean isVisible() {
        return visibility.getAsBoolean();
    }

    @SuppressWarnings("unchecked")
    public <S extends Setting<T>> S visibleWhen(BooleanSupplier condition) {
        this.visibility = Objects.requireNonNull(condition, "condition");
        return (S) this;
    }

    @SuppressWarnings("unchecked")
    public <S extends Setting<T>> S onChange(Consumer<T> listener) {
        changeListeners.add(Objects.requireNonNull(listener, "listener"));
        return (S) this;
    }

    public void removeChangeListener(Consumer<T> listener) {
        changeListeners.remove(listener);
    }

    protected void notifyListeners(T newValue) {
        for (Consumer<T> listener : changeListeners) {
            listener.accept(newValue);
        }
    }
}

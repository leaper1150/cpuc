package dev.cpuc.core.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import dev.cpuc.core.theme.ColorMath;
import java.util.Locale;

public final class NumberSetting extends Setting<Double> {
    private final double min;
    private final double max;
    private final double step;
    private final String unit;
    private final String format;
    private final boolean initialized;

    public NumberSetting(
        String id,
        String name,
        String description,
        double defaultValue,
        double min,
        double max,
        double step,
        String unit,
        String format
    ) {
        super(id, name, description, validateAndSnap(defaultValue, min, max, step));
        if (max < min) {
            throw new IllegalArgumentException("max (" + max + ") must be >= min (" + min + ")");
        }
        if (step < 0.0) {
            throw new IllegalArgumentException("step must be >= 0");
        }
        this.min = min;
        this.max = max;
        this.step = step;
        this.unit = unit == null ? "" : unit;
        this.format = (format == null || format.isBlank()) ? inferFormat(step) : format;
        this.initialized = true;
    }

    public NumberSetting(String id, String name, double defaultValue, double min, double max, double step) {
        this(id, name, "", defaultValue, min, max, step, "", inferFormat(step));
    }

    public NumberSetting(String id, String name, String description, double defaultValue, double min, double max, double step, String unit) {
        this(id, name, description, defaultValue, min, max, step, unit, inferFormat(step));
    }

    private static String inferFormat(double step) {
        if (step >= 1.0 || step == 0.0) {
            return "%.0f";
        }
        if (step >= 0.1) {
            return "%.1f";
        }
        return "%.2f";
    }

    private static double validateAndSnap(double candidate, double min, double max, double step) {
        if (Double.isNaN(candidate) || Double.isInfinite(candidate)) {
            return min;
        }
        double clamped = ColorMath.clampDouble(candidate, min, max);
        if (step > 0.0) {
            double steps = Math.round((clamped - min) / step);
            clamped = ColorMath.clampDouble(min + steps * step, min, max);
        }
        // Clean IEEE-754 trailing dust (e.g. 0.30000000000000004)
        return Math.rint(clamped * 1_000_000.0) / 1_000_000.0;
    }

    @Override
    protected Double sanitize(Double candidate) {
        if (candidate == null) {
            return min;
        }
        if (!initialized) {
            return candidate;
        }
        return validateAndSnap(candidate, min, max, step);
    }

    public double getDouble() {
        return get();
    }

    public float getFloat() {
        return get().floatValue();
    }

    public int getInt() {
        return (int) Math.round(get());
    }

    public double getMin() {
        return min;
    }

    public double getMax() {
        return max;
    }

    public double getStep() {
        return step;
    }

    public String getUnit() {
        return unit;
    }

    public String getFormat() {
        return format;
    }

    public double getNormalized() {
        if (max <= min) {
            return 0.0;
        }
        return ColorMath.clampDouble((get() - min) / (max - min), 0.0, 1.0);
    }

    public void setNormalized(double normalized) {
        double clamped = ColorMath.clampDouble(normalized, 0.0, 1.0);
        set(min + clamped * (max - min));
    }

    public String formatValue() {
        String formatted = String.format(Locale.ROOT, format, get());
        return unit.isEmpty() ? formatted : formatted + unit;
    }

    @Override
    public JsonElement serialize() {
        return new JsonPrimitive(get());
    }

    @Override
    public void deserialize(JsonElement element) {
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            set(element.getAsDouble());
        }
    }
}

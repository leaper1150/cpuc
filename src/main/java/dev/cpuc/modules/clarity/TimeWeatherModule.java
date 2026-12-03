package dev.cpuc.modules.clarity;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;

/**
 * Client-side time-of-day lock (custom 0..24000 slider + Noon/Sunset/Twilight/Midnight presets)
 * and Clear Weather visual override. Purely visual; underlying server clock stays synced.
 */
public final class TimeWeatherModule extends Module {
    public enum TimePreset {
        CUSTOM("Custom", -1L),
        NOON("Noon", 6000L),
        SUNSET("Sunset", 12600L),
        TWILIGHT("Twilight", 13400L),
        MIDNIGHT("Midnight", 18000L);

        private final String displayName;
        private final long ticks;

        TimePreset(String displayName, long ticks) {
            this.displayName = displayName;
            this.ticks = ticks;
        }

        public long ticks() {
            return ticks;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    private final BoolSetting lockTime;
    private final ModeSetting<TimePreset> timePreset;
    private final NumberSetting customTime;
    private final BoolSetting clearWeather;

    public TimeWeatherModule() {
        super(
            "time_weather",
            "Time & Weather",
            "Client-side time-of-day lock with presets (Noon, Sunset, Twilight, Midnight) and Clear Weather override.",
            Category.CLARITY,
            false
        );

        this.lockTime = boolSetting(
            "lock_time",
            "Lock Time of Day",
            "Override the client sky clock with your chosen time preset or custom tick value.",
            true
        );
        this.timePreset = modeSetting(
            "preset",
            "Time Preset",
            "Quick time-of-day preset, or Custom to use the exact tick slider.",
            TimePreset.NOON
        );
        this.customTime = numberSetting(
            "time_ticks",
            "Custom Time",
            "Exact time-of-day in ticks (0 = sunrise, 6000 = noon, 12600 = sunset, 18000 = midnight).",
            6000.0, 0.0, 24000.0, 100.0, "t"
        );
        this.clearWeather = boolSetting(
            "clear_weather",
            "Clear Weather",
            "Suppress client-side rain, snow, and thunderstorm visuals.",
            true
        );

        this.timePreset.onChange(preset -> {
            if (preset != null && preset.ticks() >= 0L) {
                this.customTime.set((double) preset.ticks());
            }
        });
        this.timePreset.visibleWhen(this.lockTime::isEnabled);
        this.customTime.visibleWhen(() -> this.lockTime.isEnabled() && this.timePreset.get() == TimePreset.CUSTOM);
    }

    public boolean isLockTimeEnabled() {
        return lockTime.isEnabled();
    }

    public boolean isClearWeatherEnabled() {
        return clearWeather.isEnabled();
    }

    public TimePreset getPreset() {
        return timePreset.get();
    }

    public long getEffectiveTimeTicks() {
        TimePreset preset = timePreset.get();
        if (preset != null && preset != TimePreset.CUSTOM && preset.ticks() >= 0L) {
            return preset.ticks();
        }
        return Math.round(customTime.getDouble());
    }

    public static TimeWeatherModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        TimeWeatherModule module = client.moduleManager().getByClass(TimeWeatherModule.class).orElse(null);
        if (module == null || !module.isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return null;
        }
        return module;
    }
}

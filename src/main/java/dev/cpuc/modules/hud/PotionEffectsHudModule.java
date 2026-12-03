package dev.cpuc.modules.hud;

import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Frosted glass Potion Effects HUD listing active status effects with color accent dots,
 * Roman numeral amplifiers, mono countdown timers (blinking amber under 10 seconds),
 * and smooth spring duration progress bars.
 */
public final class PotionEffectsHudModule extends HudModule {
    private static final float CARD_WIDTH = 152.0f;
    private static final int LOW_DURATION_TICKS = 200; // 10 seconds

    private record EffectRow(
        String key,
        String label,
        int durationTicks,
        boolean infinite,
        int accentArgb,
        float progressRatio
    ) {
    }

    private final BoolSetting showDurationBar;
    private final BoolSetting blinkLowTime;
    private final BoolSetting compactMode;

    private final Map<MobEffect, Integer> peakDurations = new HashMap<>();
    private final Map<String, SpringFloat> progressSprings = new HashMap<>();

    public PotionEffectsHudModule() {
        super(
            "potion_effects",
            "Potion Effects",
            "Frosted glass status effect list with Roman numerals, mono countdown timers, and duration bars.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            1.0f, 0.0f,
            -8.0f, 8.0f,
            0.80f,
            CARD_WIDTH, 56.0f
        );

        this.showDurationBar = boolSetting("show_duration_bar", "Duration Bar", "Render a thin color-coded duration progress bar under each effect.", true);
        this.blinkLowTime = boolSetting("blink_low_time", "Low-Time Blink", "Blink countdown timer warm amber when under 10 seconds.", true);
        this.compactMode = boolSetting("compact_mode", "Compact Mode", "Tighter vertical padding between effects.", false);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        List<EffectRow> rows = previewMode ? previewRows() : readPlayerEffects();
        if (rows.isEmpty()) {
            return;
        }

        float dt = HudRenderSupport.frameDelta();
        boolean compact = compactMode.isEnabled();
        boolean showBars = showDurationBar.isEnabled();
        float pad = 8.0f;
        float rowH = compact ? (showBars ? 16.0f : 13.0f) : (showBars ? 20.0f : 15.0f);
        float gap = compact ? 3.0f : 4.5f;
        float h = pad * 2.0f + rows.size() * rowH + Math.max(0, rows.size() - 1) * gap;

        HudRenderSupport.updateSize(this, CARD_WIDTH, h);

        Theme theme = HudRenderSupport.theme();
        float elapsed = HudRenderSupport.elapsedSeconds();
        float blinkPulse = 0.5f + 0.5f * (float) Math.sin(elapsed * 8.0f);

        HudRenderSupport.beginTransform(graphics, this);
        try {
            HudRenderSupport.drawBackdrop(graphics, this, CARD_WIDTH, h, 0.45f, 0.0f);

            for (int i = 0; i < rows.size(); i++) {
                EffectRow row = rows.get(i);
                float ry = pad + i * (rowH + gap);

                SpringFloat spring = progressSprings.computeIfAbsent(
                    row.key(),
                    k -> SpringFloat.create(SpringFloat.Preset.SMOOTH, row.progressRatio())
                );
                spring.setTarget(row.progressRatio());
                float smoothProg = ColorMath.clamp(spring.update(dt), 0.0f, 1.0f);

                // Luminous color accent dot
                float dotCx = pad + 3.5f;
                float dotCy = ry + 4.5f;
                GlassRenderer.drawCircle(graphics, dotCx, dotCy, 3.8f, ColorMath.withAlphaF(row.accentArgb(), 0.24f), 0, 0.0f);
                GlassRenderer.drawCircle(graphics, dotCx, dotCy, 2.3f, row.accentArgb(), 0, 0.0f);

                // Effect display name + Roman numeral amplifier
                String name = HudRenderSupport.truncate(row.label(), 16);
                CpucFonts.drawUiBold(graphics, name, Math.round(pad + 11.0f), Math.round(ry), theme.textPrimary());

                // Right-aligned tabular mono countdown timer (blinking amber under 10s)
                String timer = HudRenderSupport.formatTicksMmSs(row.durationTicks(), row.infinite());
                boolean isLow = !row.infinite() && row.durationTicks() > 0 && row.durationTicks() <= LOW_DURATION_TICKS;
                int timerColor;
                if (isLow && blinkLowTime.isEnabled()) {
                    timerColor = ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, blinkPulse * 0.55f);
                    timerColor = ColorMath.withAlphaF(timerColor, 0.60f + 0.40f * blinkPulse);
                } else {
                    timerColor = theme.textSecondary();
                }

                float timerW = CpucFonts.width(CpucFonts.Face.MONO, timer);
                CpucFonts.drawMono(graphics, timer, Math.round(CARD_WIDTH - pad - timerW), Math.round(ry), timerColor);

                // Duration progress bar
                if (showBars) {
                    float barY = ry + rowH - 3.6f;
                    int barStart = isLow ? HudRenderSupport.COLOR_AMBER : row.accentArgb();
                    int barEnd = isLow ? HudRenderSupport.COLOR_CRIMSON : ColorMath.lerpArgb(row.accentArgb(), 0xFFFFFFFF, 0.28f);
                    GlassRenderer.drawProgressBar(
                        graphics,
                        pad + 11.0f,
                        barY,
                        CARD_WIDTH - pad * 2.0f - 11.0f,
                        2.5f,
                        smoothProg,
                        barStart,
                        barEnd,
                        HudRenderSupport.COLOR_TRACK_BG
                    );
                }
            }
        } finally {
            HudRenderSupport.endTransform(graphics);
        }
    }

    private List<EffectRow> readPlayerEffects() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            peakDurations.clear();
            return List.of();
        }

        List<MobEffectInstance> active = new ArrayList<>(mc.player.getActiveEffects());
        if (active.isEmpty()) {
            peakDurations.clear();
            return List.of();
        }

        active.sort(Comparator.comparingInt(e -> e.isInfiniteDuration() ? Integer.MAX_VALUE : e.getDuration()));

        Set<MobEffect> seen = new HashSet<>(active.size());
        List<EffectRow> rows = new ArrayList<>(active.size());
        for (MobEffectInstance inst : active) {
            MobEffect effect = inst.getEffect().value();
            seen.add(effect);

            boolean infinite = inst.isInfiniteDuration();
            int duration = inst.getDuration();
            int peak = peakDurations.getOrDefault(effect, Math.max(duration, 200));
            if (!infinite && duration > peak) {
                peak = duration;
            }
            peakDurations.put(effect, peak);

            float ratio = infinite ? 1.0f : ColorMath.clamp((float) duration / Math.max(1.0f, (float) peak), 0.0f, 1.0f);
            String baseName = effect.getDisplayName().getString();
            int level = inst.getAmplifier() + 1;
            String label = level > 1 ? (baseName + " " + HudRenderSupport.toRoman(level)) : baseName;
            int color = 0xFF000000 | (effect.getColor() & 0x00FFFFFF);

            rows.add(new EffectRow(baseName + "#" + level, label, duration, infinite, color, ratio));
        }

        peakDurations.keySet().retainAll(seen);
        return rows;
    }

    private static List<EffectRow> previewRows() {
        return List.of(
            new EffectRow("preview_str", "Strength II", 2760, false, 0xFFE11D48, 0.76f),
            new EffectRow("preview_spd", "Speed II", 1280, false, 0xFF38BDF8, 0.44f),
            new EffectRow("preview_fr", "Fire Resistance", 140, false, 0xFFF59E0B, 0.14f)
        );
    }

    public BoolSetting showDurationBarSetting() {
        return showDurationBar;
    }

    public BoolSetting blinkLowTimeSetting() {
        return blinkLowTime;
    }

    public BoolSetting compactModeSetting() {
        return compactMode;
    }
}

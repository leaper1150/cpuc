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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Crisp optical-glass Cooldown HUD tracking Ender Pearl, Shield (axe stun),
 * Chorus Fruit, and Wind Charge cooldowns with smooth spring bars and mono timers.
 */
public final class CooldownHudModule extends HudModule {
    private static final float CARD_WIDTH = 138.0f;

    public enum CooldownItem {
        ENDER_PEARL("Ender Pearl", "P", 1.0f, 0xFF2DD4BF),
        SHIELD("Shield Stun", "Sh", 5.0f, 0xFFF43F5E),
        CHORUS_FRUIT("Chorus Fruit", "CF", 1.0f, 0xFFA78BFA),
        WIND_CHARGE("Wind Charge", "WC", 0.5f, 0xFF38BDF8);

        private final String displayName;
        private final String shortCode;
        private final float defaultDurationSeconds;
        private final int accentArgb;

        CooldownItem(String displayName, String shortCode, float defaultDurationSeconds, int accentArgb) {
            this.displayName = displayName;
            this.shortCode = shortCode;
            this.defaultDurationSeconds = defaultDurationSeconds;
            this.accentArgb = accentArgb;
        }

        public String displayName() {
            return displayName;
        }

        public String shortCode() {
            return shortCode;
        }

        public float defaultDurationSeconds() {
            return defaultDurationSeconds;
        }

        public int accentArgb() {
            return accentArgb;
        }
    }

    /**
     * Pure-Java input sample representing raw Minecraft ItemCooldowns state for one item.
     */
    public record CooldownSample(boolean onCooldown, float remainingPercent) {
        public static final CooldownSample READY = new CooldownSample(false, 0.0f);
    }

    /**
     * Immutable tracked state of one cooldown item.
     */
    public record CooldownEntry(
        CooldownItem item,
        boolean active,
        float remainingPercent,
        float remainingSeconds,
        float estimatedTotalSeconds
    ) {
        public String formattedTimer() {
            return CooldownSnapshot.formatSeconds(active ? remainingSeconds : 0.0f, active);
        }
    }

    /**
     * Pure-Java immutable snapshot of all tracked cooldowns for rendering and unit testing.
     */
    public record CooldownSnapshot(List<CooldownEntry> entries) {
        public static final CooldownSnapshot PREVIEW = new CooldownSnapshot(List.of(
            new CooldownEntry(CooldownItem.ENDER_PEARL, true, 0.70f, 1.4f, 2.0f),
            new CooldownEntry(CooldownItem.SHIELD, true, 0.64f, 3.2f, 5.0f),
            new CooldownEntry(CooldownItem.CHORUS_FRUIT, false, 0.0f, 0.0f, 1.0f),
            new CooldownEntry(CooldownItem.WIND_CHARGE, true, 0.60f, 0.3f, 0.5f)
        ));

        public CooldownSnapshot {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }

        public List<CooldownEntry> activeEntries() {
            return entries.stream().filter(CooldownEntry::active).toList();
        }

        public boolean hasAnyActive() {
            for (CooldownEntry entry : entries) {
                if (entry.active()) {
                    return true;
                }
            }
            return false;
        }

        public CooldownEntry entryFor(CooldownItem item) {
            for (CooldownEntry entry : entries) {
                if (entry.item() == item) {
                    return entry;
                }
            }
            return new CooldownEntry(item, false, 0.0f, 0.0f, item.defaultDurationSeconds());
        }

        public static String formatSeconds(float seconds, boolean active) {
            if (!active || seconds <= 0.01f) {
                return "READY";
            }
            return String.format(Locale.ROOT, "%.1fs", Math.max(0.1f, seconds));
        }
    }

    /**
     * Pure-Java cooldown duration estimator that calibrates exact total duration from
     * elapsed wall time vs. Minecraft's normalized remaining cooldown fraction.
     * Supports both vanilla cooldowns and custom CPvP server plugin durations (e.g. 16s pearls).
     */
    public static final class CooldownTracker {
        private static final class TrackState {
            boolean active;
            long startMs;
            float lastPercent;
            float estimatedTotalSec;
        }

        private final LongSupplier clockMs;
        private final Map<CooldownItem, TrackState> states = new EnumMap<>(CooldownItem.class);

        public CooldownTracker(LongSupplier clockMs) {
            this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        }

        public CooldownEntry sample(CooldownItem item, boolean onCooldown, float mcRemainingPercent) {
            Objects.requireNonNull(item, "item");
            TrackState state = states.computeIfAbsent(item, k -> new TrackState());
            float pct = ColorMath.clamp(mcRemainingPercent, 0.0f, 1.0f);

            if (!onCooldown || pct <= 0.001f) {
                state.active = false;
                state.lastPercent = 0.0f;
                return new CooldownEntry(item, false, 0.0f, 0.0f, item.defaultDurationSeconds());
            }

            long now = clockMs.getAsLong();
            boolean newlyStarted = !state.active || (pct > state.lastPercent + 0.05f);
            if (newlyStarted) {
                state.active = true;
                state.startMs = now;
                state.estimatedTotalSec = item.defaultDurationSeconds();
            } else {
                float elapsedSec = Math.max(0.0f, (now - state.startMs) / 1000.0f);
                float consumed = 1.0f - pct;
                // Calibrate exact server cooldown duration once enough progress has elapsed
                if (elapsedSec >= 0.12f && consumed >= 0.04f && pct <= 0.96f) {
                    float inferredTotal = elapsedSec / consumed;
                    if (Float.isFinite(inferredTotal) && inferredTotal >= 0.2f && inferredTotal <= 120.0f) {
                        state.estimatedTotalSec = inferredTotal;
                    }
                }
            }

            state.lastPercent = pct;
            float remainingSec = Math.max(0.0f, pct * state.estimatedTotalSec);
            return new CooldownEntry(item, true, pct, remainingSec, state.estimatedTotalSec);
        }

        public CooldownSnapshot snapshot(Function<CooldownItem, CooldownSample> sampler) {
            Objects.requireNonNull(sampler, "sampler");
            List<CooldownEntry> entries = new ArrayList<>(CooldownItem.values().length);
            for (CooldownItem item : CooldownItem.values()) {
                CooldownSample s = sampler.apply(item);
                if (s == null) {
                    s = CooldownSample.READY;
                }
                entries.add(sample(item, s.onCooldown(), s.remainingPercent()));
            }
            return new CooldownSnapshot(entries);
        }

        public void reset() {
            states.clear();
        }
    }

    private final BoolSetting showWhenReady;
    private final BoolSetting trackPearl;
    private final BoolSetting trackShield;
    private final BoolSetting trackChorus;
    private final BoolSetting trackWindCharge;

    private final CooldownTracker tracker = new CooldownTracker(System::currentTimeMillis);
    private final Map<CooldownItem, SpringFloat> barSprings = new EnumMap<>(CooldownItem.class);
    private Map<CooldownItem, ItemStack> iconCache;

    public CooldownHudModule() {
        super(
            "cooldown_hud",
            "Cooldowns",
            "Live cooldown bars and mono timers for Ender Pearl, Shield Stun, Chorus Fruit, and Wind Charge.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.0f, 0.0f,
            8.0f, 134.0f,
            0.80f,
            CARD_WIDTH, 68.0f
        );

        this.showWhenReady = boolSetting("show_when_ready", "Show Ready Items", "Keep tracked items visible even when not on cooldown.", false);
        this.trackPearl = boolSetting("track_pearl", "Ender Pearl", "Track Ender Pearl cooldown.", true);
        this.trackShield = boolSetting("track_shield", "Shield Stun", "Track Shield axe-stun cooldown.", true);
        this.trackChorus = boolSetting("track_chorus", "Chorus Fruit", "Track Chorus Fruit cooldown.", true);
        this.trackWindCharge = boolSetting("track_wind_charge", "Wind Charge", "Track Wind Charge cooldown.", true);

        for (CooldownItem item : CooldownItem.values()) {
            barSprings.put(item, SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f));
        }
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        CooldownSnapshot snapshot = previewMode ? CooldownSnapshot.PREVIEW : sampleLiveCooldowns(delta);
        List<CooldownEntry> visible = new ArrayList<>(CooldownItem.values().length);

        for (CooldownEntry entry : snapshot.entries()) {
            if (!isItemEnabled(entry.item())) {
                continue;
            }
            if (entry.active() || showWhenReady.isEnabled()) {
                visible.add(entry);
            }
        }

        if (visible.isEmpty()) {
            return;
        }

        float dt = HudRenderSupport.frameDelta();
        float pad = 7.0f;
        float rowH = 22.0f;
        float gap = 4.0f;
        float h = pad * 2.0f + visible.size() * rowH + Math.max(0, visible.size() - 1) * gap;
        HudRenderSupport.updateSize(this, CARD_WIDTH, h);

        Theme theme = HudRenderSupport.theme();

        HudRenderSupport.beginTransform(graphics, this);
        try {
            HudRenderSupport.drawBackdrop(graphics, this, CARD_WIDTH, h, 0.48f, 0.14f);

            for (int i = 0; i < visible.size(); i++) {
                CooldownEntry entry = visible.get(i);
                float ry = pad + i * (rowH + gap);

                SpringFloat spring = barSprings.get(entry.item());
                spring.setTarget(entry.active() ? entry.remainingPercent() : 0.0f);
                float barPct = ColorMath.clamp(spring.update(dt), 0.0f, 1.0f);

                // Item icon (or sleek micro-badge when previewing on Title Screen before components bind)
                HudRenderSupport.drawItemOrBadge(
                    graphics,
                    iconFor(entry.item()),
                    Math.round(pad),
                    Math.round(ry + 2.0f),
                    entry.item().shortCode(),
                    entry.item().accentArgb()
                );

                // Label + right-aligned mono timer
                float textX = pad + 20.0f;
                CpucFonts.drawUi(
                    graphics,
                    entry.item().displayName(),
                    Math.round(textX),
                    Math.round(ry + 1.0f),
                    entry.active() ? theme.textPrimary() : theme.textMuted()
                );

                String timer = entry.formattedTimer();
                int timerCol = entry.active() ? entry.item().accentArgb() : HudRenderSupport.COLOR_EMERALD;
                float timerW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, timer, 0.88f);
                CpucFonts.drawScaled(
                    graphics,
                    CpucFonts.Face.MONO,
                    timer,
                    CARD_WIDTH - pad - timerW,
                    ry + 1.2f,
                    0.88f,
                    timerCol,
                    false
                );

                // Progress bar
                int barStart = entry.active() ? entry.item().accentArgb() : ColorMath.withAlphaF(HudRenderSupport.COLOR_EMERALD, 0.45f);
                int barEnd = entry.active() ? ColorMath.lerpArgb(entry.item().accentArgb(), 0xFFFFFFFF, 0.25f) : barStart;
                GlassRenderer.drawProgressBar(
                    graphics,
                    textX,
                    ry + 14.5f,
                    CARD_WIDTH - textX - pad,
                    3.0f,
                    entry.active() ? barPct : 0.0f,
                    barStart,
                    barEnd,
                    HudRenderSupport.COLOR_TRACK_BG
                );
            }
        } finally {
            HudRenderSupport.endTransform(graphics);
        }
    }

    private CooldownSnapshot sampleLiveCooldowns(float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            tracker.reset();
            return new CooldownSnapshot(List.of());
        }
        ItemCooldowns cooldowns = mc.player.getCooldowns();
        return tracker.snapshot(item -> {
            ItemStack probe = iconFor(item);
            if (probe.isEmpty()) {
                return CooldownSample.READY;
            }
            boolean onCd = cooldowns.isOnCooldown(probe);
            float pct = onCd ? cooldowns.getCooldownPercent(probe, partialTick) : 0.0f;
            return new CooldownSample(onCd, pct);
        });
    }

    private boolean isItemEnabled(CooldownItem item) {
        return switch (item) {
            case ENDER_PEARL -> trackPearl.isEnabled();
            case SHIELD -> trackShield.isEnabled();
            case CHORUS_FRUIT -> trackChorus.isEnabled();
            case WIND_CHARGE -> trackWindCharge.isEnabled();
        };
    }

    private ItemStack iconFor(CooldownItem item) {
        if (iconCache != null) {
            ItemStack cached = iconCache.get(item);
            if (cached != null) {
                return cached;
            }
        }
        Item mcItem = backingItem(item);
        if (!HudRenderSupport.areItemComponentsBound(mcItem)) {
            return ItemStack.EMPTY;
        }
        if (iconCache == null) {
            iconCache = new EnumMap<>(CooldownItem.class);
        }
        ItemStack stack = HudRenderSupport.safeItemStack(mcItem);
        if (!stack.isEmpty()) {
            iconCache.put(item, stack);
        }
        return stack;
    }

    private static Item backingItem(CooldownItem item) {
        return switch (item) {
            case ENDER_PEARL -> Items.ENDER_PEARL;
            case SHIELD -> Items.SHIELD;
            case CHORUS_FRUIT -> Items.CHORUS_FRUIT;
            case WIND_CHARGE -> Items.WIND_CHARGE;
        };
    }

    public BoolSetting showWhenReadySetting() {
        return showWhenReady;
    }
}

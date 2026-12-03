package dev.cpuc.modules.hud;

import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * Armor Durability HUD rendering Helmet, Chestplate, Leggings, and Boots with
 * tabular monospace readouts, color-coded spring progress bars, and dynamic
 * frost-to-amber-to-crimson warning pulse rim.
 */
public final class ArmorDurabilityHudModule extends HudModule {
    public enum LayoutMode {
        HORIZONTAL,
        VERTICAL
    }

    public enum DisplayMode {
        PERCENT,
        RAW,
        BOTH
    }

    private record ArmorPiece(ItemStack stack, int remaining, int maxDamage, float ratio, String shortCode) {
        int percentInt() {
            return Math.max(0, Math.min(100, Math.round(ratio * 100.0f)));
        }
    }

    private static final EquipmentSlot[] ARMOR_SLOTS = {
        EquipmentSlot.HEAD,
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.FEET
    };
    private static final String[] ARMOR_CODES = {"H", "Ch", "L", "B"};

    private final ModeSetting<LayoutMode> layout;
    private final ModeSetting<DisplayMode> displayMode;
    private final NumberSetting lowThreshold;
    private final BoolSetting warningPulse;

    private final SpringFloat[] barSprings = {
        SpringFloat.create(SpringFloat.Preset.SMOOTH, 1.0f),
        SpringFloat.create(SpringFloat.Preset.SMOOTH, 1.0f),
        SpringFloat.create(SpringFloat.Preset.SMOOTH, 1.0f),
        SpringFloat.create(SpringFloat.Preset.SMOOTH, 1.0f)
    };
    private final SpringFloat warnRimSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    private List<ArmorPiece> previewCache;

    public ArmorDurabilityHudModule() {
        super(
            "armor_durability",
            "Armor Durability",
            "Displays worn armor icons, tabular durability readouts, and pulsing low-durability warning rim.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            1.0f, 1.0f,
            -8.0f, -22.0f,
            0.82f,
            152.0f, 44.0f
        );

        this.layout = modeSetting("layout", "Layout", "Horizontal bar or vertical stack.", LayoutMode.HORIZONTAL);
        this.displayMode = modeSetting("display_mode", "Display", "Durability text format.", DisplayMode.PERCENT);
        this.lowThreshold = numberSetting("low_threshold", "Low Warning", "Warn when any armor piece drops below this percentage.", 25.0, 5.0, 60.0, 5.0, "%");
        this.warningPulse = boolSetting("warning_pulse", "Warning Pulse", "Shift panel rim from cool frost to amber and pulsing crimson on low durability.", true);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        List<ArmorPiece> pieces = previewMode ? previewPieces() : readPlayerArmor();
        if (pieces.isEmpty()) {
            return;
        }

        float dt = HudRenderSupport.frameDelta();
        float thresholdRatio = ColorMath.clamp(lowThreshold.getFloat() / 100.0f, 0.05f, 0.80f);
        float lowestRatio = 1.0f;
        for (int i = 0; i < pieces.size(); i++) {
            ArmorPiece p = pieces.get(i);
            lowestRatio = Math.min(lowestRatio, p.ratio());
            if (i < barSprings.length) {
                barSprings[i].setTarget(p.ratio());
                barSprings[i].update(dt);
            }
        }

        // Compute severity: 0 (cool frost) -> 0.5 (amber) -> 1.0 (pulsing crimson)
        float warnSeverity = 0.0f;
        if (warningPulse.isEnabled() && lowestRatio < thresholdRatio * 1.6f) {
            if (lowestRatio <= thresholdRatio) {
                warnSeverity = 1.0f;
            } else {
                float span = Math.max(0.01f, thresholdRatio * 0.6f);
                warnSeverity = ColorMath.clamp(1.0f - (lowestRatio - thresholdRatio) / span, 0.0f, 1.0f) * 0.55f;
            }
        }
        warnRimSpring.setTarget(warnSeverity);
        float rimStrength = ColorMath.clamp(warnRimSpring.update(dt), 0.0f, 1.0f);

        LayoutMode mode = layout.get();
        DisplayMode textMode = displayMode.get();
        float pad = 7.0f;
        float w;
        float h;
        if (mode == LayoutMode.HORIZONTAL) {
            float cellW = textMode == DisplayMode.BOTH ? 46.0f : 34.0f;
            w = pad * 2.0f + pieces.size() * cellW + Math.max(0, pieces.size() - 1) * 4.0f;
            h = 44.0f;
        } else {
            w = textMode == DisplayMode.BOTH ? 122.0f : 92.0f;
            h = pad * 2.0f + pieces.size() * 21.0f + Math.max(0, pieces.size() - 1) * 3.0f;
        }

        HudRenderSupport.updateSize(this, w, h);

        Theme theme = HudRenderSupport.theme();
        float elapsed = HudRenderSupport.elapsedSeconds();
        float pulse = 0.5f + 0.5f * (float) Math.sin(elapsed * 7.2f);

        HudRenderSupport.beginTransform(graphics, this);
        try {
            HudRenderSupport.drawBackdrop(graphics, this, w, h, 0.48f, rimStrength * 0.45f);

            // Warning rim transition: cool frost -> amber -> pulsing crimson
            if (rimStrength > 0.02f) {
                int rimColor;
                float rimAlpha;
                if (lowestRatio <= thresholdRatio) {
                    rimColor = ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, 0.45f + 0.55f * pulse);
                    rimAlpha = rimStrength * (0.55f + 0.42f * pulse);
                } else {
                    rimColor = ColorMath.lerpArgb(theme.accentPrimary(), HudRenderSupport.COLOR_AMBER, rimStrength * 1.4f);
                    rimAlpha = rimStrength * 0.72f;
                }
                HudRenderSupport.drawWarningRim(graphics, this, w, h, rimColor, rimAlpha, 1.35f);
            }

            if (mode == LayoutMode.HORIZONTAL) {
                float cellW = textMode == DisplayMode.BOTH ? 46.0f : 34.0f;
                for (int i = 0; i < pieces.size(); i++) {
                    ArmorPiece piece = pieces.get(i);
                    float cx = pad + i * (cellW + 4.0f);
                    float barFill = i < barSprings.length ? ColorMath.clamp(barSprings[i].getValue(), 0.0f, 1.0f) : piece.ratio();
                    int color = HudRenderSupport.durabilityColor(piece.ratio(), thresholdRatio, theme);
                    boolean low = piece.ratio() <= thresholdRatio;

                    // Subtle slot glass tile
                    int tileBg = low
                        ? ColorMath.withAlphaF(HudRenderSupport.COLOR_CRIMSON, 0.14f + 0.08f * pulse)
                        : ColorMath.withAlphaF(0xFFFFFFFF, 0.04f);
                    int tileBorder = low
                        ? ColorMath.withAlphaF(HudRenderSupport.COLOR_CRIMSON, 0.55f + 0.30f * pulse)
                        : ColorMath.withAlphaF(0xFFFFFFFF, 0.09f);
                    GlassRenderer.drawRoundedRect(graphics, cx, 5.0f, cellW, h - 10.0f, CornerRadii.uniform(5.0f), tileBg, tileBorder, 0.75f);

                    // Armor icon centered (falls back to micro-badge on Title Screen)
                    HudRenderSupport.drawItemOrBadge(
                        graphics,
                        piece.stack(),
                        Math.round(cx + (cellW - 16.0f) * 0.5f),
                        7,
                        piece.shortCode(),
                        color
                    );

                    // Tabular mono durability label
                    String label = formatDurability(piece, textMode);
                    float textScale = textMode == DisplayMode.BOTH ? 0.72f : 0.85f;
                    float textW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, label, textScale);
                    CpucFonts.drawScaled(
                        graphics,
                        CpucFonts.Face.MONO,
                        label,
                        cx + (cellW - textW) * 0.5f,
                        25.0f,
                        textScale,
                        low ? ColorMath.lerpArgb(HudRenderSupport.COLOR_CRIMSON, 0xFFFEE2E2, pulse * 0.35f) : theme.textPrimary(),
                        false
                    );

                    // Mini color-coded progress bar
                    GlassRenderer.drawProgressBar(
                        graphics,
                        cx + 3.5f,
                        h - 9.0f,
                        cellW - 7.0f,
                        2.6f,
                        barFill,
                        color,
                        ColorMath.lerpArgb(color, 0xFFFFFFFF, 0.20f),
                        HudRenderSupport.COLOR_TRACK_BG
                    );
                }
            } else {
                for (int i = 0; i < pieces.size(); i++) {
                    ArmorPiece piece = pieces.get(i);
                    float ry = pad + i * 24.0f;
                    float barFill = i < barSprings.length ? ColorMath.clamp(barSprings[i].getValue(), 0.0f, 1.0f) : piece.ratio();
                    int color = HudRenderSupport.durabilityColor(piece.ratio(), thresholdRatio, theme);
                    boolean low = piece.ratio() <= thresholdRatio;

                    if (low) {
                        GlassRenderer.drawRoundedRect(
                            graphics,
                            pad - 2.0f,
                            ry - 1.0f,
                            w - (pad - 2.0f) * 2.0f,
                            21.0f,
                            CornerRadii.uniform(5.0f),
                            ColorMath.withAlphaF(HudRenderSupport.COLOR_CRIMSON, 0.14f + 0.08f * pulse),
                            ColorMath.withAlphaF(HudRenderSupport.COLOR_CRIMSON, 0.55f),
                            0.75f
                        );
                    }

                    HudRenderSupport.drawItemOrBadge(
                        graphics,
                        piece.stack(),
                        Math.round(pad + 1.0f),
                        Math.round(ry + 1.0f),
                        piece.shortCode(),
                        color
                    );

                    String label = formatDurability(piece, textMode);
                    float textX = pad + 21.0f;
                    CpucFonts.drawScaled(
                        graphics,
                        CpucFonts.Face.MONO,
                        label,
                        textX,
                        ry + 2.0f,
                        0.88f,
                        low ? HudRenderSupport.COLOR_CRIMSON : theme.textPrimary(),
                        false
                    );

                    GlassRenderer.drawProgressBar(
                        graphics,
                        textX,
                        ry + 13.5f,
                        w - textX - pad,
                        3.0f,
                        barFill,
                        color,
                        ColorMath.lerpArgb(color, 0xFFFFFFFF, 0.22f),
                        HudRenderSupport.COLOR_TRACK_BG
                    );
                }
            }
        } finally {
            HudRenderSupport.endTransform(graphics);
        }
    }

    private static String formatDurability(ArmorPiece piece, DisplayMode mode) {
        return switch (mode) {
            case PERCENT -> piece.percentInt() + "%";
            case RAW -> Integer.toString(piece.remaining());
            case BOTH -> piece.percentInt() + "% " + piece.remaining();
        };
    }

    private List<ArmorPiece> readPlayerArmor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return List.of();
        }
        Player player = mc.player;
        List<ArmorPiece> result = new ArrayList<>(4);
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            ItemStack stack = player.getItemBySlot(ARMOR_SLOTS[i]);
            if (stack.isEmpty() || !stack.isDamageableItem()) {
                continue;
            }
            int max = Math.max(1, stack.getMaxDamage());
            int rem = Math.max(0, max - stack.getDamageValue());
            float ratio = ColorMath.clamp((float) rem / (float) max, 0.0f, 1.0f);
            result.add(new ArmorPiece(stack, rem, max, ratio, ARMOR_CODES[i]));
        }
        return result;
    }

    private List<ArmorPiece> previewPieces() {
        if (previewCache != null) {
            return previewCache;
        }
        boolean bound = HudRenderSupport.areItemComponentsBound(Items.NETHERITE_HELMET)
            && HudRenderSupport.areItemComponentsBound(Items.NETHERITE_CHESTPLATE)
            && HudRenderSupport.areItemComponentsBound(Items.NETHERITE_LEGGINGS)
            && HudRenderSupport.areItemComponentsBound(Items.NETHERITE_BOOTS);

        List<ArmorPiece> list = List.of(
            makePreviewPiece(Items.NETHERITE_HELMET, 0.34f, "H", 407),
            makePreviewPiece(Items.NETHERITE_CHESTPLATE, 0.78f, "Ch", 592),
            makePreviewPiece(Items.NETHERITE_LEGGINGS, 0.19f, "L", 555),
            makePreviewPiece(Items.NETHERITE_BOOTS, 0.62f, "B", 481)
        );
        if (bound) {
            previewCache = list;
        }
        return list;
    }

    private static ArmorPiece makePreviewPiece(net.minecraft.world.item.Item item, float ratio, String shortCode, int syntheticMax) {
        ItemStack stack = HudRenderSupport.safeItemStack(item);
        if (stack.isEmpty()) {
            int max = Math.max(1, syntheticMax);
            int rem = Math.max(1, Math.round(max * ratio));
            return new ArmorPiece(ItemStack.EMPTY, rem, max, ratio, shortCode);
        }
        int max = Math.max(1, stack.getMaxDamage());
        int rem = Math.max(1, Math.round(max * ratio));
        stack.setDamageValue(Math.max(0, max - rem));
        return new ArmorPiece(stack, rem, max, ratio, shortCode);
    }

    public ModeSetting<LayoutMode> layoutSetting() {
        return layout;
    }

    public ModeSetting<DisplayMode> displayModeSetting() {
        return displayMode;
    }

    public NumberSetting lowThresholdSetting() {
        return lowThreshold;
    }

    public BoolSetting warningPulseSetting() {
        return warningPulse;
    }
}

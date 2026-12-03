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
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Crystal PvP Supply Counter HUD displaying live inventory + offhand counts for
 * Totems, End Crystals, Obsidian, Respawn Anchors, Glowstone, Golden Apples,
 * Ender Pearls, and XP Bottles, with pulsing amber/crimson low-stock border warnings.
 */
public final class CrystalSupplyHudModule extends HudModule {
    public enum LayoutMode {
        GRID,
        HORIZONTAL,
        VERTICAL
    }

    public enum SupplyItem {
        TOTEM("Totems", "T", 0xFFFBBF24),
        END_CRYSTAL("Crystals", "C", 0xFFD946EF),
        OBSIDIAN("Obsidian", "O", 0xFF818CF8),
        RESPAWN_ANCHOR("Anchors", "A", 0xFFA855F7),
        GLOWSTONE("Glowstone", "G", 0xFFF59E0B),
        GOLDEN_APPLE("Gapples", "GA", 0xFFFACC15),
        ENDER_PEARL("Pearls", "P", 0xFF2DD4BF),
        XP_BOTTLE("XP Bottles", "XP", 0xFF4ADE80);

        private final String displayName;
        private final String shortTag;
        private final int accentArgb;

        SupplyItem(String displayName, String shortTag, int accentArgb) {
            this.displayName = displayName;
            this.shortTag = shortTag;
            this.accentArgb = accentArgb;
        }

        public String displayName() {
            return displayName;
        }

        public String shortTag() {
            return shortTag;
        }

        public int accentArgb() {
            return accentArgb;
        }
    }

    /**
     * Pure-Java entry for unit testing supply counting without Minecraft bootstrap.
     */
    public record ItemCountEntry(SupplyItem item, int count) {
    }

    /**
     * Immutable snapshot of all 8 tracked Crystal PvP supplies across inventory + offhand.
     */
    public record SupplySnapshot(
        int totems,
        int crystals,
        int obsidian,
        int anchors,
        int glowstone,
        int goldenApples,
        int enderPearls,
        int xpBottles
    ) {
        public static final SupplySnapshot EMPTY = new SupplySnapshot(0, 0, 0, 0, 0, 0, 0, 0);
        public static final SupplySnapshot PREVIEW = new SupplySnapshot(12, 64, 128, 16, 32, 24, 16, 64);

        public static SupplySnapshot fromEntries(Iterable<ItemCountEntry> entries) {
            int totems = 0;
            int crystals = 0;
            int obsidian = 0;
            int anchors = 0;
            int glowstone = 0;
            int gapples = 0;
            int pearls = 0;
            int xp = 0;

            if (entries != null) {
                for (ItemCountEntry entry : entries) {
                    if (entry == null || entry.item() == null || entry.count() <= 0) {
                        continue;
                    }
                    switch (entry.item()) {
                        case TOTEM -> totems += entry.count();
                        case END_CRYSTAL -> crystals += entry.count();
                        case OBSIDIAN -> obsidian += entry.count();
                        case RESPAWN_ANCHOR -> anchors += entry.count();
                        case GLOWSTONE -> glowstone += entry.count();
                        case GOLDEN_APPLE -> gapples += entry.count();
                        case ENDER_PEARL -> pearls += entry.count();
                        case XP_BOTTLE -> xp += entry.count();
                    }
                }
            }
            return new SupplySnapshot(totems, crystals, obsidian, anchors, glowstone, gapples, pearls, xp);
        }

        public static SupplySnapshot fromPlayer(Player player) {
            if (player == null) {
                return EMPTY;
            }
            int totems = 0;
            int crystals = 0;
            int obsidian = 0;
            int anchors = 0;
            int glowstone = 0;
            int gapples = 0;
            int pearls = 0;
            int xp = 0;

            Inventory inv = player.getInventory();
            List<ItemStack> mainSlots = inv.getNonEquipmentItems();
            for (int i = 0; i < mainSlots.size(); i++) {
                ItemStack stack = mainSlots.get(i);
                if (stack.isEmpty()) {
                    continue;
                }
                SupplyItem kind = classify(stack);
                if (kind != null) {
                    int c = stack.getCount();
                    switch (kind) {
                        case TOTEM -> totems += c;
                        case END_CRYSTAL -> crystals += c;
                        case OBSIDIAN -> obsidian += c;
                        case RESPAWN_ANCHOR -> anchors += c;
                        case GLOWSTONE -> glowstone += c;
                        case GOLDEN_APPLE -> gapples += c;
                        case ENDER_PEARL -> pearls += c;
                        case XP_BOTTLE -> xp += c;
                    }
                }
            }

            ItemStack offhand = player.getOffhandItem();
            if (!offhand.isEmpty()) {
                SupplyItem kind = classify(offhand);
                if (kind != null) {
                    int c = offhand.getCount();
                    switch (kind) {
                        case TOTEM -> totems += c;
                        case END_CRYSTAL -> crystals += c;
                        case OBSIDIAN -> obsidian += c;
                        case RESPAWN_ANCHOR -> anchors += c;
                        case GLOWSTONE -> glowstone += c;
                        case GOLDEN_APPLE -> gapples += c;
                        case ENDER_PEARL -> pearls += c;
                        case XP_BOTTLE -> xp += c;
                    }
                }
            }

            return new SupplySnapshot(totems, crystals, obsidian, anchors, glowstone, gapples, pearls, xp);
        }

        private static SupplyItem classify(ItemStack stack) {
            if (stack.is(Items.TOTEM_OF_UNDYING)) return SupplyItem.TOTEM;
            if (stack.is(Items.END_CRYSTAL)) return SupplyItem.END_CRYSTAL;
            if (stack.is(Items.OBSIDIAN)) return SupplyItem.OBSIDIAN;
            if (stack.is(Items.RESPAWN_ANCHOR)) return SupplyItem.RESPAWN_ANCHOR;
            if (stack.is(Items.GLOWSTONE)) return SupplyItem.GLOWSTONE;
            if (stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE)) return SupplyItem.GOLDEN_APPLE;
            if (stack.is(Items.ENDER_PEARL)) return SupplyItem.ENDER_PEARL;
            if (stack.is(Items.EXPERIENCE_BOTTLE)) return SupplyItem.XP_BOTTLE;
            return null;
        }

        public int countOf(SupplyItem item) {
            return switch (item) {
                case TOTEM -> totems;
                case END_CRYSTAL -> crystals;
                case OBSIDIAN -> obsidian;
                case RESPAWN_ANCHOR -> anchors;
                case GLOWSTONE -> glowstone;
                case GOLDEN_APPLE -> goldenApples;
                case ENDER_PEARL -> enderPearls;
                case XP_BOTTLE -> xpBottles;
            };
        }

        public boolean isLowTotems(int threshold) {
            return totems < Math.max(1, threshold);
        }

        public boolean isLowCrystals(int threshold) {
            return crystals < Math.max(1, threshold);
        }

        public boolean isWarning(int totemThreshold, int crystalThreshold) {
            return isLowTotems(totemThreshold) || isLowCrystals(crystalThreshold);
        }

        public boolean isCritical(int totemThreshold, int crystalThreshold) {
            int critTotem = Math.max(1, totemThreshold / 2);
            int critCrystal = Math.max(4, crystalThreshold / 2);
            return totems == 0 || crystals == 0 || totems <= critTotem || crystals <= critCrystal;
        }
    }

    private final ModeSetting<LayoutMode> layout;
    private final NumberSetting lowTotemThreshold;
    private final NumberSetting lowCrystalThreshold;
    private final BoolSetting showZeroItems;

    private final SpringFloat warningSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);
    private Map<SupplyItem, ItemStack> iconCache;

    public CrystalSupplyHudModule() {
        super(
            "crystal_supply",
            "Crystal Supply",
            "Live CPvP inventory + offhand supply readout with low-totem and low-crystal warning glow.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.0f, 1.0f,
            8.0f, -22.0f,
            0.82f,
            166.0f, 58.0f
        );

        this.layout = modeSetting("layout", "Layout", "Widget arrangement mode.", LayoutMode.GRID);
        this.lowTotemThreshold = numberSetting("low_totem_threshold", "Low Totem Alert", "Warn when Totem count drops below this threshold.", 4.0, 1.0, 16.0, 1.0, "");
        this.lowCrystalThreshold = numberSetting("low_crystal_threshold", "Low Crystal Alert", "Warn when End Crystal count drops below this threshold.", 16.0, 4.0, 128.0, 4.0, "");
        this.showZeroItems = boolSetting("show_zero_items", "Show Zero Counts", "Keep items visible even when you have 0 in inventory.", true);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        Minecraft mc = Minecraft.getInstance();
        SupplySnapshot snapshot = previewMode
            ? SupplySnapshot.PREVIEW
            : (mc != null && mc.player != null ? SupplySnapshot.fromPlayer(mc.player) : SupplySnapshot.EMPTY);

        int totemThresh = lowTotemThreshold.getInt();
        int crystalThresh = lowCrystalThreshold.getInt();
        boolean lowTotems = snapshot.isLowTotems(totemThresh);
        boolean lowCrystals = snapshot.isLowCrystals(crystalThresh);
        boolean warning = !previewMode && (lowTotems || lowCrystals);
        boolean critical = !previewMode && snapshot.isCritical(totemThresh, crystalThresh);

        float dt = HudRenderSupport.frameDelta();
        warningSpring.setTarget(warning ? 1.0f : 0.0f);
        float warnFactor = ColorMath.clamp(warningSpring.update(dt), 0.0f, 1.0f);

        List<SupplyItem> visible = new ArrayList<>(SupplyItem.values().length);
        for (SupplyItem item : SupplyItem.values()) {
            if (showZeroItems.isEnabled() || snapshot.countOf(item) > 0 || previewMode) {
                visible.add(item);
            }
        }
        if (visible.isEmpty()) {
            if (!previewMode) {
                return;
            }
            visible.add(SupplyItem.TOTEM);
            visible.add(SupplyItem.END_CRYSTAL);
        }

        LayoutMode mode = layout.get();
        float pad = 7.0f;
        float w;
        float h;
        switch (mode) {
            case GRID -> {
                int cols = Math.min(4, visible.size());
                int rows = (int) Math.ceil(visible.size() / (double) cols);
                w = pad * 2.0f + cols * 36.0f + Math.max(0, cols - 1) * 4.0f;
                h = pad * 2.0f + rows * 22.0f + Math.max(0, rows - 1) * 4.0f;
            }
            case HORIZONTAL -> {
                w = pad * 2.0f + visible.size() * 34.0f + Math.max(0, visible.size() - 1) * 3.0f;
                h = pad * 2.0f + 22.0f;
            }
            case VERTICAL -> {
                w = 104.0f;
                h = pad * 2.0f + visible.size() * 19.0f + Math.max(0, visible.size() - 1) * 2.0f;
            }
            default -> {
                w = 166.0f;
                h = 58.0f;
            }
        }

        HudRenderSupport.updateSize(this, w, h);

        Theme theme = HudRenderSupport.theme();
        float elapsed = HudRenderSupport.elapsedSeconds();
        float pulse = 0.5f + 0.5f * (float) Math.sin(elapsed * (critical ? 7.5f : 4.5f));

        HudRenderSupport.beginTransform(graphics, this);
        try {
            HudRenderSupport.drawBackdrop(graphics, this, w, h, 0.48f, warnFactor * 0.45f);

            // Pulsing warm amber/crimson border glow when Totems or Crystals drop below threshold
            if (warnFactor > 0.01f) {
                int rimColor = critical
                    ? ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, 0.45f + 0.55f * pulse)
                    : ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, pulse * 0.45f);
                HudRenderSupport.drawWarningRim(graphics, this, w, h, rimColor, warnFactor * (0.55f + 0.40f * pulse), 1.35f);
            }

            if (mode == LayoutMode.GRID) {
                int cols = Math.min(4, visible.size());
                for (int i = 0; i < visible.size(); i++) {
                    int col = i % cols;
                    int row = i / cols;
                    float cx = pad + col * 40.0f;
                    float cy = pad + row * 26.0f;
                    drawCompactCell(graphics, visible.get(i), snapshot.countOf(visible.get(i)), cx, cy, 36.0f, 22.0f, lowTotems, lowCrystals, pulse, theme);
                }
            } else if (mode == LayoutMode.HORIZONTAL) {
                for (int i = 0; i < visible.size(); i++) {
                    float cx = pad + i * 37.0f;
                    drawCompactCell(graphics, visible.get(i), snapshot.countOf(visible.get(i)), cx, pad, 34.0f, 22.0f, lowTotems, lowCrystals, pulse, theme);
                }
            } else {
                for (int i = 0; i < visible.size(); i++) {
                    SupplyItem item = visible.get(i);
                    int count = snapshot.countOf(item);
                    float ry = pad + i * 21.0f;
                    boolean itemLow = (item == SupplyItem.TOTEM && lowTotems) || (item == SupplyItem.END_CRYSTAL && lowCrystals);

                    if (itemLow) {
                        int lowCol = ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, pulse);
                        GlassRenderer.drawRoundedRect(
                            graphics,
                            pad - 2.0f,
                            ry,
                            w - (pad - 2.0f) * 2.0f,
                            18.0f,
                            CornerRadii.uniform(4.5f),
                            ColorMath.withAlphaF(lowCol, 0.14f),
                            ColorMath.withAlphaF(lowCol, 0.55f),
                            0.75f
                        );
                    }

                    HudRenderSupport.drawItemOrBadge(
                        graphics,
                        iconFor(item),
                        Math.round(pad + 1.0f),
                        Math.round(ry + 1.0f),
                        item.shortTag(),
                        item.accentArgb()
                    );
                    CpucFonts.drawUi(graphics, item.displayName(), Math.round(pad + 20.0f), Math.round(ry + 5.0f), theme.textSecondary());

                    String countStr = Integer.toString(count);
                    int countColor = resolveCountColor(item, count, itemLow, pulse, theme);
                    int cw = CpucFonts.width(CpucFonts.Face.MONO, countStr);
                    CpucFonts.drawMono(graphics, countStr, Math.round(w - pad - cw - 2.0f), Math.round(ry + 5.0f), countColor);
                }
            }
        } finally {
            HudRenderSupport.endTransform(graphics);
        }
    }

    private void drawCompactCell(
        GuiGraphicsExtractor graphics,
        SupplyItem item,
        int count,
        float x,
        float y,
        float w,
        float h,
        boolean lowTotems,
        boolean lowCrystals,
        float pulse,
        Theme theme
    ) {
        boolean itemLow = (item == SupplyItem.TOTEM && lowTotems) || (item == SupplyItem.END_CRYSTAL && lowCrystals);
        int bg = itemLow
            ? ColorMath.withAlphaF(ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, pulse), 0.18f)
            : ColorMath.withAlphaF(0xFFFFFFFF, 0.045f);
        int border = itemLow
            ? ColorMath.withAlphaF(ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, pulse), 0.72f)
            : ColorMath.withAlphaF(0xFFFFFFFF, 0.10f);

        GlassRenderer.drawRoundedRect(graphics, x, y, w, h, CornerRadii.uniform(5.0f), bg, border, 0.75f);
        HudRenderSupport.drawItemOrBadge(
            graphics,
            iconFor(item),
            Math.round(x + 2.0f),
            Math.round(y + 3.0f),
            item.shortTag(),
            item.accentArgb()
        );

        String countStr = Integer.toString(count);
        int countColor = resolveCountColor(item, count, itemLow, pulse, theme);
        int cw = CpucFonts.width(CpucFonts.Face.MONO, countStr);
        float textScale = countStr.length() >= 3 ? 0.82f : 0.92f;
        CpucFonts.drawScaled(
            graphics,
            CpucFonts.Face.MONO,
            countStr,
            x + w - cw * textScale - 3.0f,
            y + (h - 8.0f * textScale) * 0.5f,
            textScale,
            countColor,
            false
        );
    }

    private static int resolveCountColor(SupplyItem item, int count, boolean itemLow, float pulse, Theme theme) {
        if (count <= 0) {
            return (item == SupplyItem.TOTEM || item == SupplyItem.END_CRYSTAL)
                ? HudRenderSupport.COLOR_CRIMSON
                : theme.textMuted();
        }
        if (itemLow) {
            return ColorMath.lerpArgb(HudRenderSupport.COLOR_AMBER, HudRenderSupport.COLOR_CRIMSON, pulse * 0.8f);
        }
        return theme.textPrimary();
    }

    private ItemStack iconFor(SupplyItem item) {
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
            iconCache = new EnumMap<>(SupplyItem.class);
        }
        ItemStack stack = HudRenderSupport.safeItemStack(mcItem);
        if (!stack.isEmpty()) {
            iconCache.put(item, stack);
        }
        return stack;
    }

    private static Item backingItem(SupplyItem item) {
        return switch (item) {
            case TOTEM -> Items.TOTEM_OF_UNDYING;
            case END_CRYSTAL -> Items.END_CRYSTAL;
            case OBSIDIAN -> Items.OBSIDIAN;
            case RESPAWN_ANCHOR -> Items.RESPAWN_ANCHOR;
            case GLOWSTONE -> Items.GLOWSTONE;
            case GOLDEN_APPLE -> Items.ENCHANTED_GOLDEN_APPLE;
            case ENDER_PEARL -> Items.ENDER_PEARL;
            case XP_BOTTLE -> Items.EXPERIENCE_BOTTLE;
        };
    }

    public ModeSetting<LayoutMode> layoutSetting() {
        return layout;
    }

    public NumberSetting lowTotemThresholdSetting() {
        return lowTotemThreshold;
    }

    public NumberSetting lowCrystalThresholdSetting() {
        return lowCrystalThreshold;
    }

    public BoolSetting showZeroItemsSetting() {
        return showZeroItems;
    }
}

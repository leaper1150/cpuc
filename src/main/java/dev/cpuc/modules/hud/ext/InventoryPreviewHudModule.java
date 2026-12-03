package dev.cpuc.modules.hud.ext;

import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.modules.hud.HudRenderSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/**
 * Live translucent 9x3 frosted-glass Inventory Preview widget displaying shulkers,
 * spare totems, pearls, crystals, and armor at a glance.
 * Uses {@link HudRenderSupport#safeItemStack} and {@link HudRenderSupport#drawItemOrBadge}
 * so Title-Screen HUD Editor previews never throw {@code Components not bound yet}.
 */
public final class InventoryPreviewHudModule extends HudModule {
    private static final int COLS = 9;
    private static final int ROWS = 3;
    private static final int CELL_SIZE = 18;
    private static final float PAD = 6.0f;
    private static final float HEADER_H = 11.0f;

    private final BoolSetting showHeader;
    private final BoolSetting highlightKeyItems;
    private final BoolSetting showSlotGrid;

    public InventoryPreviewHudModule() {
        super(
            "inventory_preview",
            "Inventory Preview",
            "Live translucent 9x3 frosted-glass inventory grid showing shulkers, spare totems, pearls, and armor.",
            Category.HUD,
            false,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 1.0f,
            0.0f, -104.0f,
            0.72f,
            COLS * CELL_SIZE + PAD * 2.0f,
            ROWS * CELL_SIZE + PAD * 2.0f
        );

        this.showHeader = boolSetting("show_header", "Show Header", "Display compact INVENTORY label and used slot counter.", false);
        this.highlightKeyItems = boolSetting("highlight_key_items", "Highlight CPvP Items", "Subtle accent glow behind Totems, Shulkers, Crystals, and Pearls.", true);
        this.showSlotGrid = boolSetting("show_slot_grid", "Show Slot Wells", "Render subtle recessed glass cells for each inventory slot.", true);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        Minecraft mc = Minecraft.getInstance();
        boolean usePreview = previewMode || mc == null || mc.player == null;
        Theme theme = ExtHudSupport.theme();

        boolean headerOn = showHeader.isEnabled();
        float gridW = COLS * CELL_SIZE;
        float gridH = ROWS * CELL_SIZE;
        float w = gridW + PAD * 2.0f;
        float h = gridH + PAD * 2.0f + (headerOn ? HEADER_H : 0.0f);
        ExtHudSupport.updateSize(this, w, h);

        int occupiedCount = 0;
        if (!usePreview) {
            Inventory inv = mc.player.getInventory();
            for (int slot = 9; slot < 36; slot++) {
                if (!inv.getItem(slot).isEmpty()) {
                    occupiedCount++;
                }
            }
        } else {
            occupiedCount = 11;
        }

        ExtHudSupport.beginTransform(graphics, this);
        ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.45f, 0.08f);

        float gridTopY = PAD;
        if (headerOn) {
            CpucFonts.drawKicker(
                graphics,
                "INVENTORY",
                PAD + 1.0f,
                PAD - 0.5f,
                ColorMath.withAlphaF(theme.textSecondary(), 0.85f),
                0.60f
            );
            String capText = occupiedCount + "/27";
            float capW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, capText, 0.64f);
            int capCol = occupiedCount >= 25 ? ExtHudSupport.COLOR_AMBER : theme.textSecondary();
            CpucFonts.drawScaled(
                graphics,
                CpucFonts.Face.MONO,
                capText,
                w - PAD - capW - 1.0f,
                PAD - 1.0f,
                0.64f,
                ColorMath.withAlphaF(capCol, 0.90f),
                false
            );
            gridTopY += HEADER_H;
        }

        Inventory liveInv = usePreview ? null : mc.player.getInventory();

        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int idx = row * COLS + col;
                float cellX = PAD + col * CELL_SIZE;
                float cellY = gridTopY + row * CELL_SIZE;

                ItemStack stack = ItemStack.EMPTY;
                int displayCount = 0;
                String previewCode = null;
                int highlightColor = 0;

                if (usePreview) {
                    PreviewSlot sample = sampleSlot(idx);
                    if (sample != null) {
                        stack = HudRenderSupport.safeItemStack(sample.item());
                        displayCount = sample.count();
                        previewCode = sample.code();
                        highlightColor = sample.accentColor(theme);
                    }
                } else {
                    stack = liveInv.getItem(9 + idx);
                    if (!stack.isEmpty()) {
                        displayCount = stack.getCount();
                        highlightColor = classifyCpvpAccent(stack.getItem(), theme);
                    }
                }

                boolean hasItem = (usePreview && previewCode != null) || !stack.isEmpty();

                if (showSlotGrid.isEnabled() || (highlightKeyItems.isEnabled() && highlightColor != 0)) {
                    int fillCol;
                    int borderCol;
                    if (highlightKeyItems.isEnabled() && highlightColor != 0) {
                        fillCol = ColorMath.withAlphaF(highlightColor, 0.14f);
                        borderCol = ColorMath.withAlphaF(highlightColor, 0.42f);
                    } else {
                        fillCol = ColorMath.withAlphaF(0xFF0A101C, 0.42f);
                        borderCol = ColorMath.withAlphaF(0xFFFFFFFF, 0.08f);
                    }
                    GlassRenderer.drawRoundedRect(
                        graphics,
                        cellX + 0.75f,
                        cellY + 0.75f,
                        CELL_SIZE - 1.5f,
                        CELL_SIZE - 1.5f,
                        CornerRadii.uniform(3.0f),
                        fillCol,
                        borderCol,
                        0.65f
                    );
                }

                if (!hasItem) {
                    continue;
                }

                int ix = Math.round(cellX + 1.0f);
                int iy = Math.round(cellY + 1.0f);
                int badgeAccent = highlightColor != 0 ? highlightColor : theme.accentPrimary();
                HudRenderSupport.drawItemOrBadge(
                    graphics,
                    stack,
                    ix,
                    iy,
                    previewCode != null ? previewCode : "•",
                    badgeAccent
                );

                // Crisp tabular stack count in bottom-right of slot
                if (displayCount > 1) {
                    String cnt = Integer.toString(displayCount);
                    float cs = 0.66f;
                    float cw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, cnt, cs);
                    float ch = CpucFonts.lineHeight() * cs;
                    CpucFonts.drawScaled(
                        graphics,
                        CpucFonts.Face.MONO,
                        cnt,
                        cellX + CELL_SIZE - cw - 1.5f,
                        cellY + CELL_SIZE - ch - 0.5f,
                        cs,
                        0xFFF8FAFC,
                        true
                    );
                }

                // Subtle durability micro-bar for damaged gear
                if (!stack.isEmpty() && stack.isDamaged() && stack.getMaxDamage() > 0) {
                    float ratio = ColorMath.clamp(1.0f - (float) stack.getDamageValue() / stack.getMaxDamage(), 0.0f, 1.0f);
                    int barCol = ratio < 0.25f
                        ? ExtHudSupport.COLOR_CRIMSON
                        : (ratio < 0.60f ? ExtHudSupport.COLOR_AMBER : ExtHudSupport.COLOR_EMERALD);
                    float bw = (CELL_SIZE - 5.0f) * ratio;
                    GlassRenderer.drawRoundedRect(graphics, cellX + 2.5f, cellY + CELL_SIZE - 3.2f, CELL_SIZE - 5.0f, 1.6f, 0.5f, 0xCC060912);
                    if (bw > 0.5f) {
                        GlassRenderer.drawRoundedRect(graphics, cellX + 2.5f, cellY + CELL_SIZE - 3.2f, bw, 1.6f, 0.5f, barCol);
                    }
                }
            }
        }

        ExtHudSupport.endTransform(graphics);
    }

    private static int classifyCpvpAccent(Item item, Theme theme) {
        if (item == null) {
            return 0;
        }
        if (item == Items.TOTEM_OF_UNDYING) {
            return ExtHudSupport.COLOR_GOLD;
        }
        if (item == Items.END_CRYSTAL) {
            return theme.accentSecondary();
        }
        if (item == Items.ENDER_PEARL) {
            return theme.accentPrimary();
        }
        if (item == Items.ENCHANTED_GOLDEN_APPLE || item == Items.GOLDEN_APPLE) {
            return ExtHudSupport.COLOR_AMBER;
        }
        if (item instanceof BlockItem blockItem && blockItem.getBlock() instanceof ShulkerBoxBlock) {
            return 0xFFC084FC;
        }
        return 0;
    }

    private static PreviewSlot sampleSlot(int idx) {
        return switch (idx) {
            case 0 -> new PreviewSlot(Items.TOTEM_OF_UNDYING, 1, "TO", 0xFFFBBF24);
            case 1 -> new PreviewSlot(Items.TOTEM_OF_UNDYING, 1, "TO", 0xFFFBBF24);
            case 2 -> new PreviewSlot(Items.TOTEM_OF_UNDYING, 1, "TO", 0xFFFBBF24);
            case 3 -> new PreviewSlot(Items.END_CRYSTAL, 64, "EC", 0);
            case 4 -> new PreviewSlot(Items.OBSIDIAN, 64, "OB", 0);
            case 5 -> new PreviewSlot(Items.ENDER_PEARL, 16, "EP", 0);
            case 6 -> new PreviewSlot(Items.EXPERIENCE_BOTTLE, 64, "XP", 0);
            case 7 -> new PreviewSlot(Items.ENCHANTED_GOLDEN_APPLE, 12, "GA", 0xFFF59E0B);
            case 9 -> new PreviewSlot(Items.SHULKER_BOX, 1, "SH", 0xFFC084FC);
            case 10 -> new PreviewSlot(Items.SHULKER_BOX, 1, "SH", 0xFF38BDF8);
            case 18 -> new PreviewSlot(Items.NETHERITE_HELMET, 1, "NH", 0);
            default -> null;
        };
    }

    private record PreviewSlot(Item item, int count, String code, int fixedAccent) {
        int accentColor(Theme theme) {
            if (fixedAccent != 0) {
                return fixedAccent;
            }
            if (item == Items.END_CRYSTAL) {
                return theme.accentSecondary();
            }
            if (item == Items.ENDER_PEARL) {
                return theme.accentPrimary();
            }
            return 0;
        }
    }
}

package dev.cpuc.modules.qol;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.cpuc.CpucClient;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.modules.animations.GlassHotbarModule;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/**
 * Two indispensable Crystal PvP inventory QoL utilities:
 * <ul>
 *   <li><b>Shulker Preview</b>: Hovering any Shulker Box in an inventory screen displays a sleek
 *       frosted-glass 9×3 mini-grid of its {@link DataComponents#CONTAINER} ({@link ItemContainerContents})
 *       items right beside the tooltip.</li>
 *   <li><b>Hotbar Slot Locking</b> (bound to {@link KeybindManager#BIND_SLOT_LOCK}): Locks/unlocks
 *       the selected hotbar slot, blocks accidental {@code Q}/drop on locked slots, persists lock state,
 *       and renders a crisp micro lock badge on both CPUC's Glass Hotbar and the vanilla hotbar.</li>
 * </ul>
 */
public final class ShulkerPreviewSlotLockModule extends Module {
    public static final String ID = "shulker_preview_slot_lock";

    public static final int HOTBAR_SLOTS = 9;
    private static final int SHULKER_COLS = 9;
    private static final int SHULKER_ROWS = 3;
    private static final int SHULKER_SIZE = SHULKER_COLS * SHULKER_ROWS;
    private static final int LOCK_COLOR = 0xFFFBBF24; // Warm luminous gold

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String LOCK_FILE_NAME = "slot_locks.json";

    private final BoolSetting shulkerPreviewEnabled;
    private final BoolSetting showShulkerHeader;
    private final BoolSetting slotLockEnabled;
    private final BoolSetting preventInventoryDrop;
    private final BoolSetting showLockBadge;

    private final BitSet lockedHotbarSlots = new BitSet(HOTBAR_SLOTS);
    private final long[] blockedPulseMs = new long[HOTBAR_SLOTS];
    private final Path lockStoragePath;

    // Brief HUD toast feedback when locking/unlocking a slot
    private String feedbackText = "";
    private long feedbackUntilMs = 0L;
    private boolean feedbackLocked = false;

    public ShulkerPreviewSlotLockModule() {
        this(resolveDefaultLockPath());
    }

    public ShulkerPreviewSlotLockModule(Path lockStoragePath) {
        super(
            ID,
            "Shulker Preview & Slot Lock",
            "Frosted-glass 9x3 Shulker Box hover preview and hotbar slot locking to prevent accidental Q-drops.",
            Category.CHAT_QOL,
            true
        );

        this.lockStoragePath = lockStoragePath;

        this.shulkerPreviewEnabled = boolSetting(
            "shulker_preview_enabled",
            "Shulker Box Preview",
            "Render a frosted-glass 9x3 item grid preview beside the tooltip when hovering a Shulker Box.",
            true
        );
        this.showShulkerHeader = boolSetting(
            "show_shulker_header",
            "Show Shulker Header",
            "Display the Shulker Box name and occupied slot count above the 9x3 preview grid.",
            true
        );
        this.slotLockEnabled = boolSetting(
            "slot_lock_enabled",
            "Hotbar Slot Locking",
            "Allow locking hotbar slots via the Slot Lock keybind to cancel accidental item drops.",
            true
        );
        this.preventInventoryDrop = boolSetting(
            "prevent_inventory_drop",
            "Block Inventory Q-Drop",
            "Also block pressing Q to throw locked hotbar slots while inside inventory screens.",
            true
        );
        this.showLockBadge = boolSetting(
            "show_lock_badge",
            "Show Lock Badges",
            "Render a crisp golden lock badge on locked hotbar slots in the HUD and inventory.",
            true
        );

        loadLockedSlotsQuietly();
    }

    private static Path resolveDefaultLockPath() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(CpucClient.MOD_ID).resolve(LOCK_FILE_NAME);
        } catch (Throwable ignored) {
            return Path.of("config", CpucClient.MOD_ID, LOCK_FILE_NAME);
        }
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    // -------------------------------------------------------------------------
    // Hotbar Slot Lock State & Actions
    // -------------------------------------------------------------------------

    public boolean isSlotLocked(int hotbarSlot) {
        return hotbarSlot >= 0 && hotbarSlot < HOTBAR_SLOTS && lockedHotbarSlots.get(hotbarSlot);
    }

    public void setSlotLocked(int hotbarSlot, boolean locked) {
        if (hotbarSlot < 0 || hotbarSlot >= HOTBAR_SLOTS) {
            return;
        }
        lockedHotbarSlots.set(hotbarSlot, locked);
        saveLockedSlotsQuietly();
    }

    public boolean toggleSlotLock(int hotbarSlot) {
        if (hotbarSlot < 0 || hotbarSlot >= HOTBAR_SLOTS) {
            return false;
        }
        boolean next = !lockedHotbarSlots.get(hotbarSlot);
        lockedHotbarSlots.set(hotbarSlot, next);
        saveLockedSlotsQuietly();
        return next;
    }

    /**
     * Driven by {@link KeybindManager#BIND_SLOT_LOCK}.
     */
    public void toggleSelectedHotbarSlot() {
        if (!isModuleActive() || !slotLockEnabled.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        int selected = mc.player.getInventory().getSelectedSlot();
        if (selected < 0 || selected >= HOTBAR_SLOTS) {
            return;
        }
        boolean nowLocked = toggleSlotLock(selected);
        blockedPulseMs[selected] = System.currentTimeMillis();
        feedbackLocked = nowLocked;
        feedbackText = (nowLocked ? "Locked" : "Unlocked") + " Slot " + (selected + 1);
        feedbackUntilMs = System.currentTimeMillis() + 1_350L;

        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc != null) {
            cpuc.playTactileClick(nowLocked ? 1.38f : 0.92f);
        }
    }

    /**
     * Checked by {@code SlotLockPlayerMixin} in {@code LocalPlayer.drop(boolean)}.
     */
    public boolean shouldCancelHotbarDrop(int selectedSlot) {
        if (!isModuleActive() || !slotLockEnabled.get()) {
            return false;
        }
        if (isSlotLocked(selectedSlot)) {
            blockedPulseMs[selectedSlot] = System.currentTimeMillis();
            feedbackLocked = true;
            feedbackText = "Slot " + (selectedSlot + 1) + " Locked";
            feedbackUntilMs = System.currentTimeMillis() + 900L;
            CpucClient cpuc = CpucClient.getInstance();
            if (cpuc != null) {
                cpuc.playTactileClick(0.75f);
            }
            return true;
        }
        return false;
    }

    /**
     * Checked by {@code ShulkerPreviewScreenMixin} when Q-dropping from an inventory screen.
     */
    public boolean shouldCancelInventoryThrow(int containerSlotIndex) {
        if (!isModuleActive() || !slotLockEnabled.get() || !preventInventoryDrop.get()) {
            return false;
        }
        if (isSlotLocked(containerSlotIndex)) {
            blockedPulseMs[containerSlotIndex] = System.currentTimeMillis();
            CpucClient cpuc = CpucClient.getInstance();
            if (cpuc != null) {
                cpuc.playTactileClick(0.75f);
            }
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Shulker Box Detection & Frosted-Glass 9×3 Preview Rendering
    // -------------------------------------------------------------------------

    public boolean isShulkerPreviewActive() {
        return isModuleActive() && shulkerPreviewEnabled.get();
    }

    public static boolean isShulkerBox(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof ShulkerBoxBlock;
    }

    public static int resolveShulkerAccent(ItemStack stack, int fallbackAccent) {
        if (stack != null && stack.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock shulker) {
            DyeColor dye = shulker.getColor();
            if (dye != null) {
                return 0xFF000000 | (dye.getTextureDiffuseColor() & 0x00FFFFFF);
            }
        }
        return fallbackAccent;
    }

    /**
     * Renders the sleek frosted-glass 9×3 Shulker Box container preview beside the hovered tooltip.
     */
    public void renderShulkerPreview(GuiGraphicsExtractor gui, ItemStack shulkerStack, int mouseX, int mouseY) {
        if (!isShulkerPreviewActive() || !isShulkerBox(shulkerStack)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return;
        }

        ItemContainerContents contents = shulkerStack.get(DataComponents.CONTAINER);
        NonNullList<ItemStack> items = NonNullList.withSize(SHULKER_SIZE, ItemStack.EMPTY);
        if (contents != null) {
            contents.copyInto(items);
        }

        int nonEmptyCount = 0;
        for (int i = 0; i < SHULKER_SIZE; i++) {
            if (!items.get(i).isEmpty()) {
                nonEmptyCount++;
            }
        }

        CpucClient cpuc = CpucClient.getInstance();
        Theme theme = cpuc != null && cpuc.themeManager() != null ? cpuc.themeManager().getRenderedTheme() : null;
        GlassStyle baseStyle = cpuc != null && cpuc.themeManager() != null ? cpuc.currentGlassStyle() : GlassStyle.PRISM_DEFAULT;
        int accent = resolveShulkerAccent(shulkerStack, theme != null ? theme.accentPrimary() : 0xFFA855F7);

        float cell = 18.0f;
        float gap = 2.0f;
        float pad = 7.0f;
        float headerH = showShulkerHeader.get() ? 16.0f : 0.0f;
        float gridW = SHULKER_COLS * cell + (SHULKER_COLS - 1) * gap;
        float gridH = SHULKER_ROWS * cell + (SHULKER_ROWS - 1) * gap;
        float panelW = gridW + pad * 2.0f;
        float panelH = gridH + pad * 2.0f + headerH;

        int screenW = gui.guiWidth();
        int screenH = gui.guiHeight();

        // Position beside cursor/tooltip: prefer right-below cursor, flip left/up when near edges
        float px = mouseX + 14.0f;
        float py = mouseY + 24.0f;
        if (px + panelW > screenW - 6.0f) {
            px = Math.max(6.0f, mouseX - panelW - 14.0f);
        }
        if (py + panelH > screenH - 6.0f) {
            py = Math.max(6.0f, mouseY - panelH - 12.0f);
        }

        // Advance GUI stratum so preview sits cleanly above container slot items
        gui.nextStratum();

        GlassStyle previewStyle = new GlassStyle(
            accent,
            baseStyle.accentSecondary(),
            baseStyle.accentTertiary(),
            baseStyle.glassBaseColor(),
            Math.max(0.80f, baseStyle.glassOpacity()),
            baseStyle.blurStrength(),
            baseStyle.grainIntensity(),
            Math.min(10.0f, baseStyle.cornerRadius()),
            baseStyle.borderOpacity(),
            baseStyle.shadowOpacity(),
            baseStyle.cardShaderIntensity()
        );
        CornerRadii panelRadii = CornerRadii.uniform(Math.min(10.0f, previewStyle.cornerRadius()));

        // 1. Frosted-glass panel backdrop + tinted rim
        GlassRenderer.drawGlassPanel(gui, px, py, panelW, panelH, panelRadii, previewStyle, 0.72f, 0.24f);
        GlassRenderer.drawRoundedRect(
            gui, px, py, panelW, panelH, panelRadii,
            GlassRenderer.withAlpha(accent, 0.06f),
            GlassRenderer.withAlpha(accent, 0.58f),
            1.0f
        );

        // 2. Optional sleek header with shulker name & fill ratio badge
        if (showShulkerHeader.get()) {
            String title = shulkerStack.getHoverName().getString();
            if (title.length() > 22) {
                title = title.substring(0, 21) + "…";
            }
            String countBadge = nonEmptyCount + "/" + SHULKER_SIZE;
            float titleY = py + pad - 1.0f;

            GlassRenderer.drawDiamondAccent(gui, px + pad + 3.0f, titleY + 4.0f, 4.4f, accent);
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI_BOLD, title, px + pad + 9.0f, titleY, 0.76f, 0xFFF8FAFC, true);

            float badgeW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, countBadge, 0.72f);
            CpucFonts.drawScaled(
                gui, CpucFonts.Face.MONO, countBadge,
                px + panelW - pad - badgeW, titleY + 0.5f,
                0.72f,
                GlassRenderer.withAlpha(accent, 0.95f),
                false
            );
        }

        // 3. 9×3 mini-grid wells + real item sprites + count/durability decorations
        float gridTop = py + pad + headerH;
        int wellFill = GlassRenderer.withAlpha(0xFF0A101E, 0.74f);
        int wellBorder = GlassRenderer.withAlpha(0xFFFFFFFF, 0.10f);
        int occupiedBorder = GlassRenderer.withAlpha(accent, 0.32f);
        CornerRadii cellRadii = CornerRadii.uniform(3.5f);

        for (int row = 0; row < SHULKER_ROWS; row++) {
            for (int col = 0; col < SHULKER_COLS; col++) {
                int idx = row * SHULKER_COLS + col;
                ItemStack slotStack = items.get(idx);
                float cx = px + pad + col * (cell + gap);
                float cy = gridTop + row * (cell + gap);

                GlassRenderer.drawRoundedRect(
                    gui, cx, cy, cell, cell, cellRadii,
                    wellFill,
                    slotStack.isEmpty() ? wellBorder : occupiedBorder,
                    0.75f
                );

                if (!slotStack.isEmpty()) {
                    int ix = Math.round(cx + 1.0f);
                    int iy = Math.round(cy + 1.0f);
                    gui.item(slotStack, ix, iy);
                    gui.itemDecorations(mc.font, slotStack, ix, iy);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Lock Badge Rendering (HUD Hotbar + Inventory Slots)
    // -------------------------------------------------------------------------

    public void onHudExtract(HudExtractEvent event) {
        if (!isModuleActive() || !slotLockEnabled.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.player.isSpectator()) {
            return;
        }
        if (mc.gui != null && mc.gui.hud != null && mc.gui.hud.isHidden()) {
            return;
        }

        GuiGraphicsExtractor gui = event.graphics();
        int screenW = event.screenWidth();
        int screenH = event.screenHeight();

        // Compute exact hotbar slot layout matching GlassHotbarModule when enabled, or vanilla hotbar otherwise
        CpucClient cpuc = CpucClient.getInstance();
        GlassHotbarModule glassHotbar = cpuc != null
            ? cpuc.moduleManager().getByClass(GlassHotbarModule.class).orElse(null)
            : null;
        boolean usingGlassHotbar = glassHotbar != null && glassHotbar.shouldReplaceVanilla();

        float barX;
        float barY;
        float slotPadX;
        float slotPadY;
        if (usingGlassHotbar) {
            float barW = HOTBAR_SLOTS * 20.0f + 8.0f;
            float barH = 26.0f;
            barX = (screenW - barW) * 0.5f;
            barY = screenH - barH - glassHotbar.bottomMargin().getFloat();
            slotPadX = 4.0f;
            slotPadY = 3.0f;
        } else {
            barX = screenW * 0.5f - 91.0f;
            barY = screenH - 22.0f;
            slotPadX = 1.0f;
            slotPadY = 1.0f;
        }

        long now = System.currentTimeMillis();

        if (showLockBadge.get() && !lockedHotbarSlots.isEmpty()) {
            for (int i = 0; i < HOTBAR_SLOTS; i++) {
                if (!lockedHotbarSlots.get(i)) {
                    continue;
                }
                float slotX = barX + slotPadX + i * 20.0f;
                float slotY = barY + slotPadY;
                float pulse = computePulse(i, now);
                drawMicroLockBadge(gui, slotX + 12.0f, slotY + 1.0f, pulse);
            }
        }

        // Brief floating lock/unlock pill right above the hotbar
        if (now < feedbackUntilMs && !feedbackText.isEmpty()) {
            float remaining = (feedbackUntilMs - now) / 350.0f;
            float alpha = ColorMath.clamp(remaining, 0.0f, 1.0f);
            int accent = feedbackLocked ? LOCK_COLOR : 0xFF94A3B8;
            float tw = CpucFonts.scaledWidth(CpucFonts.Face.MONO, feedbackText, 0.72f);
            float pw = tw + 22.0f;
            float ph = 14.0f;
            float px = (screenW - pw) * 0.5f;
            float py = barY - ph - 14.0f;

            GlassRenderer.drawRoundedRect(
                gui, px, py, pw, ph, CornerRadii.pill(ph),
                GlassRenderer.withAlpha(0xFF0A101E, 0.82f * alpha),
                GlassRenderer.withAlpha(accent, 0.75f * alpha),
                0.9f
            );
            GlassRenderer.drawProceduralIcon(gui, IconId.LOCK, px + 4.5f, py + 3.0f, 8.0f, GlassRenderer.withAlpha(accent, alpha));
            CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, feedbackText, px + 14.5f, py + 3.5f, 0.72f, GlassRenderer.withAlpha(0xFFF8FAFC, alpha), false);
        }
    }

    /**
     * Draws a tiny crisp golden lock badge on an inventory slot (called from {@code ShulkerPreviewScreenMixin}).
     */
    public void renderInventorySlotBadge(GuiGraphicsExtractor gui, int slotX, int slotY, int hotbarIndex) {
        if (!isModuleActive() || !slotLockEnabled.get() || !showLockBadge.get() || !isSlotLocked(hotbarIndex)) {
            return;
        }
        float pulse = computePulse(hotbarIndex, System.currentTimeMillis());
        drawMicroLockBadge(gui, slotX + 9.0f, slotY - 1.0f, pulse);
    }

    private float computePulse(int slotIndex, long nowMs) {
        if (slotIndex < 0 || slotIndex >= HOTBAR_SLOTS) {
            return 0.0f;
        }
        long elapsed = nowMs - blockedPulseMs[slotIndex];
        if (elapsed < 0L || elapsed > 450L) {
            return 0.0f;
        }
        return 1.0f - (elapsed / 450.0f);
    }

    private static void drawMicroLockBadge(GuiGraphicsExtractor gui, float x, float y, float pulse) {
        float size = 7.5f + pulse * 1.6f;
        float bx = x - pulse * 0.8f;
        float by = y - pulse * 0.8f;
        int col = pulse > 0.05f ? ColorMath.lerpArgb(LOCK_COLOR, 0xFFF43F5E, pulse * 0.65f) : LOCK_COLOR;
        GlassRenderer.drawRoundedRect(
            gui, bx, by, size, size, CornerRadii.uniform(2.2f),
            GlassRenderer.withAlpha(0xFF0A0F1C, 0.86f),
            GlassRenderer.withAlpha(col, 0.85f),
            0.75f
        );
        GlassRenderer.drawProceduralIcon(gui, IconId.LOCK, bx + 1.0f, by + 0.9f, size - 2.0f, col);
    }

    // -------------------------------------------------------------------------
    // Lock State Persistence (config/cpuc/slot_locks.json)
    // -------------------------------------------------------------------------

    private void saveLockedSlotsQuietly() {
        if (lockStoragePath == null) {
            return;
        }
        try {
            Path parent = lockStoragePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            JsonObject root = new JsonObject();
            JsonArray arr = new JsonArray();
            for (int i = 0; i < HOTBAR_SLOTS; i++) {
                if (lockedHotbarSlots.get(i)) {
                    arr.add(i);
                }
            }
            root.add("lockedHotbarSlots", arr);
            Files.writeString(lockStoragePath, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            if (CpucClient.LOGGER != null) {
                CpucClient.LOGGER.warn("[CPUC] Failed to save locked hotbar slots", e);
            }
        }
    }

    private void loadLockedSlotsQuietly() {
        if (lockStoragePath == null || !Files.exists(lockStoragePath)) {
            return;
        }
        try {
            String raw = Files.readString(lockStoragePath, StandardCharsets.UTF_8);
            JsonElement elem = JsonParser.parseString(raw);
            if (!elem.isJsonObject()) {
                return;
            }
            JsonArray arr = elem.getAsJsonObject().getAsJsonArray("lockedHotbarSlots");
            if (arr == null) {
                return;
            }
            lockedHotbarSlots.clear();
            for (JsonElement e : arr) {
                if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
                    int idx = e.getAsInt();
                    if (idx >= 0 && idx < HOTBAR_SLOTS) {
                        lockedHotbarSlots.set(idx, true);
                    }
                }
            }
        } catch (Exception e) {
            if (CpucClient.LOGGER != null) {
                CpucClient.LOGGER.warn("[CPUC] Failed to load locked hotbar slots", e);
            }
        }
    }

    public BoolSetting shulkerPreviewEnabled() { return shulkerPreviewEnabled; }
    public BoolSetting showShulkerHeader() { return showShulkerHeader; }
    public BoolSetting slotLockEnabled() { return slotLockEnabled; }
    public BoolSetting preventInventoryDrop() { return preventInventoryDrop; }
    public BoolSetting showLockBadge() { return showLockBadge; }
}

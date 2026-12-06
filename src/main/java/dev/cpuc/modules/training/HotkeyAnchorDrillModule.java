package dev.cpuc.modules.training;

import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EntityAttackEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.KeyInputEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

/**
 * Interactive Hotkey &amp; Anchor-Spam Muscle-Memory Trainer.
 * <p>
 * Supports four structured Crystal PvP drills ({@link DrillMode#ANCHOR_SPAM},
 * {@link DrillMode#CRYSTAL_DOUBLE_TAP}, {@link DrillMode#RE_TOTEM_FLOW}, and
 * {@link DrillMode#MIXED_CPVP}) in both {@link VerifyMode#KEY_ONLY} (dry-fire rhythm
 * anywhere) and {@link VerifyMode#FULL_ACTION} (full slot + right/left click verification
 * with live Anchor-Spam mistake detection).
 */
public final class HotkeyAnchorDrillModule extends HudModule {
    public static final String ID = "hotkey_anchor_drill";

    public static final String MISTAKE_WASTED_GLOWSTONE =
        "Wasted Glowstone! Switch to safe slot before detonating";

    private static final float BASE_HEIGHT = 56.0f;
    private static final float MISTAKE_EXTRA_H = 18.0f;
    private static final long MISTAKE_DISPLAY_NS = 2_600_000_000L;

    private static volatile HotkeyAnchorDrillModule activeInstance;

    public enum DrillMode {
        ANCHOR_SPAM("Anchor Spam"),
        CRYSTAL_DOUBLE_TAP("Crystal Double-Tap"),
        RE_TOTEM_FLOW("Re-Totem Flow"),
        MIXED_CPVP("Mixed CPvP");

        private final String displayName;

        DrillMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum VerifyMode {
        KEY_ONLY("Key Only"),
        FULL_ACTION("Full Action");

        private final String displayName;

        VerifyMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum StepKind {
        ANCHOR_PLACE,
        ANCHOR_CHARGE,
        ANCHOR_DETONATE,
        OBSIDIAN_PLACE,
        CRYSTAL_PLACE,
        CRYSTAL_DETONATE,
        CRYSTAL_REPLACE,
        TOTEM_SELECT,
        OFFHAND_SWAP,
        SWORD_SELECT,
        PEARL_CATCH,
        GAPPLE_EAT
    }

    public record DrillStep(
        int number,
        StepKind kind,
        String label,
        int targetSlot,
        boolean requiresSlot,
        String actionTag
    ) {
        public String displayKeyBadge() {
            if (kind == StepKind.OFFHAND_SWAP) {
                return TrainingRenderSupport.offhandKeyLabel();
            }
            if (requiresSlot && targetSlot >= 0) {
                return TrainingRenderSupport.hotbarKeyLabel(targetSlot);
            }
            return actionTag;
        }
    }

    private final TrainingStatsStore statsStore;
    private final LongSupplier nanoClock;

    private final ModeSetting<DrillMode> drillModeSetting;
    private final ModeSetting<VerifyMode> verifyModeSetting;
    private final BoolSetting soundFeedback;

    private final SpringFloat presenceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat mistakeSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);

    // Hotbar slot mapping (0..8), refreshed from live inventory with clean fallbacks
    private int slotSword = 0;      // key 1
    private int slotPearl = 1;      // key 2
    private int slotGapple = 2;     // key 3
    private int slotAnchor = 3;     // key 4
    private int slotGlowstone = 4;  // key 5
    private int slotObsidian = 5;   // key 6
    private int slotCrystal = 6;    // key 7
    private int slotTotem = 8;      // key 9
    private int slotSafe = 0;       // key 1 (non-glowstone, non-anchor)

    // Active drill state
    private boolean drillRunning = false;
    private int mixedSubIndex = 0; // 0=Anchor, 1=Crystal, 2=Pearl, 3=Gapple
    private List<DrillStep> activeSteps = List.of();
    private int currentStepIndex = 0;
    private boolean slotConfirmedForCurrentStep = false;
    private int lastSelectedSlot = -1;
    private long cycleStartNanos = -1L;
    private long lastCycleMs = -1L;
    private int currentStreak = 0;

    // Mistake feedback state
    private String lastMistakeMessage = "";
    private long lastMistakeNanos = -1L;

    private boolean bound = false;

    public HotkeyAnchorDrillModule() {
        this(TrainingStatsStore.getInstance(), System::nanoTime);
    }

    public HotkeyAnchorDrillModule(TrainingStatsStore statsStore, LongSupplier nanoClock) {
        super(
            ID,
            "Hotkey & Anchor Drill",
            "Interactive step-by-step Anchor Spam, Crystal Double-Tap, and Re-Totem hotkey trainer.",
            Category.TRAINING,
            false,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.0f,
            0.0f, 88.0f,
            1.0f,
            364.0f, BASE_HEIGHT
        );
        this.statsStore = Objects.requireNonNull(statsStore, "statsStore");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");

        this.drillModeSetting = modeSetting("drill_mode", "Drill Mode", "Sequence pattern to practice.", DrillMode.ANCHOR_SPAM);
        this.verifyModeSetting = modeSetting("verify_mode", "Verify Mode", "Key Only (dry-fire anywhere) or Full Action (slot + click validation).", VerifyMode.FULL_ACTION);
        this.soundFeedback = boolSetting("sound_feedback", "Audio Feedback", "Play crisp chimes on step/cycle completion and bass tone on mistakes.", true);

        this.drillModeSetting.onChange(mode -> rebuildSteps(false));
        this.verifyModeSetting.onChange(mode -> rebuildSteps(false));
        rebuildSteps(false);
    }

    public static HotkeyAnchorDrillModule getActive() {
        return activeInstance;
    }

    public void bind(EventBus bus) {
        activeInstance = this;
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
        bus.subscribe(KeyInputEvent.class, this::onKeyInput);
        bus.subscribe(EntityAttackEvent.class, this::onEntityAttack);
    }

    @Override
    public void onEnable() {
        synchronized (this) {
            refreshHotbarSlotsFromPlayer();
            this.drillRunning = true;
            this.mixedSubIndex = 0;
            this.currentStepIndex = 0;
            this.slotConfirmedForCurrentStep = false;
            this.cycleStartNanos = -1L;
            this.lastMistakeMessage = "";
            this.lastMistakeNanos = -1L;
            rebuildSteps(true);
        }
    }

    @Override
    public void onDisable() {
        synchronized (this) {
            this.drillRunning = false;
            this.cycleStartNanos = -1L;
            this.currentStepIndex = 0;
            this.slotConfirmedForCurrentStep = false;
        }
    }

    // -------------------------------------------------------------------------
    // Public Control API (ClickGUI Training Lab + Tests)
    // -------------------------------------------------------------------------

    public synchronized void startDrill(DrillMode mode) {
        if (mode != null) {
            drillModeSetting.set(mode);
        }
        refreshHotbarSlotsFromPlayer();
        this.drillRunning = true;
        this.mixedSubIndex = 0;
        this.currentStepIndex = 0;
        this.slotConfirmedForCurrentStep = false;
        this.cycleStartNanos = -1L;
        this.currentStreak = 0;
        this.lastMistakeMessage = "";
        this.lastMistakeNanos = -1L;
        rebuildSteps(true);
        if (!isEnabled()) {
            setEnabled(true);
        }
    }

    public synchronized void stopDrill() {
        this.drillRunning = false;
        this.cycleStartNanos = -1L;
        if (isEnabled()) {
            setEnabled(false);
        }
    }

    public synchronized boolean isDrillRunning() {
        return drillRunning && isEnabled();
    }

    public DrillMode getDrillMode() {
        return drillModeSetting.get();
    }

    public VerifyMode getVerifyMode() {
        return verifyModeSetting.get();
    }

    public synchronized void setVerifyMode(VerifyMode mode) {
        if (mode != null) {
            verifyModeSetting.set(mode);
            rebuildSteps(false);
        }
    }

    public synchronized int getCurrentStreak() {
        return currentStreak;
    }

    public synchronized long getLastCycleMs() {
        return lastCycleMs;
    }

    public synchronized String getLastMistakeMessage() {
        return lastMistakeMessage;
    }

    public synchronized int getCurrentStepIndex() {
        return currentStepIndex;
    }

    public synchronized List<DrillStep> getActiveSteps() {
        return Collections.unmodifiableList(activeSteps);
    }

    /**
     * Allows unit tests to configure deterministic hotbar slot indices (0..8).
     */
    public synchronized void setHotbarSlotsForTest(
        int sword, int pearl, int gapple, int anchor, int glowstone, int obsidian, int crystal, int totem, int safe
    ) {
        this.slotSword = clampSlot(sword);
        this.slotPearl = clampSlot(pearl);
        this.slotGapple = clampSlot(gapple);
        this.slotAnchor = clampSlot(anchor);
        this.slotGlowstone = clampSlot(glowstone);
        this.slotObsidian = clampSlot(obsidian);
        this.slotCrystal = clampSlot(crystal);
        this.slotTotem = clampSlot(totem);
        this.slotSafe = clampSlot(safe);
        rebuildSteps(false);
    }

    // -------------------------------------------------------------------------
    // Step Chain Construction & Hotbar Auto-Detection
    // -------------------------------------------------------------------------

    private synchronized void rebuildSteps(boolean resetProgress) {
        DrillMode mode = drillModeSetting.get();
        VerifyMode verify = verifyModeSetting.get();
        boolean full = verify == VerifyMode.FULL_ACTION;

        List<DrillStep> steps = switch (mode) {
            case ANCHOR_SPAM -> buildAnchorSpamSteps(full);
            case CRYSTAL_DOUBLE_TAP -> buildCrystalDoubleTapSteps(full);
            case RE_TOTEM_FLOW -> buildReTotemFlowSteps();
            case MIXED_CPVP -> switch (mixedSubIndex % 4) {
                case 0 -> buildAnchorSpamSteps(full);
                case 1 -> buildCrystalPopSteps(full);
                case 2 -> buildPearlCatchSteps(full);
                default -> buildGappleSteps(full);
            };
        };
        this.activeSteps = steps;
        if (resetProgress || this.currentStepIndex >= steps.size()) {
            this.currentStepIndex = 0;
            this.slotConfirmedForCurrentStep = false;
            this.cycleStartNanos = -1L;
        }
    }

    private List<DrillStep> buildAnchorSpamSteps(boolean full) {
        return List.of(
            new DrillStep(1, StepKind.ANCHOR_PLACE, "ANCHOR", slotAnchor, true, full ? "+RMB" : ""),
            new DrillStep(2, StepKind.ANCHOR_CHARGE, "GLOWSTONE", slotGlowstone, true, full ? "+RMB" : ""),
            new DrillStep(3, StepKind.ANCHOR_DETONATE, "SAFE SLOT", slotSafe, true, full ? "+RMB DET" : "")
        );
    }

    private List<DrillStep> buildCrystalDoubleTapSteps(boolean full) {
        return List.of(
            new DrillStep(1, StepKind.OBSIDIAN_PLACE, "OBBY", slotObsidian, true, full ? "+RMB" : ""),
            new DrillStep(2, StepKind.CRYSTAL_PLACE, "CRYSTAL", slotCrystal, true, full ? "+RMB" : ""),
            new DrillStep(3, StepKind.CRYSTAL_DETONATE, "DETONATE", -1, false, "LMB"),
            new DrillStep(4, StepKind.CRYSTAL_REPLACE, "RE-CRYSTAL", slotCrystal, false, "RMB"),
            new DrillStep(5, StepKind.CRYSTAL_DETONATE, "DETONATE", -1, false, "LMB")
        );
    }

    private List<DrillStep> buildCrystalPopSteps(boolean full) {
        return List.of(
            new DrillStep(1, StepKind.OBSIDIAN_PLACE, "OBBY", slotObsidian, true, full ? "+RMB" : ""),
            new DrillStep(2, StepKind.CRYSTAL_PLACE, "CRYSTAL", slotCrystal, true, full ? "+RMB" : ""),
            new DrillStep(3, StepKind.CRYSTAL_DETONATE, "DETONATE", -1, false, "LMB")
        );
    }

    private List<DrillStep> buildReTotemFlowSteps() {
        return List.of(
            new DrillStep(1, StepKind.TOTEM_SELECT, "TOTEM", slotTotem, true, ""),
            new DrillStep(2, StepKind.OFFHAND_SWAP, "OFFHAND", -1, false, "SWAP"),
            new DrillStep(3, StepKind.SWORD_SELECT, "SWORD", slotSword, true, "")
        );
    }

    private List<DrillStep> buildPearlCatchSteps(boolean full) {
        return List.of(
            new DrillStep(1, StepKind.PEARL_CATCH, "PEARL", slotPearl, true, full ? "+RMB" : ""),
            new DrillStep(2, StepKind.SWORD_SELECT, "SWORD", slotSword, true, "")
        );
    }

    private List<DrillStep> buildGappleSteps(boolean full) {
        return List.of(
            new DrillStep(1, StepKind.GAPPLE_EAT, "GAPPLE", slotGapple, true, full ? "+RMB" : ""),
            new DrillStep(2, StepKind.SWORD_SELECT, "SWORD", slotSword, true, "")
        );
    }

    private void refreshHotbarSlotsFromPlayer() {
        Minecraft mc;
        try {
            mc = Minecraft.getInstance();
        } catch (Throwable ignored) {
            return;
        }
        if (mc == null || mc.player == null) {
            return;
        }
        LocalPlayer player = mc.player;

        int foundAnchor = findHotbarSlot(player, Items.RESPAWN_ANCHOR);
        int foundGlowstone = findHotbarSlot(player, Items.GLOWSTONE);
        int foundObsidian = findHotbarSlot(player, Items.OBSIDIAN);
        int foundCrystal = findHotbarSlot(player, Items.END_CRYSTAL);
        int foundTotem = findHotbarSlot(player, Items.TOTEM_OF_UNDYING);
        int foundPearl = findHotbarSlot(player, Items.ENDER_PEARL);
        int foundGapple = findHotbarSlot(player, Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE);
        int foundSword = findHotbarSlot(player, Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD, Items.STONE_SWORD);

        int nextSword = foundSword >= 0 ? foundSword : 0;
        int nextPearl = foundPearl >= 0 ? foundPearl : 1;
        int nextGapple = foundGapple >= 0 ? foundGapple : 2;
        int nextAnchor = foundAnchor >= 0 ? foundAnchor : 3;
        int nextGlowstone = foundGlowstone >= 0 ? foundGlowstone : 4;
        int nextObsidian = foundObsidian >= 0 ? foundObsidian : 5;
        int nextCrystal = foundCrystal >= 0 ? foundCrystal : 6;
        int nextTotem = foundTotem >= 0 ? foundTotem : 8;

        // Safe detonate slot: prefer sword slot if it's neither glowstone nor anchor; else first non-glowstone/non-anchor slot
        int nextSafe = nextSword;
        if (nextSafe == nextGlowstone || nextSafe == nextAnchor) {
            for (int s = 0; s < 9; s++) {
                if (s != nextGlowstone && s != nextAnchor) {
                    nextSafe = s;
                    break;
                }
            }
        }

        boolean changed = nextSword != slotSword || nextPearl != slotPearl || nextGapple != slotGapple
            || nextAnchor != slotAnchor || nextGlowstone != slotGlowstone || nextObsidian != slotObsidian
            || nextCrystal != slotCrystal || nextTotem != slotTotem || nextSafe != slotSafe;

        this.slotSword = nextSword;
        this.slotPearl = nextPearl;
        this.slotGapple = nextGapple;
        this.slotAnchor = nextAnchor;
        this.slotGlowstone = nextGlowstone;
        this.slotObsidian = nextObsidian;
        this.slotCrystal = nextCrystal;
        this.slotTotem = nextTotem;
        this.slotSafe = nextSafe;

        if (changed) {
            rebuildSteps(false);
        }
    }

    private static int findHotbarSlot(LocalPlayer player, Item... candidates) {
        for (Item item : candidates) {
            for (int slot = 0; slot < 9; slot++) {
                ItemStack stack = player.getInventory().getItem(slot);
                if (stack != null && !stack.isEmpty() && stack.is(item)) {
                    return slot;
                }
            }
        }
        return -1;
    }

    // -------------------------------------------------------------------------
    // Event & Action Hooks (Mixin + KeyInput + Tick + Pure-Java Testable)
    // -------------------------------------------------------------------------

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld() || !isDrillRunning()) {
            return;
        }
        refreshHotbarSlotsFromPlayer();

        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            int sel = mc.player.getInventory().getSelectedSlot();
            if (sel != lastSelectedSlot) {
                lastSelectedSlot = sel;
                onSlotSelected(sel, nanoClock.getAsLong());
            }
        }
    }

    private void onKeyInput(KeyInputEvent event) {
        if (!isDrillRunning() || event.isScreenOpen() || event.getAction() != KeybindManager.ACTION_PRESS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.options == null) {
            return;
        }
        long nowNs = nanoClock.getAsLong();

        // Check offhand swap key
        int offhandCode = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keySwapOffhand);
        boolean offhandMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keySwapOffhand);
        if (offhandCode >= 0 && offhandCode == event.getKeyCode() && offhandMouse == event.isMouse()) {
            onOffhandSwapPressed(nowNs);
            return;
        }

        // Check hotbar slot keys 0..8 directly for instant sub-tick muscle memory feedback
        if (mc.options.keyHotbarSlots != null) {
            int len = Math.min(9, mc.options.keyHotbarSlots.length);
            for (int slot = 0; slot < len; slot++) {
                int code = TrainingRenderSupport.keyMappingGlfwCode(mc.options.keyHotbarSlots[slot]);
                boolean isMouse = TrainingRenderSupport.isKeyMappingMouse(mc.options.keyHotbarSlots[slot]);
                if (code >= 0 && code == event.getKeyCode() && isMouse == event.isMouse()) {
                    lastSelectedSlot = slot;
                    onSlotSelected(slot, nowNs);
                    return;
                }
            }
        }

        // In KEY_ONLY (dry-fire) mode, LMB / RMB directly advance click steps
        if (verifyModeSetting.get() == VerifyMode.KEY_ONLY && event.isMouse()) {
            if (event.getKeyCode() == GLFW.GLFW_MOUSE_BUTTON_1) {
                onLeftClickDryFire(nowNs);
            } else if (event.getKeyCode() == GLFW.GLFW_MOUSE_BUTTON_2) {
                onRightClickDryFire(nowNs);
            }
        } else if (verifyModeSetting.get() == VerifyMode.FULL_ACTION && event.isMouse()) {
            // In FULL_ACTION, Pearl/Gapple steps can also complete on RMB while holding the required slot
            if (event.getKeyCode() == GLFW.GLFW_MOUSE_BUTTON_2 && mc.player != null) {
                ItemStack main = mc.player.getMainHandItem();
                if (main.is(Items.ENDER_PEARL)) {
                    onPearlUsedAction(nowNs);
                } else if (main.is(Items.GOLDEN_APPLE) || main.is(Items.ENCHANTED_GOLDEN_APPLE)) {
                    onGappleUsedAction(nowNs);
                }
            }
        }
    }

    private void onEntityAttack(EntityAttackEvent event) {
        if (!isDrillRunning()) {
            return;
        }
        if (event.target() instanceof EndCrystal) {
            onCrystalDetonatedAction(nanoClock.getAsLong());
        }
    }

    /**
     * Notifies the drill that hotbar slot {@code slot} (0..8) was selected.
     */
    public synchronized void onSlotSelected(int slot, long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (!step.requiresSlot()) {
            return;
        }

        boolean matchesSlot = (slot == step.targetSlot())
            || (step.kind() == StepKind.ANCHOR_DETONATE && slot != slotGlowstone && slot != slotAnchor);

        if (matchesSlot) {
            startCycleTimerIfNeeded(nowNanos);
            if (verifyModeSetting.get() == VerifyMode.KEY_ONLY
                || step.kind() == StepKind.TOTEM_SELECT
                || step.kind() == StepKind.SWORD_SELECT) {
                advanceStep(nowNanos);
            } else {
                slotConfirmedForCurrentStep = true;
            }
        } else if (currentStepIndex > 0) {
            // Flag wrong hotbar slot mid-sequence
            String expectedKey = step.displayKeyBadge();
            flagMistake("Wrong slot! Press [" + expectedKey + "] for " + step.label(), nowNanos);
        }
    }

    public synchronized void onOffhandSwapPressed(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.OFFHAND_SWAP) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public synchronized void onLeftClickDryFire(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.CRYSTAL_DETONATE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public synchronized void onRightClickDryFire(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.CRYSTAL_REPLACE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    // --- Full-Action Mixin Callbacks ---

    public void onAnchorPlacedAction() {
        onAnchorPlacedAction(nanoClock.getAsLong());
    }

    public synchronized void onAnchorPlacedAction(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.ANCHOR_PLACE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public void onAnchorChargedAction(int existingCharge) {
        onAnchorChargedAction(existingCharge, nanoClock.getAsLong());
    }

    /**
     * Reports a Glowstone right-click on a Respawn Anchor.
     * Flags {@link #MISTAKE_WASTED_GLOWSTONE} if the anchor already had {@code existingCharge > 0}
     * OR if the drill was expecting the Safe-Slot detonate step!
     */
    public synchronized void onAnchorChargedAction(int existingCharge, long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (existingCharge > 0 || step.kind() == StepKind.ANCHOR_DETONATE) {
            flagMistake(MISTAKE_WASTED_GLOWSTONE, nowNanos);
            return;
        }
        if (step.kind() == StepKind.ANCHOR_CHARGE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public void onAnchorDetonatedAction(boolean holdingGlowstone) {
        onAnchorDetonatedAction(holdingGlowstone, nanoClock.getAsLong());
    }

    public synchronized void onAnchorDetonatedAction(boolean holdingGlowstone, long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        if (holdingGlowstone) {
            flagMistake(MISTAKE_WASTED_GLOWSTONE, nowNanos);
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.ANCHOR_DETONATE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public void onObsidianPlacedAction() {
        onObsidianPlacedAction(nanoClock.getAsLong());
    }

    public synchronized void onObsidianPlacedAction(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.OBSIDIAN_PLACE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public void onCrystalPlacedAction() {
        onCrystalPlacedAction(nanoClock.getAsLong());
    }

    public synchronized void onCrystalPlacedAction(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.CRYSTAL_PLACE || step.kind() == StepKind.CRYSTAL_REPLACE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public void onCrystalDetonatedAction() {
        onCrystalDetonatedAction(nanoClock.getAsLong());
    }

    public synchronized void onCrystalDetonatedAction(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.CRYSTAL_DETONATE) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public synchronized void onPearlUsedAction(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.PEARL_CATCH) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    public synchronized void onGappleUsedAction(long nowNanos) {
        if (!isDrillRunning() || activeSteps.isEmpty()) {
            return;
        }
        DrillStep step = activeSteps.get(currentStepIndex);
        if (step.kind() == StepKind.GAPPLE_EAT) {
            startCycleTimerIfNeeded(nowNanos);
            advanceStep(nowNanos);
        }
    }

    private void startCycleTimerIfNeeded(long nowNanos) {
        if (cycleStartNanos <= 0L) {
            cycleStartNanos = nowNanos;
        }
    }

    private void advanceStep(long nowNanos) {
        slotConfirmedForCurrentStep = false;
        currentStepIndex++;

        if (currentStepIndex >= activeSteps.size()) {
            long cycleMs = cycleStartNanos > 0L
                ? Math.max(1L, Math.round((nowNanos - cycleStartNanos) / 1_000_000.0))
                : 1L;
            lastCycleMs = cycleMs;
            currentStreak++;
            statsStore.recordHotkeyCycle(cycleMs, currentStreak);

            if (soundFeedback.isEnabled()) {
                TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.CYCLE_COMPLETE);
            }

            currentStepIndex = 0;
            cycleStartNanos = -1L;
            if (drillModeSetting.get() == DrillMode.MIXED_CPVP) {
                mixedSubIndex = (mixedSubIndex + 1) % 4;
                rebuildSteps(true);
            }
        } else if (soundFeedback.isEnabled()) {
            float pitch = 1.05f + (currentStepIndex * 0.12f);
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.STEP_CLICK, pitch);
        }
    }

    private void flagMistake(String message, long nowNanos) {
        this.lastMistakeMessage = message;
        this.lastMistakeNanos = nowNanos;
        this.currentStreak = 0;
        this.mistakeSpring.snapTo(1.0f);
        this.mistakeSpring.setTarget(0.0f);
        if (soundFeedback.isEnabled()) {
            TrainingRenderSupport.playCue(TrainingRenderSupport.CueSound.MISTAKE_BASS);
        }
    }

    // -------------------------------------------------------------------------
    // HUD Rendering (Centered Frosted-Glass Drill Strip)
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        float dt = TrainingRenderSupport.frameDelta();
        long nowNs = nanoClock.getAsLong();

        boolean active = previewMode || isDrillRunning();
        presenceSpring.setTarget(active ? 1.0f : 0.0f);
        float presence = ColorMath.clamp(presenceSpring.update(dt), 0.0f, 1.0f);
        mistakeSpring.update(dt);

        List<DrillStep> steps;
        int stepIdx;
        int streak;
        long cycleMs;
        long pbMs = statsStore.getBestHotkeyCycleMs();
        String mistake;
        boolean showMistake;
        String modeLabel;
        String verifyLabel;

        synchronized (this) {
            steps = this.activeSteps.isEmpty() ? buildAnchorSpamSteps(true) : List.copyOf(this.activeSteps);
            stepIdx = previewMode ? 1 : Math.min(this.currentStepIndex, steps.size() - 1);
            streak = previewMode ? 7 : this.currentStreak;
            cycleMs = previewMode ? 184L : this.lastCycleMs;
            if (previewMode && pbMs <= 0L) {
                pbMs = 148L;
            }
            long mistakeAge = lastMistakeNanos > 0L ? (nowNs - lastMistakeNanos) : Long.MAX_VALUE;
            showMistake = !previewMode && !lastMistakeMessage.isEmpty() && mistakeAge >= 0L && mistakeAge <= MISTAKE_DISPLAY_NS;
            mistake = showMistake ? lastMistakeMessage : "";
            modeLabel = drillModeSetting.get().displayName().toUpperCase();
            verifyLabel = verifyModeSetting.get() == VerifyMode.KEY_ONLY ? "DRY-FIRE" : "FULL";
        }

        // Measure dynamic strip width from step pills
        float stepGap = 14.0f;
        float[] stepWidths = new float[steps.size()];
        float totalStepsW = 0.0f;
        for (int i = 0; i < steps.size(); i++) {
            DrillStep s = steps.get(i);
            String caption = formatStepCaption(s, i < stepIdx);
            float w = Math.max(76.0f, CpucFonts.width(CpucFonts.Face.MONO, caption) + 18.0f);
            stepWidths[i] = w;
            totalStepsW += w;
            if (i + 1 < steps.size()) {
                totalStepsW += stepGap;
            }
        }

        float stripW = Math.max(300.0f, totalStepsW + 24.0f);
        if (showMistake) {
            stripW = Math.max(stripW, CpucFonts.width(CpucFonts.Face.UI_BOLD, mistake) + 28.0f);
        }
        float stripH = showMistake ? (BASE_HEIGHT + MISTAKE_EXTRA_H) : BASE_HEIGHT;
        TrainingRenderSupport.updateSize(this, stripW, stripH);

        float alpha = previewMode ? 1.0f : presence;
        if (alpha <= 0.02f) {
            return;
        }

        Theme theme = TrainingRenderSupport.theme();
        GlassStyle style = TrainingRenderSupport.glassStyle();
        CornerRadii radii = TrainingRenderSupport.cornerRadii(this);

        TrainingRenderSupport.beginTransform(graphics, this);
        try {
            // Main optical-glass strip backdrop
            GlassRenderer.drawGlassPanel(
                graphics,
                0.0f, 0.0f, stripW, stripH,
                radii,
                style.withGlassOpacity(style.glassOpacity() * alpha),
                0.55f,
                showMistake ? 0.50f : 0.32f
            );

            int outerBorder = showMistake
                ? ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.72f * alpha)
                : ColorMath.withAlphaF(theme.accentPrimary(), 0.36f * alpha);
            GlassRenderer.drawRoundedRect(graphics, 0.0f, 0.0f, stripW, stripH, radii, 0, outerBorder, 1.0f);

            // Top telemetry header row
            CpucFonts.drawKicker(graphics, modeLabel + " // " + verifyLabel, 10.0f, 7.0f,
                ColorMath.withAlphaF(theme.accentPrimary(), alpha), 0.74f);

            String statsRight = buildStatsHeader(cycleMs, streak, pbMs);
            float statsW = CpucFonts.width(CpucFonts.Face.MONO, statsRight);
            CpucFonts.drawMono(
                graphics,
                statsRight,
                Math.round(stripW - statsW - 10.0f),
                6,
                ColorMath.withAlphaF(theme.textSecondary(), alpha)
            );

            // Step chain row
            float startX = (stripW - totalStepsW) * 0.5f;
            float pillY = 21.0f;
            float pillH = 26.0f;
            float cursorX = startX;

            for (int i = 0; i < steps.size(); i++) {
                DrillStep s = steps.get(i);
                float sw = stepWidths[i];
                boolean completed = i < stepIdx;
                boolean current = i == stepIdx;

                int fill;
                int border;
                int textCol;
                if (completed) {
                    fill = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_EMERALD, 0.16f * alpha);
                    border = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_EMERALD, 0.75f * alpha);
                    textCol = ColorMath.withAlphaF(TrainingRenderSupport.COLOR_EMERALD, alpha);
                } else if (current) {
                    fill = ColorMath.withAlphaF(theme.accentPrimary(), 0.22f * alpha);
                    border = ColorMath.withAlphaF(theme.accentPrimary(), 0.92f * alpha);
                    textCol = ColorMath.withAlphaF(0xFFF8FAFC, alpha);
                } else {
                    fill = ColorMath.withAlphaF(0xFF0E1525, 0.55f * alpha);
                    border = ColorMath.withAlphaF(0xFFFFFFFF, 0.14f * alpha);
                    textCol = ColorMath.withAlphaF(theme.textMuted(), alpha);
                }

                GlassRenderer.drawRoundedRect(
                    graphics,
                    cursorX, pillY, sw, pillH,
                    CornerRadii.uniform(6.0f),
                    fill,
                    border,
                    current ? 1.2f : 0.85f
                );

                String caption = formatStepCaption(s, completed);
                float cw = CpucFonts.width(CpucFonts.Face.MONO, caption);
                CpucFonts.drawMono(
                    graphics,
                    caption,
                    Math.round(cursorX + (sw - cw) * 0.5f),
                    Math.round(pillY + (pillH - CpucFonts.lineHeight()) * 0.5f) + 1,
                    textCol
                );

                // Arrow separator between steps
                if (i + 1 < steps.size()) {
                    String arrow = "→";
                    float aw = CpucFonts.width(CpucFonts.Face.MONO, arrow);
                    CpucFonts.drawMono(
                        graphics,
                        arrow,
                        Math.round(cursorX + sw + (stepGap - aw) * 0.5f),
                        Math.round(pillY + (pillH - CpucFonts.lineHeight()) * 0.5f) + 1,
                        ColorMath.withAlphaF(completed ? TrainingRenderSupport.COLOR_EMERALD : theme.textMuted(), alpha)
                    );
                }

                cursorX += sw + stepGap;
            }

            // Crimson mistake feedback strip at bottom
            if (showMistake) {
                float bannerY = BASE_HEIGHT - 2.0f;
                GlassRenderer.drawRoundedRect(
                    graphics,
                    8.0f, bannerY, stripW - 16.0f, 15.0f,
                    CornerRadii.uniform(4.0f),
                    ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.22f * alpha),
                    ColorMath.withAlphaF(TrainingRenderSupport.COLOR_CRIMSON, 0.72f * alpha),
                    0.85f
                );
                CpucFonts.drawCentered(
                    graphics,
                    CpucFonts.Face.UI_BOLD,
                    mistake,
                    stripW * 0.5f,
                    bannerY + 3.0f,
                    0.88f,
                    ColorMath.withAlphaF(0xFFFFE4E6, alpha),
                    false
                );
            }
        } finally {
            TrainingRenderSupport.endTransform(graphics);
        }
    }

    private static String formatStepCaption(DrillStep step, boolean completed) {
        String prefix = completed ? "✓ " : (step.number() + ". ");
        String key = step.displayKeyBadge();
        String keyTag = (key != null && !key.isEmpty()) ? (" [" + key + "]") : "";
        String act = (step.requiresSlot() && step.actionTag() != null && !step.actionTag().isEmpty())
            ? (" " + step.actionTag())
            : "";
        return prefix + step.label() + keyTag + act;
    }

    private static String buildStatsHeader(long cycleMs, int streak, long pbMs) {
        StringBuilder sb = new StringBuilder();
        if (cycleMs > 0L) {
            sb.append(cycleMs).append("ms  ");
        }
        sb.append("STREAK ").append(streak);
        if (pbMs > 0L) {
            sb.append("  PB ").append(pbMs).append("ms");
        }
        return sb.toString();
    }

    private static int clampSlot(int slot) {
        return Math.max(0, Math.min(8, slot));
    }

    public ModeSetting<DrillMode> drillModeSetting() { return drillModeSetting; }
    public ModeSetting<VerifyMode> verifyModeSetting() { return verifyModeSetting; }
    public BoolSetting soundFeedbackSetting() { return soundFeedback; }
}

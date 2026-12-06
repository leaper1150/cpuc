package dev.cpuc.modules.hud.ext;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ColorSetting;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.text.CpucFonts;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AppleSkin-grade Saturation &amp; Exhaustion HUD module for Minecraft 26.2.
 * <p>
 * Attaches directly after {@link VanillaHudElements#FOOD_BAR} via Fabric's
 * {@link HudElementRegistry#attachElementAfter} with zero mixins, guaranteeing full
 * compatibility with Sodium, Iris, ImmediatelyFast, and AppleSkin.
 * <ul>
 *   <li>Golden pixel-exact drumstick outlines matching MC 26.2's 9x9 vanilla food silhouette</li>
 *   <li>Smoothly pulsing hunger + saturation restoration preview for held mainhand/offhand food</li>
 *   <li>Crisp 1px fractional saturation bar directly beneath the hunger bar ({@code y = top + 10})</li>
 *   <li>Optional draggable frosted-glass numeric pill with Magnetic Snap Corner Merging</li>
 * </ul>
 */
public final class SaturationHudModule extends HudModule {
    public static final int MAX_FOOD = 20;
    public static final float MAX_SATURATION = 20.0f;
    public static final float EXHAUSTION_THRESHOLD = 4.0f;
    public static final int DRUMSTICK_COUNT = 10;
    public static final int FOOD_BAR_WIDTH = 81; // 9 * 8 + 9 px right-to-left
    public static final int DEFAULT_SATURATION_COLOR = 0xFFFFD147;

    private static final float PILL_HEIGHT = 24.0f;
    private static final float PILL_MIN_WIDTH = 114.0f;
    private static final float EPSILON = 1.0e-4f;

    private static final Identifier FOOD_HALF_SPRITE = Identifier.withDefaultNamespace("hud/food_half");
    private static final Identifier FOOD_FULL_SPRITE = Identifier.withDefaultNamespace("hud/food_full");
    private static final Identifier FOOD_HALF_HUNGER_SPRITE = Identifier.withDefaultNamespace("hud/food_half_hunger");
    private static final Identifier FOOD_FULL_HUNGER_SPRITE = Identifier.withDefaultNamespace("hud/food_full_hunger");

    private static final AtomicBoolean HUD_OVERLAY_INSTALLED = new AtomicBoolean(false);
    private static volatile SaturationHudModule activeInstance;

    private final BoolSetting showSaturationOverlay;
    private final BoolSetting showHeldFoodPreview;
    private final BoolSetting showExhaustionBar;
    private final BoolSetting showGlassPill;
    private final ColorSetting saturationColor;

    private float smoothedPillSat = 14.5f;
    private boolean pillSatInitialized = false;

    public SaturationHudModule() {
        super(
            "saturation_hud",
            "Saturation & Exhaustion",
            "AppleSkin-style golden saturation drumstick outlines, held food restoration preview, fractional saturation bar, and optional glass pill.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            1.0f, 1.0f,
            -8.0f, -72.0f,
            0.82f,
            118.0f, PILL_HEIGHT
        );

        this.showSaturationOverlay = boolSetting(
            "show_saturation_overlay",
            "Saturation Outlines",
            "Draw crisp golden drumstick outlines over the vanilla hunger bar representing current saturation.",
            true
        );
        this.showHeldFoodPreview = boolSetting(
            "show_held_food_preview",
            "Held Food Preview",
            "Pulse translucent hunger and golden saturation restoration previews when holding edible food.",
            true
        );
        this.showExhaustionBar = boolSetting(
            "show_exhaustion_bar",
            "Subtle Saturation Bar",
            "Render a 1px fractional golden saturation fill bar directly underneath the vanilla hunger bar.",
            true
        );
        this.showGlassPill = boolSetting(
            "show_glass_pill",
            "Glass Numeric Pill",
            "Display an optional draggable frosted-glass pill showing exact numeric saturation (SAT X.X / 20).",
            false
        );
        this.saturationColor = colorSetting(
            "saturation_color",
            "Saturation Color",
            "Warm golden-amber hue used for saturation drumstick outlines, bar, and pill fill.",
            DEFAULT_SATURATION_COLOR,
            false
        );
    }

    /**
     * Installs the non-invasive Fabric HUD overlay layer directly after {@link VanillaHudElements#FOOD_BAR}.
     */
    public void installHooks() {
        activeInstance = this;
        if (HUD_OVERLAY_INSTALLED.compareAndSet(false, true)) {
            HudElementRegistry.attachElementAfter(
                VanillaHudElements.FOOD_BAR,
                Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, "saturation_overlay"),
                (graphics, deltaTracker) -> {
                    SaturationHudModule mod = activeInstance;
                    if (mod == null || !mod.isEffectivelyEnabled(ExtHudSupport.isCompetitiveSafeMode())) {
                        return;
                    }
                    mod.renderFoodBarOverlay(graphics);
                }
            );
        }
    }

    // -------------------------------------------------------------------------
    // Vanilla Hunger Bar Overlay (Fabric HudElementRegistry post-FOOD_BAR pass)
    // -------------------------------------------------------------------------

    private void renderFoodBarOverlay(GuiGraphicsExtractor graphics) {
        if (!showSaturationOverlay.isEnabled() && !showHeldFoodPreview.isEnabled() && !showExhaustionBar.isEnabled()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gui == null || mc.gui.hud == null || mc.gui.hud.isHidden() || mc.gameMode == null || !mc.gameMode.canHurtPlayer()) {
            return;
        }

        Player player = resolveCameraPlayer(mc);
        if (player == null || player.isCreative() || player.isSpectator() || isMountReplacingFoodBar(player)) {
            return;
        }

        FoodData foodData = player.getFoodData();
        int foodLevel = ColorMath.clampInt(foodData.getFoodLevel(), 0, MAX_FOOD);
        float saturation = ColorMath.clamp(foodData.getSaturationLevel(), 0.0f, MAX_SATURATION);

        // Exact MC 26.2 Hud.extractPlayerHealth / extractFood pixel anchors
        int right = graphics.guiWidth() / 2 + 91;
        int top = graphics.guiHeight() - 39;

        Theme theme = ExtHudSupport.theme();
        int baseGold = saturationColor.resolveColor(theme);
        int baseGoldOpaque = ColorMath.withAlpha(baseGold, 255);

        FoodPreview preview = null;
        if (showHeldFoodPreview.isEnabled()) {
            FoodProperties heldFood = resolveEdibleHeldFood(player, foodLevel);
            if (heldFood != null) {
                FoodPreview candidate = FoodPreview.computePreview(
                    foodLevel,
                    saturation,
                    heldFood.nutrition(),
                    heldFood.saturation()
                );
                if (candidate.hasGain()) {
                    preview = candidate;
                }
            }
        }

        float pulseAlpha = preview != null ? computePulseAlpha(ExtHudSupport.elapsedSeconds()) : 0.0f;

        // 1. Translucent held-food hunger restoration preview (drawn before saturation outlines so outlines stay crisp on top)
        if (preview != null && preview.restoredFood() > 0) {
            boolean hasHungerEffect = player.hasEffect(MobEffects.HUNGER);
            Identifier halfSprite = hasHungerEffect ? FOOD_HALF_HUNGER_SPRITE : FOOD_HALF_SPRITE;
            Identifier fullSprite = hasHungerEffect ? FOOD_FULL_HUNGER_SPRITE : FOOD_FULL_SPRITE;
            int foodTint = ColorMath.withAlphaF(0xFFFFFFFF, pulseAlpha * 0.80f);

            for (int i = 0; i < DRUMSTICK_COUNT; i++) {
                DrumstickState cur = drumstickState(preview.currentFood(), i);
                DrumstickState proj = drumstickState(preview.projectedFood(), i);
                if (proj == cur || proj == DrumstickState.EMPTY) {
                    continue;
                }
                int x = drumstickX(right, i);
                Identifier sprite = proj == DrumstickState.FULL ? fullSprite : halfSprite;
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, top, 9, 9, foodTint);
            }
        }

        // 2. Crisp golden drumstick outlines for current saturation (0.0 .. 20.0)
        if (showSaturationOverlay.isEnabled() && saturation > EPSILON) {
            int topEdgeColor = ColorMath.lerpArgb(baseGoldOpaque, 0xFFFFF8D6, 0.22f);
            int lowEdgeColor = ColorMath.lerpArgb(baseGoldOpaque, 0xFFD97706, 0.18f);

            for (int i = 0; i < DRUMSTICK_COUNT; i++) {
                DrumstickState state = drumstickState(saturation, i);
                if (state == DrumstickState.EMPTY) {
                    continue;
                }
                int x = drumstickX(right, i);
                drawDrumstickOutline(graphics, x, top, state, topEdgeColor, baseGoldOpaque, lowEdgeColor);
            }
        }

        // 3. Pulsing golden saturation restoration preview for held edible food
        if (preview != null && preview.restoredSat() > EPSILON) {
            int previewGold = ColorMath.lerpArgb(baseGoldOpaque, 0xFFFFFBEB, 0.30f);
            int previewTop = ColorMath.withAlphaF(ColorMath.lerpArgb(previewGold, 0xFFFFFFFF, 0.20f), pulseAlpha);
            int previewMid = ColorMath.withAlphaF(previewGold, pulseAlpha);
            int previewLow = ColorMath.withAlphaF(ColorMath.lerpArgb(previewGold, 0xFFF59E0B, 0.22f), pulseAlpha);

            for (int i = 0; i < DRUMSTICK_COUNT; i++) {
                DrumstickState curSat = drumstickState(preview.currentSat(), i);
                DrumstickState projSat = drumstickState(preview.projectedSat(), i);
                if (projSat == curSat || projSat == DrumstickState.EMPTY) {
                    continue;
                }
                int x = drumstickX(right, i);
                drawDrumstickOutline(graphics, x, top, projSat, previewTop, previewMid, previewLow);
            }
        }

        // 4. Subtle 1px fractional saturation fill bar directly under the hunger bar (y = top + 10)
        if (showExhaustionBar.isEnabled()) {
            int barLeft = right - FOOD_BAR_WIDTH;
            int barY = top + 10;

            // Translucent dark track spanning all 10 drumsticks (81px)
            graphics.fill(barLeft, barY, right, barY + 1, 0x5A090D16);

            // Projected saturation segment (pulsing) if holding food
            int curFillPx = barFillPixels(saturationRatio(saturation), FOOD_BAR_WIDTH);
            if (preview != null && preview.restoredSat() > EPSILON) {
                int projFillPx = barFillPixels(saturationRatio(preview.projectedSat()), FOOD_BAR_WIDTH);
                if (projFillPx > curFillPx) {
                    int previewBarCol = ColorMath.withAlphaF(
                        ColorMath.lerpArgb(baseGoldOpaque, 0xFFFFF8D6, 0.28f),
                        pulseAlpha * 0.90f
                    );
                    graphics.fill(right - projFillPx, barY, right - curFillPx, barY + 1, previewBarCol);
                }
            }

            // Live exact fractional saturation fill (grows right-to-left matching drumsticks)
            if (curFillPx > 0) {
                int barCol = ColorMath.withAlphaF(baseGoldOpaque, 0.90f);
                graphics.fill(right - curFillPx, barY, right, barY + 1, barCol);
            }
        }
    }

    /**
     * Draws a pixel-exact golden outline directly over Minecraft 26.2's vanilla 9x9 drumstick border,
     * leaving the meat and bone interior pixels completely sharp and legible at every GUI scale.
     */
    private static void drawDrumstickOutline(
        GuiGraphicsExtractor graphics,
        int x,
        int y,
        DrumstickState state,
        int topColor,
        int midColor,
        int lowColor
    ) {
        if (state == DrumstickState.FULL) {
            // Exact silhouette of vanilla assets/minecraft/textures/gui/sprites/hud/food_empty.png outer border
            graphics.fill(x + 2, y, x + 4, y + 1, topColor);         // row 0: (2,0)-(3,0)
            graphics.fill(x + 1, y + 1, x + 2, y + 2, topColor);     // row 1: (1,1)
            graphics.fill(x + 4, y + 1, x + 5, y + 2, topColor);     // row 1: (4,1)
            graphics.fill(x, y + 2, x + 1, y + 4, topColor);         // rows 2-3: (0,2)-(0,3)
            graphics.fill(x + 5, y + 2, x + 6, y + 3, midColor);     // row 2: (5,2)
            graphics.fill(x + 6, y + 3, x + 7, y + 6, midColor);     // rows 3-5: (6,3)-(6,5)
            graphics.fill(x + 1, y + 4, x + 2, y + 5, midColor);     // row 4: (1,4)
            graphics.fill(x + 2, y + 5, x + 3, y + 6, midColor);     // row 5: (2,5)
            graphics.fill(x + 3, y + 6, x + 6, y + 7, lowColor);     // row 6: (3,6)-(5,6)
            graphics.fill(x + 7, y + 6, x + 9, y + 7, lowColor);     // row 6: (7,6)-(8,6)
            graphics.fill(x + 6, y + 7, x + 7, y + 8, lowColor);     // row 7: (6,7)
            graphics.fill(x + 8, y + 7, x + 9, y + 8, lowColor);     // row 7: (8,7)
            graphics.fill(x + 6, y + 8, x + 8, y + 9, lowColor);     // row 8: (6,8)-(7,8)
        } else if (state == DrumstickState.HALF) {
            // Right-hand & bone contour matching MC's right-to-left half drumstick (food_half.png)
            graphics.fill(x + 3, y, x + 4, y + 1, topColor);         // row 0: (3,0)
            graphics.fill(x + 4, y + 1, x + 5, y + 2, topColor);     // row 1: (4,1)
            graphics.fill(x + 5, y + 2, x + 6, y + 3, midColor);     // row 2: (5,2)
            graphics.fill(x + 6, y + 3, x + 7, y + 6, midColor);     // rows 3-5: (6,3)-(6,5)
            graphics.fill(x + 4, y + 6, x + 6, y + 7, lowColor);     // row 6: (4,6)-(5,6)
            graphics.fill(x + 7, y + 6, x + 9, y + 7, lowColor);     // row 6: (7,6)-(8,6)
            graphics.fill(x + 6, y + 7, x + 7, y + 8, lowColor);     // row 7: (6,7)
            graphics.fill(x + 8, y + 7, x + 9, y + 8, lowColor);     // row 7: (8,7)
            graphics.fill(x + 6, y + 8, x + 8, y + 9, lowColor);     // row 8: (6,8)-(7,8)
        }
    }

    // -------------------------------------------------------------------------
    // Optional Draggable Frosted-Glass Numeric Pill (HudModule pass & HUD Editor)
    // -------------------------------------------------------------------------

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        if (!previewMode && !showGlassPill.isEnabled()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        float liveSat = 14.5f;
        float previewGainSat = 0.0f;

        if (!previewMode) {
            if (mc == null || mc.player == null) {
                return;
            }
            Player player = resolveCameraPlayer(mc);
            if (player == null) {
                return;
            }
            FoodData foodData = player.getFoodData();
            int foodLevel = ColorMath.clampInt(foodData.getFoodLevel(), 0, MAX_FOOD);
            liveSat = ColorMath.clamp(foodData.getSaturationLevel(), 0.0f, MAX_SATURATION);

            if (showHeldFoodPreview.isEnabled()) {
                FoodProperties heldFood = resolveEdibleHeldFood(player, foodLevel);
                if (heldFood != null) {
                    FoodPreview preview = FoodPreview.computePreview(
                        foodLevel,
                        liveSat,
                        heldFood.nutrition(),
                        heldFood.saturation()
                    );
                    previewGainSat = preview.restoredSat();
                }
            }

            float dt = ExtHudSupport.frameDelta();
            if (!pillSatInitialized) {
                smoothedPillSat = liveSat;
                pillSatInitialized = true;
            } else {
                smoothedPillSat = ColorMath.damp(smoothedPillSat, liveSat, 12.0f, dt);
            }
        }

        float displaySat = previewMode ? 14.5f : smoothedPillSat;
        float numericSat = previewMode ? 14.5f : liveSat;

        Theme theme = ExtHudSupport.theme();
        int satCol = ColorMath.withAlpha(saturationColor.resolveColor(theme), 255);
        int satColBright = ColorMath.lerpArgb(satCol, 0xFFFFF8D6, 0.32f);

        String kicker = "SAT";
        String readout = String.format(Locale.ROOT, "%.1f / 20", numericSat);
        String gainText = previewGainSat > 0.05f
            ? String.format(Locale.ROOT, " +%.1f", previewGainSat)
            : "";

        float kickerScale = 0.64f;
        float valScale = 0.78f;
        float padLeft = 12.0f;
        float padRight = 8.0f;

        float kickerW = CpucFonts.kickerWidth(kicker, kickerScale);
        float readoutW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, readout, valScale);
        float gainW = gainText.isEmpty() ? 0.0f : CpucFonts.scaledWidth(CpucFonts.Face.MONO, gainText, 0.72f);
        float contentW = kickerW + 5.0f + readoutW + gainW;

        float w = Math.max(PILL_MIN_WIDTH, padLeft + contentW + padRight);
        float h = PILL_HEIGHT;
        ExtHudSupport.updateSize(this, w, h);

        ExtHudSupport.beginTransform(graphics, this);
        ExtHudSupport.drawBackdrop(graphics, this, w, h, 0.42f, 0.10f);

        // Signature golden micro-diamond accent on the left edge
        GlassRenderer.drawDiamondAccent(graphics, 6.0f, 8.5f, 3.6f, satCol);

        float textY = 4.2f;
        CpucFonts.drawKicker(
            graphics,
            kicker,
            padLeft,
            textY + 1.1f,
            ColorMath.withAlphaF(satCol, 0.92f),
            kickerScale
        );
        CpucFonts.drawScaled(
            graphics,
            CpucFonts.Face.MONO,
            readout,
            padLeft + kickerW + 5.0f,
            textY,
            valScale,
            theme.textPrimary(),
            false
        );
        if (!gainText.isEmpty()) {
            float pulse = computePulseAlpha(ExtHudSupport.elapsedSeconds());
            CpucFonts.drawScaled(
                graphics,
                CpucFonts.Face.MONO,
                gainText,
                padLeft + kickerW + 5.0f + readoutW,
                textY + 0.5f,
                0.72f,
                ColorMath.withAlphaF(satColBright, 0.65f + 0.35f * pulse),
                false
            );
        }

        // Smooth golden saturation progress bar across bottom of pill
        float barX = 8.0f;
        float barY = h - 6.5f;
        float barW = w - 16.0f;
        float barH = 3.2f;
        float fillRatio = saturationRatio(displaySat);

        GlassRenderer.drawProgressBar(
            graphics,
            barX,
            barY,
            barW,
            barH,
            fillRatio,
            satCol,
            satColBright,
            ExtHudSupport.COLOR_TRACK_BG
        );

        // Subtle projected gain bar overlay inside the pill when holding edible food
        if (previewGainSat > 0.05f) {
            float projRatio = saturationRatio(numericSat + previewGainSat);
            float startX = barX + barW * fillRatio;
            float extraW = Math.max(0.0f, barW * (projRatio - fillRatio));
            if (extraW > 0.5f) {
                float pulse = computePulseAlpha(ExtHudSupport.elapsedSeconds());
                GlassRenderer.drawRoundedRect(
                    graphics,
                    startX,
                    barY,
                    extraW,
                    barH,
                    barH * 0.5f,
                    ColorMath.withAlphaF(satColBright, pulse * 0.72f)
                );
            }
        }

        ExtHudSupport.endTransform(graphics);
    }

    // -------------------------------------------------------------------------
    // Player & Item Helpers
    // -------------------------------------------------------------------------

    private static Player resolveCameraPlayer(Minecraft mc) {
        if (mc == null) {
            return null;
        }
        if (mc.getCameraEntity() instanceof Player cameraPlayer) {
            return cameraPlayer;
        }
        return mc.player;
    }

    private static boolean isMountReplacingFoodBar(Player player) {
        Entity vehicle = player.getVehicle();
        if (vehicle instanceof LivingEntity livingVehicle && livingVehicle.showVehicleHealth()) {
            int maxVehicleHearts = Math.min(30, (int) (livingVehicle.getMaxHealth() + 0.5f) / 2);
            return maxVehicleHearts > 0;
        }
        return false;
    }

    private static FoodProperties resolveEdibleHeldFood(Player player, int currentFood) {
        FoodProperties main = extractEdibleFood(player.getMainHandItem(), currentFood);
        if (main != null) {
            return main;
        }
        return extractEdibleFood(player.getOffhandItem(), currentFood);
    }

    private static FoodProperties extractEdibleFood(ItemStack stack, int currentFood) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        FoodProperties props = stack.get(DataComponents.FOOD);
        if (props == null) {
            return null;
        }
        if (currentFood < MAX_FOOD || props.canAlwaysEat()) {
            return props;
        }
        return null;
    }

    private static float computePulseAlpha(float elapsedSeconds) {
        float wave = 0.5f + 0.5f * (float) Math.sin(elapsedSeconds * 5.2f);
        return 0.44f + 0.38f * wave;
    }

    // -------------------------------------------------------------------------
    // Pure-Java Testable Saturation, Food Preview & Drumstick Math
    // -------------------------------------------------------------------------

    public enum DrumstickState {
        EMPTY,
        HALF,
        FULL
    }

    /**
     * Pure-Java snapshot of food &amp; saturation restoration matching Minecraft 26.2's
     * {@link FoodData#eat(FoodProperties)} clamping rules ({@code food <= 20}, {@code sat <= projectedFood}).
     */
    public record FoodPreview(
        int currentFood,
        float currentSat,
        int restoredFood,
        float restoredSat,
        int projectedFood,
        float projectedSat
    ) {
        /**
         * Computes projected hunger and saturation after eating a food with MC 26.2
         * {@code FoodProperties.nutrition()} and {@code FoodProperties.saturation()} values
         * (e.g., Golden Apple: {@code nutrition = 4, saturation = 9.6f}).
         */
        public static FoodPreview computePreview(int food, float sat, int nutrition, float saturationMod) {
            int safeFood = ColorMath.clampInt(food, 0, MAX_FOOD);
            float safeSat = ColorMath.clamp(sat, 0.0f, (float) safeFood);
            int safeNutrition = Math.max(0, nutrition);
            float safeSatGain = Float.isNaN(saturationMod) ? 0.0f : Math.max(0.0f, saturationMod);

            int projectedFood = ColorMath.clampInt(safeFood + safeNutrition, 0, MAX_FOOD);
            float projectedSat = ColorMath.clamp(safeSat + safeSatGain, 0.0f, (float) projectedFood);

            int restoredFood = projectedFood - safeFood;
            float restoredSat = Math.max(0.0f, projectedSat - safeSat);

            return new FoodPreview(safeFood, safeSat, restoredFood, restoredSat, projectedFood, projectedSat);
        }

        /**
         * Convenience overload for legacy saturation modifiers (computes {@code nutrition * modifier * 2.0f},
         * matching {@code FoodConstants.saturationByModifier}).
         */
        public static FoodPreview computePreviewFromModifier(int food, float sat, int nutrition, float saturationModifier) {
            return computePreview(food, sat, nutrition, saturationByModifier(nutrition, saturationModifier));
        }

        public boolean hasGain() {
            return restoredFood > 0 || restoredSat > EPSILON;
        }
    }

    /**
     * Converts nutrition and saturation modifier into raw saturation points ({@code nutrition * modifier * 2.0f}),
     * matching Minecraft 26.2's {@code FoodConstants.saturationByModifier}.
     */
    public static float saturationByModifier(int nutrition, float saturationModifier) {
        if (nutrition <= 0 || Float.isNaN(saturationModifier) || saturationModifier <= 0.0f) {
            return 0.0f;
        }
        return nutrition * saturationModifier * 2.0f;
    }

    /**
     * Resolves whether drumstick slot {@code index} ({@code 0..9}, right-to-left) should render
     * {@link DrumstickState#EMPTY}, {@link DrumstickState#HALF}, or {@link DrumstickState#FULL}
     * for a given hunger or saturation value in {@code [0, 20]}.
     */
    public static DrumstickState drumstickState(float value, int index) {
        if (index < 0 || index >= DRUMSTICK_COUNT || Float.isNaN(value)) {
            return DrumstickState.EMPTY;
        }
        float clamped = ColorMath.clamp(value, 0.0f, MAX_SATURATION);
        float remaining = clamped - index * 2.0f;
        if (remaining >= 2.0f - EPSILON) {
            return DrumstickState.FULL;
        }
        if (remaining > EPSILON) {
            return DrumstickState.HALF;
        }
        return DrumstickState.EMPTY;
    }

    /**
     * Exact fractional fill in {@code [0, 1]} for drumstick slot {@code index} ({@code 0..9}).
     */
    public static float drumstickFraction(float value, int index) {
        if (index < 0 || index >= DRUMSTICK_COUNT || Float.isNaN(value)) {
            return 0.0f;
        }
        float clamped = ColorMath.clamp(value, 0.0f, MAX_SATURATION);
        return ColorMath.clamp((clamped - index * 2.0f) * 0.5f, 0.0f, 1.0f);
    }

    /**
     * Exact screen X coordinate of drumstick {@code index} ({@code 0..9}, right-to-left)
     * matching MC 26.2 {@code Hud.extractFood}: {@code right - index * 8 - 9}.
     */
    public static int drumstickX(int barRightX, int index) {
        return barRightX - index * 8 - 9;
    }

    /**
     * Normalized saturation fill ratio in {@code [0, 1]} across the 20-point scale.
     */
    public static float saturationRatio(float saturation) {
        return ColorMath.clamp(saturation / MAX_SATURATION, 0.0f, 1.0f);
    }

    /**
     * Normalized exhaustion cycle ratio in {@code [0, 1]} relative to vanilla's {@code 4.0f} drop threshold.
     */
    public static float exhaustionRatio(float exhaustion) {
        return ColorMath.clamp(exhaustion / EXHAUSTION_THRESHOLD, 0.0f, 1.0f);
    }

    /**
     * Converts a normalized {@code [0, 1]} bar ratio into exact integer pixel width.
     */
    public static int barFillPixels(float ratio, int totalWidthPx) {
        if (totalWidthPx <= 0 || Float.isNaN(ratio)) {
            return 0;
        }
        return Math.round(ColorMath.clamp(ratio, 0.0f, 1.0f) * totalWidthPx);
    }

    // -------------------------------------------------------------------------
    // Settings Accessors
    // -------------------------------------------------------------------------

    public BoolSetting getShowSaturationOverlay() {
        return showSaturationOverlay;
    }

    public BoolSetting getShowHeldFoodPreview() {
        return showHeldFoodPreview;
    }

    public BoolSetting getShowExhaustionBar() {
        return showExhaustionBar;
    }

    public BoolSetting getShowGlassPill() {
        return showGlassPill;
    }

    public ColorSetting getSaturationColor() {
        return saturationColor;
    }
}

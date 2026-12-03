package dev.cpuc.modules.animations;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.EntityAttackEvent;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ColorSetting;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.GlassRenderer;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Razor-sharp pixel-aligned PvP crosshair replacement supporting CROSS, DOT, CIRCLE, and T_SHAPE styles,
 * optional dynamic movement gap, crisp diagonal hit-marker ticks on {@link EntityAttackEvent},
 * and automatic theme-accent tinting when aiming at a Player or End Crystal.
 */
public final class CustomCrosshairModule extends Module {
    public static final String ID = "custom_crosshair";

    public enum CrosshairMode {
        CROSS("Cross"),
        DOT("Dot"),
        CIRCLE("Circle"),
        T_SHAPE("T-Shape");

        private final String label;

        CrosshairMode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final ModeSetting<CrosshairMode> mode;
    private final NumberSetting size;
    private final NumberSetting thickness;
    private final NumberSetting gap;
    private final BoolSetting centerDot;
    private final BoolSetting outline;
    private final BoolSetting dynamicGap;
    private final BoolSetting hitMarker;
    private final BoolSetting targetTint;
    private final BoolSetting attackCooldownBar;
    private final ColorSetting color;

    private final SpringFloat dynamicSpread = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat targetTintMix = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat hitMarkerPulse = SpringFloat.of(0.0f, 380.0f, 24.0f);
    private boolean lastHitCritical = false;

    public CustomCrosshairModule() {
        super(
            ID,
            "Custom Crosshair",
            "Razor-sharp pixel-aligned PvP crosshair with crisp 1px border, hit-marker ticks, and Player/End Crystal target tint.",
            Category.ANIMATIONS,
            true
        );

        this.mode = modeSetting("mode", "Style", "Crosshair silhouette.", CrosshairMode.CROSS);
        this.size = numberSetting("size", "Size", "Arm length or ring radius in pixels.", 4.0, 1.0, 14.0, 1.0, "px");
        this.thickness = numberSetting("thickness", "Thickness", "Integer stroke width of the crosshair lines.", 1.0, 1.0, 3.0, 1.0, "px");
        this.gap = numberSetting("gap", "Center Gap", "Inner spacing around center pixel.", 2.0, 0.0, 10.0, 1.0, "px");
        this.centerDot = boolSetting("center_dot", "Center Dot", "Render a crisp pixel-aligned center aiming dot.", false);
        this.outline = boolSetting("outline", "Outline", "Draw a crisp 1px dark border around each bar for visibility.", true);
        this.dynamicGap = boolSetting("dynamic_gap", "Dynamic Gap", "Expand the crosshair gap while sprinting or airborne.", false);
        this.hitMarker = boolSetting("hit_marker", "Hit Marker", "Pulse crisp thin diagonal ticks when landing an attack.", true);
        this.targetTint = boolSetting("target_tint", "Target Accent Tint", "Shift crosshair to theme accent when aiming at a Player or End Crystal.", true);
        this.attackCooldownBar = boolSetting("attack_cooldown", "Attack Cooldown Bar", "Show a sleek micro-progress bar under the crosshair while recharging.", true);
        this.color = colorSetting("color", "Color", "Primary crosshair color.", 0xFFF8FAFC, false);
    }

    public void onEntityAttack(EntityAttackEvent event) {
        if (event == null || !hitMarker.get()) {
            return;
        }
        this.lastHitCritical = event.critical();
        this.hitMarkerPulse.setValueImmediate(1.0f);
        this.hitMarkerPulse.setTarget(0.0f);
    }

    public boolean shouldReplaceVanilla() {
        CpucClient cpuc = CpucClient.getInstance();
        Minecraft mc = Minecraft.getInstance();
        if (cpuc == null || mc == null || mc.player == null) {
            return false;
        }
        if (mc.gui != null && mc.gui.hud != null && mc.gui.hud.isHidden()) {
            return false;
        }
        return isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    public void renderCrosshair(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        CpucClient cpuc = CpucClient.getInstance();
        Minecraft mc = Minecraft.getInstance();
        if (cpuc == null || mc == null || mc.player == null) {
            return;
        }
        if ((mc.gui != null && mc.gui.hud != null && mc.gui.hud.isHidden()) || !mc.options.getCameraType().isFirstPerson() || mc.gui.screen() != null) {
            return;
        }

        float dt = cpuc.frameDeltaSeconds();
        Theme theme = cpuc.themeManager().getRenderedTheme();

        // Dynamic gap driven by horizontal velocity & airborne state
        float targetSpread = 0.0f;
        if (dynamicGap.get()) {
            Vec3 vel = mc.player.getDeltaMovement();
            float horizSpeed = (float) Math.hypot(vel.x, vel.z);
            targetSpread = Math.min(4.5f, horizSpeed * 12.0f);
            if (!mc.player.onGround()) {
                targetSpread += 2.0f;
            }
            if (mc.player.isSprinting()) {
                targetSpread += 0.8f;
            }
        }
        dynamicSpread.setTarget(targetSpread);
        float extraGap = Math.max(0.0f, dynamicSpread.update(dt));

        // Target detection: Player or EndCrystal under reticle
        boolean aimingPriorityTarget = targetTint.get() && isAimingAtPriorityTarget(mc);
        targetTintMix.setTarget(aimingPriorityTarget ? 1.0f : 0.0f);
        float tintFactor = ColorMath.clamp(targetTintMix.update(dt), 0.0f, 1.0f);

        float hitPulse = ColorMath.clamp(hitMarkerPulse.update(dt), 0.0f, 1.2f);

        int baseColor = color.resolveColor(theme);
        int accentColor = ColorMath.withAlpha(theme.accentPrimary(), ColorMath.alpha(baseColor));
        int drawColor = ColorMath.lerpArgb(baseColor, accentColor, tintFactor);
        float colorAlpha = ColorMath.alpha(drawColor) / 255.0f;
        int outlineColor = ColorMath.withAlphaF(0xFF000000, 0.85f * colorAlpha);

        int cx = graphics.guiWidth() / 2;
        int cy = graphics.guiHeight() / 2;
        int armLen = Math.max(1, Math.round(size.getFloat()));
        int t = Math.max(1, Math.round(thickness.getFloat()));
        int g = Math.max(0, Math.round(gap.getFloat() + extraGap));
        boolean drawOutline = outline.get();

        // Exact integer center block [cLeft, cRight) x [cTop, cBottom) of size t x t
        int cLeft = cx - t / 2;
        int cRight = cLeft + t;
        int cTop = cy - t / 2;
        int cBottom = cTop + t;

        switch (mode.get()) {
            case CROSS -> {
                if (g == 0) {
                    int vTop = cTop - armLen;
                    int vBot = cBottom + armLen;
                    int hLeft = cLeft - armLen;
                    int hRight = cRight + armLen;
                    if (drawOutline) {
                        fillOutline(graphics, cLeft, vTop, cRight, vBot, outlineColor);
                        fillOutline(graphics, hLeft, cTop, hRight, cBottom, outlineColor);
                    }
                    graphics.fill(cLeft, vTop, cRight, vBot, drawColor);
                    graphics.fill(hLeft, cTop, hRight, cBottom, drawColor);
                } else {
                    int topY0 = cTop - g - armLen;
                    int topY1 = cTop - g;
                    int botY0 = cBottom + g;
                    int botY1 = cBottom + g + armLen;
                    int leftX0 = cLeft - g - armLen;
                    int leftX1 = cLeft - g;
                    int rightX0 = cRight + g;
                    int rightX1 = cRight + g + armLen;
                    if (drawOutline) {
                        fillOutline(graphics, cLeft, topY0, cRight, topY1, outlineColor);
                        fillOutline(graphics, cLeft, botY0, cRight, botY1, outlineColor);
                        fillOutline(graphics, leftX0, cTop, leftX1, cBottom, outlineColor);
                        fillOutline(graphics, rightX0, cTop, rightX1, cBottom, outlineColor);
                    }
                    graphics.fill(cLeft, topY0, cRight, topY1, drawColor);
                    graphics.fill(cLeft, botY0, cRight, botY1, drawColor);
                    graphics.fill(leftX0, cTop, leftX1, cBottom, drawColor);
                    graphics.fill(rightX0, cTop, rightX1, cBottom, drawColor);
                }
            }
            case T_SHAPE -> {
                if (g == 0) {
                    int botY1 = cBottom + armLen;
                    int hLeft = cLeft - armLen;
                    int hRight = cRight + armLen;
                    if (drawOutline) {
                        fillOutline(graphics, cLeft, cTop, cRight, botY1, outlineColor);
                        fillOutline(graphics, hLeft, cTop, hRight, cBottom, outlineColor);
                    }
                    graphics.fill(cLeft, cTop, cRight, botY1, drawColor);
                    graphics.fill(hLeft, cTop, hRight, cBottom, drawColor);
                } else {
                    int botY0 = cBottom + g;
                    int botY1 = cBottom + g + armLen;
                    int leftX0 = cLeft - g - armLen;
                    int leftX1 = cLeft - g;
                    int rightX0 = cRight + g;
                    int rightX1 = cRight + g + armLen;
                    if (drawOutline) {
                        fillOutline(graphics, cLeft, botY0, cRight, botY1, outlineColor);
                        fillOutline(graphics, leftX0, cTop, leftX1, cBottom, outlineColor);
                        fillOutline(graphics, rightX0, cTop, rightX1, cBottom, outlineColor);
                    }
                    graphics.fill(cLeft, botY0, cRight, botY1, drawColor);
                    graphics.fill(leftX0, cTop, leftX1, cBottom, drawColor);
                    graphics.fill(rightX0, cTop, rightX1, cBottom, drawColor);
                }
            }
            case CIRCLE -> {
                float ringCx = (cLeft + cRight) * 0.5f;
                float ringCy = (cTop + cBottom) * 0.5f;
                float radius = Math.max(2.0f, armLen + extraGap * 0.5f);
                float stroke = Math.max(1.0f, t);
                if (drawOutline) {
                    GlassRenderer.drawCircle(graphics, ringCx, ringCy, radius + 0.5f, 0, outlineColor, stroke + 1.5f);
                }
                GlassRenderer.drawCircle(graphics, ringCx, ringCy, radius, 0, drawColor, stroke);
            }
            case DOT -> {
                if (drawOutline) {
                    fillOutline(graphics, cLeft, cTop, cRight, cBottom, outlineColor);
                }
                graphics.fill(cLeft, cTop, cRight, cBottom, drawColor);
            }
        }

        // Optional pixel-aligned center dot (for non-DOT modes)
        if (centerDot.get() && mode.get() != CrosshairMode.DOT) {
            if (drawOutline) {
                fillOutline(graphics, cLeft, cTop, cRight, cBottom, outlineColor);
            }
            graphics.fill(cLeft, cTop, cRight, cBottom, drawColor);
        }

        // Crisp thin diagonal pixel hit-marker ticks on EntityAttackEvent
        if (hitMarker.get() && hitPulse > 0.03f) {
            float alpha = ColorMath.clamp(hitPulse, 0.0f, 1.0f);
            int hmBase = lastHitCritical ? theme.accentTertiary() : theme.accentPrimary();
            int hmCol = ColorMath.withAlphaF(hmBase, alpha * 0.96f);
            int hmOut = ColorMath.withAlphaF(0xFF000000, alpha * 0.72f);
            int inner = Math.round(3.0f + (1.0f - alpha) * 2.0f);
            int tickLen = lastHitCritical ? 5 : 4;

            if (drawOutline) {
                drawCrispDiagonalTick(graphics, cRight - 1 + inner, cTop - inner, 1, -1, tickLen, hmOut, true);
                drawCrispDiagonalTick(graphics, cLeft - inner, cTop - inner, -1, -1, tickLen, hmOut, true);
                drawCrispDiagonalTick(graphics, cRight - 1 + inner, cBottom - 1 + inner, 1, 1, tickLen, hmOut, true);
                drawCrispDiagonalTick(graphics, cLeft - inner, cBottom - 1 + inner, -1, 1, tickLen, hmOut, true);
            }
            drawCrispDiagonalTick(graphics, cRight - 1 + inner, cTop - inner, 1, -1, tickLen, hmCol, false);
            drawCrispDiagonalTick(graphics, cLeft - inner, cTop - inner, -1, -1, tickLen, hmCol, false);
            drawCrispDiagonalTick(graphics, cRight - 1 + inner, cBottom - 1 + inner, 1, 1, tickLen, hmCol, false);
            drawCrispDiagonalTick(graphics, cLeft - inner, cBottom - 1 + inner, -1, 1, tickLen, hmCol, false);
        }

        // Sleek micro attack cooldown bar beneath crosshair
        if (attackCooldownBar.get() && mc.options.attackIndicator().get() == AttackIndicatorStatus.CROSSHAIR) {
            float progress = mc.player.getAttackStrengthScale(0.0f);
            if (progress < 1.0f) {
                float barW = 16.0f;
                float barH = 2.0f;
                float barY = cBottom + Math.max(9.0f, g + armLen + 4.0f);
                GlassRenderer.drawProgressBar(
                    graphics,
                    (cLeft + cRight) * 0.5f - barW * 0.5f,
                    barY,
                    barW,
                    barH,
                    progress,
                    theme.accentPrimary(),
                    theme.accentSecondary(),
                    GlassRenderer.withAlpha(0xFF0A0F1A, 0.72f)
                );
            }
        }
    }

    private static boolean isAimingAtPriorityTarget(Minecraft mc) {
        Entity picked = mc.crosshairPickEntity;
        if (picked == null && mc.hitResult instanceof EntityHitResult ehr) {
            picked = ehr.getEntity();
        }
        return picked instanceof Player || picked instanceof EndCrystal;
    }

    private static void fillOutline(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int outlineArgb) {
        graphics.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, outlineArgb);
    }

    private static void drawCrispDiagonalTick(
        GuiGraphicsExtractor graphics,
        int startX,
        int startY,
        int dx,
        int dy,
        int length,
        int argb,
        boolean shadowOnly
    ) {
        for (int i = 0; i < length; i++) {
            int px = startX + dx * i;
            int py = startY + dy * i;
            if (shadowOnly) {
                graphics.fill(px + 1, py + 1, px + 2, py + 2, argb);
            } else {
                graphics.fill(px, py, px + 1, py + 1, argb);
            }
        }
    }

    public ModeSetting<CrosshairMode> mode() {
        return mode;
    }

    public NumberSetting size() {
        return size;
    }

    public NumberSetting thickness() {
        return thickness;
    }

    public NumberSetting gap() {
        return gap;
    }

    public BoolSetting centerDot() {
        return centerDot;
    }

    public BoolSetting outline() {
        return outline;
    }

    public BoolSetting dynamicGap() {
        return dynamicGap;
    }

    public BoolSetting hitMarker() {
        return hitMarker;
    }

    public BoolSetting targetTint() {
        return targetTint;
    }

    public ColorSetting color() {
        return color;
    }
}

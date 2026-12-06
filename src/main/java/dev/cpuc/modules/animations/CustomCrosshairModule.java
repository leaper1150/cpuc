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
 * Boutique razor-sharp integer pixel-grid PvP crosshair suite with 12 handcrafted styles,
 * 4-connected 1px auto-outline via merged horizontal spans, optional dynamic movement spread,
 * crisp diagonal hit-marker ticks on {@link EntityAttackEvent}, and Player/End Crystal accent tinting.
 */
public final class CustomCrosshairModule extends Module {
    public static final String ID = "custom_crosshair";

    private static final int DEFAULT_OUTLINE_RGB = 0x05070C;
    private static final int DEFAULT_OUTLINE_ALPHA = 0xCC;

    public enum CrosshairMode {
        CLASSIC_PLUS("Classic +"),
        CRYSTAL_DIAMOND("Crystal Diamond"),
        CORNER_BOX("Corner Box"),
        BRACKETS("Brackets"),
        CHEVRON("Chevron"),
        X_RETICLE("X-Reticle"),
        SPLIT_RING("Split Ring"),
        T_PRO("T-Pro"),
        TRIANGLE("Triangle"),
        WINGS("Wings"),
        PRO_DOT("Pro Dot"),
        PIXEL_CIRCLE("Pixel Circle");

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

    private final PixelCanvas canvas = new PixelCanvas();

    public CustomCrosshairModule() {
        super(
            ID,
            "Custom Crosshair",
            "Boutique pixel-grid PvP crosshair suite with 12 handcrafted styles, crisp 1px auto-outline, hit-marker ticks, and Player/End Crystal target tint.",
            Category.ANIMATIONS,
            true
        );

        this.mode = modeSetting("mode", "Style", "Handcrafted pixel-art crosshair silhouette.", CrosshairMode.CRYSTAL_DIAMOND);
        this.size = numberSetting("size", "Size", "Arm length or silhouette radius in integer pixels.", 4.0, 1.0, 14.0, 1.0, "px");
        this.thickness = numberSetting("thickness", "Thickness", "Integer stroke width in pixels.", 1.0, 1.0, 3.0, 1.0, "px");
        this.gap = numberSetting("gap", "Center Gap", "Inner spacing around the center aiming pixel.", 2.0, 0.0, 10.0, 1.0, "px");
        this.centerDot = boolSetting("center_dot", "Center Dot", "Render a crisp pixel-aligned center aiming dot.", true);
        this.outline = boolSetting("outline", "Outline", "Draw a razor-sharp 1px dark 4-connected outline for maximum contrast.", true);
        this.dynamicGap = boolSetting("dynamic_gap", "Dynamic Gap", "Expand the crosshair smoothly while sprinting or airborne.", false);
        this.hitMarker = boolSetting("hit_marker", "Hit Marker", "Pulse crisp diagonal pixel ticks when landing an attack.", true);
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

    /**
     * Renders the live configured crosshair at exact integer pixel coordinates onto any UI surface
     * (e.g., the Settings Drawer split-tone preview card).
     */
    public void renderPreview(GuiGraphicsExtractor graphics, int cx, int cy) {
        if (graphics == null) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        Theme theme = cpuc != null ? cpuc.themeManager().getRenderedTheme() : null;
        int drawColor = theme != null ? color.resolveColor(theme) : color.getArgb();
        int outlineColor = resolveOutlineColor(drawColor);

        int armLen = Math.max(1, Math.round(size.getFloat()));
        int t = Math.max(1, Math.round(thickness.getFloat()));
        int g = Math.max(0, Math.round(gap.getFloat()));

        rasterizeCrosshair(mode.get(), armLen, t, g, 0, centerDot.get());
        canvas.render(graphics, cx, cy, drawColor, outline.get(), outlineColor);
    }

    /**
     * Float overload convenience wrapper for {@link #renderPreview(GuiGraphicsExtractor, int, int)}.
     */
    public void renderPreview(GuiGraphicsExtractor graphics, float cx, float cy) {
        renderPreview(graphics, Math.round(cx), Math.round(cy));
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
        int outlineColor = resolveOutlineColor(drawColor);

        int cx = graphics.guiWidth() / 2;
        int cy = graphics.guiHeight() / 2;
        int armLen = Math.max(1, Math.round(size.getFloat()));
        int t = Math.max(1, Math.round(thickness.getFloat()));
        int dynExtra = Math.max(0, Math.round(extraGap));
        int baseGap = Math.max(0, Math.round(gap.getFloat()));
        boolean drawOutline = outline.get();

        rasterizeCrosshair(mode.get(), armLen, t, baseGap, dynExtra, centerDot.get());
        int bottomExtent = canvas.maxOffsetY();
        canvas.render(graphics, cx, cy, drawColor, drawOutline, outlineColor);

        // Crisp thin diagonal pixel hit-marker ticks on EntityAttackEvent
        if (hitMarker.get() && hitPulse > 0.03f) {
            float alpha = ColorMath.clamp(hitPulse, 0.0f, 1.0f);
            int hmBase = lastHitCritical ? theme.accentTertiary() : theme.accentPrimary();
            int hmCol = ColorMath.withAlphaF(hmBase, alpha * 0.96f);
            int hmOut = (Math.round(DEFAULT_OUTLINE_ALPHA * alpha * 0.85f) << 24) | DEFAULT_OUTLINE_RGB;
            int inner = Math.round(3.0f + (1.0f - alpha) * 2.0f);
            int tickLen = lastHitCritical ? 5 : 4;

            canvas.clear();
            for (int i = 0; i < tickLen; i++) {
                int d = inner + i;
                canvas.plot(d, -d);
                canvas.plot(-d, -d);
                canvas.plot(d, d);
                canvas.plot(-d, d);
            }
            canvas.render(graphics, cx, cy, hmCol, drawOutline, hmOut);
        }

        // Sleek micro attack cooldown bar beneath crosshair
        if (attackCooldownBar.get() && mc.options.attackIndicator().get() == AttackIndicatorStatus.CROSSHAIR) {
            float progress = mc.player.getAttackStrengthScale(0.0f);
            if (progress < 1.0f) {
                float barW = 16.0f;
                float barH = 2.0f;
                float barY = cy + Math.max(9.0f, bottomExtent + 5.0f);
                GlassRenderer.drawProgressBar(
                    graphics,
                    cx + 0.5f - barW * 0.5f,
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

    private static int resolveOutlineColor(int foregroundArgb) {
        float alphaScale = ColorMath.alpha(foregroundArgb) / 255.0f;
        int outAlpha = Math.max(0, Math.min(255, Math.round(DEFAULT_OUTLINE_ALPHA * alphaScale)));
        return (outAlpha << 24) | DEFAULT_OUTLINE_RGB;
    }

    /**
     * Plots the selected crosshair silhouette (and optional center dot) onto the reusable integer {@link PixelCanvas}.
     */
    private void rasterizeCrosshair(
        CrosshairMode activeMode,
        int armLen,
        int t,
        int baseGap,
        int dynExtra,
        boolean showCenterDot
    ) {
        canvas.clear();

        int g = baseGap + dynExtra;
        int cLeft = -t / 2;
        int cRight = cLeft + t;
        int cTop = -t / 2;
        int cBottom = cTop + t;

        switch (activeMode) {
            case CLASSIC_PLUS -> {
                if (g == 0) {
                    canvas.fillRect(cLeft, cTop - armLen, cRight, cBottom + armLen);
                    canvas.fillRect(cLeft - armLen, cTop, cRight + armLen, cBottom);
                } else {
                    canvas.fillRect(cLeft, cTop - g - armLen, cRight, cTop - g);
                    canvas.fillRect(cLeft, cBottom + g, cRight, cBottom + g + armLen);
                    canvas.fillRect(cLeft - g - armLen, cTop, cLeft - g, cBottom);
                    canvas.fillRect(cRight + g, cTop, cRight + g + armLen, cBottom);
                }
            }
            case CRYSTAL_DIAMOND -> {
                int r = Math.min(24, Math.max(2, armLen + baseGap - 2 + dynExtra));
                for (int k = 0; k < t; k++) {
                    int rk = r + k;
                    for (int d = 0; d <= rk; d++) {
                        int ox = d;
                        int oy = rk - d;
                        canvas.plot(ox, oy);
                        canvas.plot(-ox, oy);
                        canvas.plot(ox, -oy);
                        canvas.plot(-ox, -oy);
                    }
                }
            }
            case CORNER_BOX -> {
                int leg = Math.max(2, (armLen + 1) / 2 + 1);
                int dist = Math.min(26, Math.max(leg, g + leg));
                int st = Math.min(t, leg);
                // Top-left corner
                canvas.fillRect(-dist, -dist, -dist + leg, -dist + st);
                canvas.fillRect(-dist, -dist, -dist + st, -dist + leg);
                // Top-right corner
                canvas.fillRect(dist - leg + 1, -dist, dist + 1, -dist + st);
                canvas.fillRect(dist - st + 1, -dist, dist + 1, -dist + leg);
                // Bottom-left corner
                canvas.fillRect(-dist, dist - st + 1, -dist + leg, dist + 1);
                canvas.fillRect(-dist, dist - leg + 1, -dist + st, dist + 1);
                // Bottom-right corner
                canvas.fillRect(dist - leg + 1, dist - st + 1, dist + 1, dist + 1);
                canvas.fillRect(dist - st + 1, dist - leg + 1, dist + 1, dist + 1);
            }
            case BRACKETS -> {
                int halfH = Math.min(24, Math.max(2, armLen));
                int dist = Math.min(26, Math.max(2, g + 2 + Math.max(0, (armLen - 4) / 2)));
                int lip = Math.max(2, Math.min(dist - 1, 2 + Math.max(0, armLen - 2) / 3));
                int st = Math.min(t, Math.min(lip, halfH));
                // Left bracket [
                canvas.fillRect(-dist, -halfH, -dist + st, halfH + 1);
                canvas.fillRect(-dist, -halfH, -dist + lip, -halfH + st);
                canvas.fillRect(-dist, halfH - st + 1, -dist + lip, halfH + 1);
                // Right bracket ]
                canvas.fillRect(dist - st + 1, -halfH, dist + 1, halfH + 1);
                canvas.fillRect(dist - lip + 1, -halfH, dist + 1, -halfH + st);
                canvas.fillRect(dist - lip + 1, halfH - st + 1, dist + 1, halfH + 1);
            }
            case CHEVRON -> {
                int span = Math.min(24, Math.max(2, armLen + dynExtra));
                int yTop = -Math.min(g, span);
                for (int k = 0; k < t; k++) {
                    for (int i = 0; i <= span; i++) {
                        canvas.plot(-i, yTop + i + k);
                        canvas.plot(i, yTop + i + k);
                    }
                }
            }
            case X_RETICLE -> {
                int start = g == 0 ? 0 : g;
                int end = Math.min(25, g == 0 ? armLen : g + armLen - 1);
                for (int i = start; i <= end; i++) {
                    plotQuadDiagonal(i, t, i > start);
                }
            }
            case SPLIT_RING -> {
                int r = Math.min(24, Math.max(3, armLen + 1 + dynExtra));
                int cutHalf = baseGap == 0 ? 0 : Math.min(r - 2, Math.max(1, (baseGap + 1) / 2));
                canvas.drawPixelRing(r, t, cutHalf);
            }
            case T_PRO -> {
                if (g == 0) {
                    canvas.fillRect(cLeft, cTop, cRight, cBottom + armLen);
                    canvas.fillRect(cLeft - armLen, cTop, cRight + armLen, cBottom);
                } else {
                    canvas.fillRect(cLeft, cBottom + g, cRight, cBottom + g + armLen);
                    canvas.fillRect(cLeft - g - armLen, cTop, cLeft - g, cBottom);
                    canvas.fillRect(cRight + g, cTop, cRight + g + armLen, cBottom);
                }
            }
            case TRIANGLE -> {
                int span = Math.min(24, Math.max(3, armLen + Math.max(0, baseGap - 1) + dynExtra));
                int topY = -(span * 3 / 5);
                int botY = topY + span;
                int layers = Math.min(t, Math.max(1, span / 2));
                for (int k = 0; k < layers; k++) {
                    int legLen = span - k;
                    for (int i = 0; i <= legLen; i++) {
                        canvas.plot(-i, topY + k + i);
                        canvas.plot(i, topY + k + i);
                    }
                    canvas.fillRect(-legLen, botY - k, legLen + 1, botY - k + 1);
                }
            }
            case WINGS -> {
                int startX = Math.max(1, g + 1);
                int flatLen = Math.max(2, (armLen + 2) / 2);
                int tipLen = Math.max(1, armLen / 2);
                // Horizontal wing shoulders flanking center
                canvas.fillRect(-(startX + flatLen - 1), cTop, -startX + 1, cBottom);
                canvas.fillRect(startX, cTop, startX + flatLen, cBottom);
                // Crisp 45-degree swept outer wingtips
                int tipBaseX = startX + flatLen - 1;
                for (int i = 1; i <= tipLen; i++) {
                    for (int k = 0; k < t; k++) {
                        canvas.plot(-(tipBaseX + i), cTop + i + k);
                        canvas.plot(tipBaseX + i, cTop + i + k);
                    }
                }
            }
            case PRO_DOT -> canvas.fillRect(cLeft, cTop, cRight, cBottom);
            case PIXEL_CIRCLE -> {
                int r = Math.min(24, Math.max(2, armLen + Math.max(0, baseGap - 2) + dynExtra));
                canvas.drawPixelRing(r, t, -1);
            }
        }

        // Optional pixel-aligned center aiming dot merged into the same grid so outlines fuse seamlessly
        if (showCenterDot && activeMode != CrosshairMode.PRO_DOT) {
            canvas.fillRect(cLeft, cTop, cRight, cBottom);
        }
    }

    private void plotQuadDiagonal(int dist, int t, boolean includeInner) {
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                canvas.plot(sx * dist, sy * dist);
                if (t >= 2) {
                    canvas.plot(sx * (dist + 1), sy * dist);
                    canvas.plot(sx * dist, sy * (dist + 1));
                }
                if (t >= 3 && includeInner && dist > 0) {
                    canvas.plot(sx * (dist - 1), sy * dist);
                    canvas.plot(sx * dist, sy * (dist - 1));
                }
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

    /**
     * Zero-allocation integer pixel-grid renderer supporting crisp 4-connected 1px auto-outlines
     * and merged horizontal {@link GuiGraphicsExtractor#fill(int, int, int, int, int)} span batching.
     */
    private static final class PixelCanvas {
        private static final int GRID_RADIUS = 30;
        private static final int GRID_SIZE = GRID_RADIUS * 2 + 1;

        private final boolean[] cells = new boolean[GRID_SIZE * GRID_SIZE];
        private boolean dirty = false;
        private int minX = GRID_SIZE;
        private int maxX = -1;
        private int minY = GRID_SIZE;
        private int maxY = -1;

        void clear() {
            if (!dirty) {
                return;
            }
            for (int y = minY; y <= maxY; y++) {
                int rowOffset = y * GRID_SIZE;
                for (int x = minX; x <= maxX; x++) {
                    cells[rowOffset + x] = false;
                }
            }
            dirty = false;
            minX = GRID_SIZE;
            maxX = -1;
            minY = GRID_SIZE;
            maxY = -1;
        }

        void plot(int dx, int dy) {
            int gx = GRID_RADIUS + dx;
            int gy = GRID_RADIUS + dy;
            // Reserve a 1-cell border so 4-neighbor outline lookups never exceed bounds
            if (gx <= 0 || gx >= GRID_SIZE - 1 || gy <= 0 || gy >= GRID_SIZE - 1) {
                return;
            }
            cells[gy * GRID_SIZE + gx] = true;
            dirty = true;
            if (gx < minX) minX = gx;
            if (gx > maxX) maxX = gx;
            if (gy < minY) minY = gy;
            if (gy > maxY) maxY = gy;
        }

        void fillRect(int x0, int y0, int x1, int y1) {
            for (int y = y0; y < y1; y++) {
                for (int x = x0; x < x1; x++) {
                    plot(x, y);
                }
            }
        }

        void drawPixelRing(int radius, int thickness, int cutHalf) {
            if (thickness <= 1) {
                int x = radius;
                int y = 0;
                int d = 1 - radius;
                while (x >= y) {
                    if (x == y && (x * x + y * y) > radius * radius + 1) {
                        break;
                    }
                    plotRingOctantPair(x, y, cutHalf);
                    y++;
                    if (d < 0) {
                        d += 2 * y + 1;
                    } else {
                        x--;
                        d += 2 * (y - x) + 1;
                    }
                }
            } else {
                float rInner = radius - 0.5f;
                float rOuter = radius + thickness - 0.5f;
                float minSq = rInner * rInner;
                float maxSq = rOuter * rOuter;
                int bound = radius + thickness;
                for (int py = -bound; py <= bound; py++) {
                    int ay = Math.abs(py);
                    if (cutHalf >= 0 && ay <= cutHalf) {
                        continue;
                    }
                    int pySq = py * py;
                    for (int px = -bound; px <= bound; px++) {
                        if (cutHalf >= 0 && Math.abs(px) <= cutHalf) {
                            continue;
                        }
                        int distSq = px * px + pySq;
                        if (distSq >= minSq && distSq <= maxSq) {
                            plot(px, py);
                        }
                    }
                }
            }
        }

        private void plotRingOctantPair(int ox, int oy, int cutHalf) {
            if (cutHalf < 0 || (ox > cutHalf && oy > cutHalf)) {
                plot(ox, oy);
                plot(-ox, oy);
                plot(ox, -oy);
                plot(-ox, -oy);
            }
            if (ox != oy && (cutHalf < 0 || (oy > cutHalf && ox > cutHalf))) {
                plot(oy, ox);
                plot(-oy, ox);
                plot(oy, -ox);
                plot(-oy, -ox);
            }
        }

        int maxOffsetY() {
            return dirty ? (maxY - GRID_RADIUS) : 0;
        }

        void render(
            GuiGraphicsExtractor graphics,
            int cx,
            int cy,
            int fgColor,
            boolean drawOutline,
            int outlineColor
        ) {
            if (!dirty) {
                return;
            }

            // Pass 1: 4-connected crisp 1px auto-outline via merged horizontal spans
            if (drawOutline && ColorMath.alpha(outlineColor) > 0) {
                int yStart = minY - 1;
                int yEnd = maxY + 1;
                int xStart = minX - 1;
                int xEnd = maxX + 1;
                for (int y = yStart; y <= yEnd; y++) {
                    int rowOffset = y * GRID_SIZE;
                    int py = cy + (y - GRID_RADIUS);
                    int runStart = -1;
                    for (int x = xStart; x <= xEnd; x++) {
                        int idx = rowOffset + x;
                        boolean isOutline = !cells[idx] && (
                            (x > 0 && cells[idx - 1])
                                || (x < GRID_SIZE - 1 && cells[idx + 1])
                                || (y > 0 && cells[idx - GRID_SIZE])
                                || (y < GRID_SIZE - 1 && cells[idx + GRID_SIZE])
                        );
                        if (isOutline) {
                            if (runStart < 0) {
                                runStart = x;
                            }
                        } else if (runStart >= 0) {
                            int px0 = cx + (runStart - GRID_RADIUS);
                            int px1 = cx + (x - GRID_RADIUS);
                            graphics.fill(px0, py, px1, py + 1, outlineColor);
                            runStart = -1;
                        }
                    }
                    if (runStart >= 0) {
                        int px0 = cx + (runStart - GRID_RADIUS);
                        int px1 = cx + (xEnd + 1 - GRID_RADIUS);
                        graphics.fill(px0, py, px1, py + 1, outlineColor);
                    }
                }
            }

            // Pass 2: Foreground silhouette via merged horizontal spans
            if (ColorMath.alpha(fgColor) > 0) {
                for (int y = minY; y <= maxY; y++) {
                    int rowOffset = y * GRID_SIZE;
                    int py = cy + (y - GRID_RADIUS);
                    int runStart = -1;
                    for (int x = minX; x <= maxX; x++) {
                        if (cells[rowOffset + x]) {
                            if (runStart < 0) {
                                runStart = x;
                            }
                        } else if (runStart >= 0) {
                            int px0 = cx + (runStart - GRID_RADIUS);
                            int px1 = cx + (x - GRID_RADIUS);
                            graphics.fill(px0, py, px1, py + 1, fgColor);
                            runStart = -1;
                        }
                    }
                    if (runStart >= 0) {
                        int px0 = cx + (runStart - GRID_RADIUS);
                        int px1 = cx + (maxX + 1 - GRID_RADIUS);
                        graphics.fill(px0, py, px1, py + 1, fgColor);
                    }
                }
            }
        }
    }
}

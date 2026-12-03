package dev.cpuc.modules.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.event.TotemPopEvent;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.Easings;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Replaces or compacts Minecraft's oversized spinning Totem of Undying popup animation
 * with either a sleek Prismatic Precision frosted-glass HUD pulse or a scaled/repositioned animation.
 */
public final class CleanTotemOverlayModule extends Module {
    private final BoolSetting hideCompletely;
    private final BoolSetting glassPulseMode;
    private final NumberSetting scale;
    private final NumberSetting opacity;
    private final NumberSetting yOffset;
    private final NumberSetting pulseDurationMs;

    private volatile long lastTotemPopMs = 0L;
    private volatile ItemStack lastPoppedStack = null;

    public CleanTotemOverlayModule() {
        super(
            "clean_totem_overlay",
            "Clean Totem Overlay",
            "Compacts, hides, or optionally replaces the giant vanilla Totem pop animation.",
            Category.COMBAT,
            true
        );

        this.hideCompletely = boolSetting(
            "hide_completely",
            "Hide Completely",
            "Completely hide the Totem of Undying pop animation.",
            false
        );
        this.glassPulseMode = boolSetting(
            "glass_pulse_mode",
            "Glass HUD Pulse",
            "Replace the spinning 3D totem popup with a frosted-glass HUD pulse badge.",
            false
        );
        this.scale = numberSetting(
            "scale",
            "Scale",
            "Size multiplier for the compact totem overlay or glass pulse badge.",
            0.35, 0.15, 1.0, 0.05, "x"
        );
        this.opacity = numberSetting(
            "opacity",
            "Opacity",
            "Master opacity of the totem overlay (0 hides it completely).",
            0.55, 0.0, 1.0, 0.05, ""
        );
        this.yOffset = numberSetting(
            "y_offset",
            "Y Offset",
            "Vertical offset from screen center (positive moves lower, negative moves higher).",
            0.22, -0.45, 0.45, 0.02, ""
        );
        this.pulseDurationMs = numberSetting(
            "pulse_duration_ms",
            "Pulse Duration",
            "How long the optional glass HUD pulse remains visible after popping a totem.",
            1400.0, 400.0, 2500.0, 100.0, "ms"
        );
    }

    public void bindEvents(EventBus bus) {
        bus.subscribe(TotemPopEvent.class, event -> {
            if (event.isLocalPlayer()) {
                triggerPulse(new ItemStack(Items.TOTEM_OF_UNDYING));
            }
        });
        bus.subscribe(HudExtractEvent.class, this::onHudExtract);
    }

    public void onTotemActivated(ItemStack stack) {
        if (stack != null && stack.is(Items.TOTEM_OF_UNDYING)) {
            triggerPulse(stack.copy());
        }
    }

    public void triggerPulse(ItemStack stack) {
        this.lastPoppedStack = (stack == null || stack.isEmpty()) ? new ItemStack(Items.TOTEM_OF_UNDYING) : stack;
        this.lastTotemPopMs = System.currentTimeMillis();
    }

    public boolean isHideCompletely() {
        return hideCompletely.isEnabled();
    }

    public boolean isGlassPulseMode() {
        return glassPulseMode.isEnabled();
    }

    public float getScale() {
        return scale.getFloat();
    }

    public float getOpacity() {
        return opacity.getFloat();
    }

    public float getYOffset() {
        return yOffset.getFloat();
    }

    public long getPulseDurationMs() {
        return Math.round(pulseDurationMs.getDouble());
    }

    public boolean shouldCancelVanillaAnimation() {
        return isEnabled() && (isHideCompletely() || isGlassPulseMode() || getOpacity() <= 0.01f);
    }

    private void onHudExtract(HudExtractEvent event) {
        CpucClient client = CpucClient.getInstance();
        if (client == null || !isEffectivelyEnabled(client.moduleManager().isCompetitiveSafeMode())) {
            return;
        }
        if (isHideCompletely() || !isGlassPulseMode()) {
            return;
        }
        float alphaSetting = getOpacity();
        if (alphaSetting <= 0.01f) {
            return;
        }
        long popTime = this.lastTotemPopMs;
        if (popTime <= 0L) {
            return;
        }
        long elapsed = System.currentTimeMillis() - popTime;
        long duration = Math.max(250L, getPulseDurationMs());
        if (elapsed < 0L || elapsed >= duration) {
            return;
        }

        float progress = (float) elapsed / (float) duration;
        // Crisp spring-like pop-in over first 14%, smooth cubic fade-out over final 42%
        float enter = progress < 0.14f ? Easings.easeOutBack(progress / 0.14f) : 1.0f;
        float exit = progress > 0.58f ? 1.0f - Easings.easeInOutCubic((progress - 0.58f) / 0.42f) : 1.0f;
        float fade = ColorMath.clamp(Math.min(progress / 0.10f, exit), 0.0f, 1.0f) * alphaSetting;
        if (fade <= 0.01f) {
            return;
        }

        GuiGraphicsExtractor gui = event.graphics();
        Theme theme = client.themeManager().getRenderedTheme();
        GlassStyle baseStyle = client.currentGlassStyle();

        // Compact sleek pill dimensions scaled gently by user scale setting
        float badgeScale = 0.75f + getScale() * 0.65f;
        float animScale = (0.86f + 0.14f * ColorMath.clamp(enter, 0.0f, 1.15f)) * badgeScale;
        float w = 138.0f;
        float h = 28.0f;
        float centerX = event.screenWidth() * 0.5f;
        float centerY = event.screenHeight() * (0.5f + getYOffset());
        float slideY = (1.0f - ColorMath.clamp(enter, 0.0f, 1.0f)) * 8.0f;

        var pose = gui.pose();
        pose.pushMatrix();
        pose.translate(centerX, centerY + slideY);
        pose.scale(animScale, animScale);

        float x = -w * 0.5f;
        float y = -h * 0.5f;
        CornerRadii pill = CornerRadii.uniform(9.0f);

        GlassStyle fadedStyle = new GlassStyle(
            baseStyle.accentPrimary(),
            baseStyle.accentSecondary(),
            baseStyle.accentTertiary(),
            baseStyle.glassBaseColor(),
            baseStyle.glassOpacity() * fade,
            baseStyle.blurStrength() * fade,
            baseStyle.grainIntensity() * fade,
            9.0f,
            baseStyle.borderOpacity() * fade,
            baseStyle.shadowOpacity() * fade,
            baseStyle.cardShaderIntensity() * fade
        );

        float glowPulse = (1.0f - progress) * fade * 0.85f;
        GlassRenderer.drawGlassPanel(gui, x, y, w, h, pill, fadedStyle, 0.55f * fade, glowPulse);

        // Luminous top accent hairline
        int accentA = ColorMath.withAlphaF(theme.accentPrimary(), 0.90f * fade);
        int accentB = ColorMath.withAlphaF(theme.accentSecondary(), 0.78f * fade);
        GlassRenderer.drawRoundedGradient(gui, x + 8.0f, y + 1.0f, w - 16.0f, 1.5f, CornerRadii.pill(1.5f), accentA, accentB);

        // Totem item icon on left (lazily resolved after MC 26.2 item components are bound)
        ItemStack icon = this.lastPoppedStack;
        if (icon == null || icon.isEmpty()) {
            icon = new ItemStack(Items.TOTEM_OF_UNDYING);
            this.lastPoppedStack = icon;
        }
        gui.item(icon, Math.round(x + 7.0f), Math.round(y + 6.0f));

        // Editorial label + status
        int titleColor = ColorMath.withAlphaF(theme.textPrimary(), fade);
        int kickerColor = ColorMath.withAlphaF(theme.accentPrimary(), 0.92f * fade);
        CpucFonts.drawKicker(gui, "TOTEM POPPED", x + 28.0f, y + 6.5f, kickerColor, 0.68f);
        CpucFonts.drawScaled(gui, CpucFonts.Face.UI_BOLD, "Saved from Lethal", x + 28.0f, y + 14.5f, 0.72f, titleColor, false);

        // Decaying timer bar along bottom edge
        float remaining = 1.0f - progress;
        float barW = (w - 16.0f) * ColorMath.clamp(remaining, 0.0f, 1.0f);
        if (barW > 1.5f) {
            GlassRenderer.drawRoundedGradient(
                gui,
                x + 8.0f,
                y + h - 3.5f,
                barW,
                2.0f,
                CornerRadii.pill(2.0f),
                accentA,
                accentB
            );
        }

        pose.popMatrix();
    }

    public static CleanTotemOverlayModule getActive() {
        CpucClient client = CpucClient.getInstance();
        if (client == null || client.moduleManager() == null) {
            return null;
        }
        return client.moduleManager().getByClass(CleanTotemOverlayModule.class).orElse(null);
    }
}

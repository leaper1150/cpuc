package dev.cpuc.modules.animations;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.chat.GuiMessage;

/**
 * Smooth critically-damped spring slide-in & fade animation for incoming chat messages
 * paired with frosted liquid-glass rounded styling for item tooltips.
 */
public final class SmoothChatTooltipModule extends Module {
    public static final String ID = "smooth_chat_tooltip";

    private static final int MAX_TRACKED_MESSAGES = 128;

    private final BoolSetting smoothChat;
    private final NumberSetting chatSlideDistance;
    private final NumberSetting chatDurationMs;
    private final BoolSetting glassTooltips;
    private final BoolSetting tooltipAccentBorder;
    private final NumberSetting tooltipCornerRadius;

    private final Map<GuiMessage, Long> arrivalNanos = new IdentityHashMap<>();

    public SmoothChatTooltipModule() {
        super(
            ID,
            "Smooth Chat & Tooltips",
            "Spring slide-in and fade animations for incoming chat messages plus frosted liquid-glass rounded item tooltips.",
            Category.ANIMATIONS,
            true
        );

        this.smoothChat = boolSetting("smooth_chat", "Smooth Chat Slide", "Animate incoming chat lines with a crisp spring slide-in and fade.", true);
        this.chatSlideDistance = numberSetting("chat_slide_distance", "Slide Distance", "Horizontal distance new chat messages slide from.", 24.0, 4.0, 64.0, 2.0, "px");
        this.chatDurationMs = numberSetting("chat_duration_ms", "Slide Duration", "Approximate settle duration for incoming chat animations.", 260.0, 80.0, 600.0, 20.0, "ms");
        this.glassTooltips = boolSetting("glass_tooltips", "Glass Tooltips", "Replace vanilla blocky tooltips with frosted optical-glass cards.", true);
        this.tooltipAccentBorder = boolSetting("tooltip_accent_border", "Tooltip Accent Highlight", "Add a subtle top luminous accent shimmer to glass tooltips.", true);
        this.tooltipCornerRadius = numberSetting("tooltip_corner_radius", "Tooltip Radius", "Corner rounding radius for frosted tooltips.", 7.0, 4.0, 14.0, 0.5, "px");
    }

    public boolean isSmoothChatActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null
            && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode())
            && smoothChat.get();
    }

    public boolean isGlassTooltipsActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null
            && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode())
            && glassTooltips.get();
    }

    public void recordMessageArrival(GuiMessage message) {
        if (message == null) {
            return;
        }
        long now = System.nanoTime();
        if (arrivalNanos.size() >= MAX_TRACKED_MESSAGES) {
            pruneExpired(now);
        }
        arrivalNanos.put(message, now);
    }

    public void clearTrackedMessages() {
        arrivalNanos.clear();
    }

    /**
     * Evaluates an analytical critically-damped spring progress in {@code [0, 1]} for a chat message.
     * Returns {@code 1.0f} once settled or for untracked historical messages.
     */
    public float getMessageProgress(GuiMessage message) {
        if (message == null || !isSmoothChatActive()) {
            return 1.0f;
        }
        Long start = arrivalNanos.get(message);
        if (start == null) {
            return 1.0f;
        }
        double elapsedSec = (System.nanoTime() - start) / 1_000_000_000.0;
        double durationSec = Math.max(0.06, chatDurationMs.getDouble() / 1000.0);
        if (elapsedSec <= 0.0) {
            return 0.0f;
        }
        if (elapsedSec >= durationSec * 1.45) {
            arrivalNanos.remove(message);
            return 1.0f;
        }
        // Critically damped spring step response: 1 - e^(-w*t) * (1 + w*t)
        // Choosing w = 6.2 / durationSec reaches ~98.5% at t = durationSec cleanly without overshoot jitter.
        double omega = 6.2 / durationSec;
        double wt = omega * elapsedSec;
        double progress = 1.0 - Math.exp(-wt) * (1.0 + wt);
        return (float) Math.max(0.0, Math.min(1.0, progress));
    }

    public float computeSlideOffsetX(GuiMessage message) {
        float progress = getMessageProgress(message);
        if (progress >= 0.999f) {
            return 0.0f;
        }
        return -(1.0f - progress) * chatSlideDistance.getFloat();
    }

    public float computeFadeMultiplier(GuiMessage message) {
        float progress = getMessageProgress(message);
        if (progress >= 0.999f) {
            return 1.0f;
        }
        return Math.min(1.0f, progress * 1.18f);
    }

    public void renderGlassTooltipBackground(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        Theme theme = cpuc.themeManager().getRenderedTheme();
        GlassStyle style = CpucClient.toGlassStyle(theme);
        float radius = tooltipCornerRadius.getFloat();
        boolean accent = tooltipAccentBorder.get();

        float pad = 5.0f;
        float bx = x - pad;
        float by = y - pad;
        float bw = width + pad * 2.0f;
        float bh = height + pad * 2.0f;

        GlassRenderer.drawGlassPanel(
            graphics,
            bx,
            by,
            bw,
            bh,
            CornerRadii.uniform(radius),
            style,
            0.74f,
            accent ? 0.30f : 0.0f
        );

        if (accent && bw > radius * 2.0f + 4.0f) {
            float lineW = Math.max(8.0f, bw - radius * 2.0f);
            GlassRenderer.drawRoundedGradient(
                graphics,
                bx + radius,
                by + 0.6f,
                lineW,
                1.2f,
                CornerRadii.pill(1.2f),
                GlassRenderer.withAlpha(theme.accentPrimary(), 0.78f),
                GlassRenderer.withAlpha(theme.accentSecondary(), 0.65f)
            );
        }
    }

    private void pruneExpired(long nowNanos) {
        long maxAgeNanos = (long) (Math.max(0.2, chatDurationMs.getDouble() / 1000.0) * 2.0 * 1_000_000_000.0);
        Iterator<Map.Entry<GuiMessage, Long>> it = arrivalNanos.entrySet().iterator();
        while (it.hasNext()) {
            if (nowNanos - it.next().getValue() > maxAgeNanos) {
                it.remove();
            }
        }
    }

    public BoolSetting smoothChat() {
        return smoothChat;
    }

    public NumberSetting chatSlideDistance() {
        return chatSlideDistance;
    }

    public NumberSetting chatDurationMs() {
        return chatDurationMs;
    }

    public BoolSetting glassTooltips() {
        return glassTooltips;
    }

    public BoolSetting tooltipAccentBorder() {
        return tooltipAccentBorder;
    }

    public NumberSetting tooltipCornerRadius() {
        return tooltipCornerRadius;
    }
}

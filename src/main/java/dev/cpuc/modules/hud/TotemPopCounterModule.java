package dev.cpuc.modules.hud;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.TotemPopEvent;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.UUID;

/**
 * Live Totem of Undying Pop Counter with crystal-flash optical-glass toast banners
 * and optional formatted client-only chat notifications.
 */
public final class TotemPopCounterModule extends HudModule {
    private static final float BANNER_WIDTH = 196.0f;
    private static final float BANNER_HEIGHT = 32.0f;
    private static final float BANNER_GAP = 5.0f;

    private final BoolSetting showBannerToast;
    private final BoolSetting chatAlert;
    private final BoolSetting trackSelf;
    private final BoolSetting resetOnDeath;
    private final NumberSetting toastDuration;
    private final NumberSetting maxToasts;

    private final SpringFloat flashSweepSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);
    private final SpringFloat presenceSpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);

    private boolean wasInWorld = false;
    private boolean bound = false;
    private ItemStack totemIconCache;

    public TotemPopCounterModule() {
        super(
            "totem_pop_counter",
            "Totem Pop Counter",
            "Clean minimal chat counter and optional HUD toast banner when nearby players pop totems.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.0f,
            -10.0f, 50.0f,
            0.80f,
            BANNER_WIDTH, BANNER_HEIGHT
        );

        this.showBannerToast = boolSetting("show_banner_toast", "Banner Toast", "Show floating HUD toast banners when players pop totems.", false);
        this.chatAlert = boolSetting("chat_alert", "Chat Alert", "Print a minimal client-only chat line when a player pops a totem.", true);
        this.trackSelf = boolSetting("track_self", "Track Self", "Include your own totem pops in toasts and chat alerts.", false);
        this.resetOnDeath = boolSetting("reset_on_death", "Reset On Death", "Automatically clear a player's pop count when they die.", true);
        this.toastDuration = numberSetting("toast_duration", "Toast Duration", "How long optional pop toast banners stay visible.", 3.5, 1.5, 8.0, 0.5, "s");
        this.maxToasts = numberSetting("max_toasts", "Max Banners", "Maximum stacked pop toast banners shown simultaneously.", 3.0, 1.0, 5.0, 1.0, "");
    }

    public void bind(EventBus bus) {
        if (bound || bus == null) {
            return;
        }
        bound = true;
        bus.subscribe(TotemPopEvent.class, this::onTotemPop);
        bus.subscribe(ClientTickEvent.class, this::onClientTick);
    }

    private void onTotemPop(TotemPopEvent event) {
        CpucClient client = CpucClient.getInstance();
        boolean safeMode = client != null && client.moduleManager().isCompetitiveSafeMode();
        if (!isEffectivelyEnabled(safeMode)) {
            return;
        }
        if (event.isLocalPlayer() && !trackSelf.isEnabled()) {
            return;
        }

        // Trigger crystal-flash sweep animation
        flashSweepSpring.snapTo(1.0f);
        flashSweepSpring.setTarget(0.0f);

        int pops = CombatStateTracker.getInstance().getPops(event.entityUuid());
        if (chatAlert.isEnabled()) {
            sendClientChat(buildPopChatMessage(event.entityName(), pops));
        }
    }

    private void onClientTick(ClientTickEvent event) {
        if (!event.inWorld()) {
            if (wasInWorld) {
                CombatStateTracker.getInstance().resetAll();
                wasInWorld = false;
            }
            return;
        }
        wasInWorld = true;

        if (!resetOnDeath.isEnabled()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }

        CombatStateTracker tracker = CombatStateTracker.getInstance();
        UUID localId = mc.player != null ? mc.player.getUUID() : null;
        for (AbstractClientPlayer player : mc.level.players()) {
            UUID uuid = player.getUUID();
            int pops = tracker.getPops(uuid);
            if (pops > 0 && (player.isDeadOrDying() || player.getHealth() <= 0.0f)) {
                tracker.onPlayerDeath(uuid);
                if (uuid.equals(localId) && !trackSelf.isEnabled()) {
                    continue;
                }
                CpucClient client = CpucClient.getInstance();
                boolean safeMode = client != null && client.moduleManager().isCompetitiveSafeMode();
                if (isEffectivelyEnabled(safeMode) && chatAlert.isEnabled()) {
                    sendClientChat(buildDeathChatMessage(player.getName().getString(), pops));
                }
            }
        }
    }

    private static Component buildPopChatMessage(String playerName, int pops) {
        MutableComponent prefix = Component.literal("CPUC ")
            .withStyle(ChatFormatting.AQUA);
        MutableComponent sep = Component.literal("» ")
            .withStyle(ChatFormatting.DARK_GRAY);
        MutableComponent name = Component.literal(playerName)
            .withStyle(ChatFormatting.WHITE);
        MutableComponent verb = Component.literal(" popped ")
            .withStyle(ChatFormatting.GRAY);
        MutableComponent count = Component.literal(Integer.toString(pops))
            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
        return prefix.append(sep).append(name).append(verb).append(count);
    }

    private static Component buildDeathChatMessage(String playerName, int pops) {
        MutableComponent prefix = Component.literal("CPUC ")
            .withStyle(ChatFormatting.AQUA);
        MutableComponent sep = Component.literal("» ")
            .withStyle(ChatFormatting.DARK_GRAY);
        MutableComponent name = Component.literal(playerName)
            .withStyle(ChatFormatting.WHITE);
        MutableComponent msg = Component.literal(" died (")
            .withStyle(ChatFormatting.GRAY);
        MutableComponent count = Component.literal(Integer.toString(pops))
            .withStyle(ChatFormatting.RED, ChatFormatting.BOLD);
        MutableComponent close = Component.literal(")")
            .withStyle(ChatFormatting.GRAY);
        return prefix.append(sep).append(name).append(msg).append(count).append(close);
    }

    private static void sendClientChat(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gui != null && mc.gui.hud != null && mc.gui.hud.getChat() != null) {
            mc.gui.hud.getChat().addClientSystemMessage(message);
        }
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        if (!previewMode && !showBannerToast.isEnabled()) {
            presenceSpring.setTarget(0.0f);
            HudRenderSupport.updateSize(this, BANNER_WIDTH, BANNER_HEIGHT);
            return;
        }
        float dt = HudRenderSupport.frameDelta();
        long durationMs = Math.round(toastDuration.getDouble() * 1000.0);
        int limit = Math.max(1, maxToasts.getInt());

        List<CombatStateTracker.PopToast> toasts;
        if (previewMode) {
            long now = CombatStateTracker.getInstance().nowMs();
            toasts = List.of(
                new CombatStateTracker.PopToast(new UUID(0L, 1L), "VortexCPvP", 3, now - 450L)
            );
        } else {
            toasts = CombatStateTracker.getInstance().getActiveToasts(durationMs);
            if (!trackSelf.isEnabled()) {
                Minecraft mc = Minecraft.getInstance();
                UUID localId = (mc != null && mc.player != null) ? mc.player.getUUID() : null;
                if (localId != null) {
                    toasts = toasts.stream().filter(t -> !t.playerUuid().equals(localId)).toList();
                }
            }
        }

        int visibleCount = Math.min(limit, toasts.size());
        presenceSpring.setTarget(visibleCount > 0 ? 1.0f : 0.0f);
        float presence = ColorMath.clamp(presenceSpring.update(dt), 0.0f, 1.0f);
        float flash = ColorMath.clamp(flashSweepSpring.update(dt), 0.0f, 1.0f);

        float totalHeight = Math.max(BANNER_HEIGHT, visibleCount * BANNER_HEIGHT + Math.max(0, visibleCount - 1) * BANNER_GAP);
        HudRenderSupport.updateSize(this, BANNER_WIDTH, totalHeight);

        if (visibleCount == 0 || presence <= 0.02f) {
            return;
        }

        Theme theme = HudRenderSupport.theme();
        GlassStyle style = HudRenderSupport.glassStyle();
        long now = CombatStateTracker.getInstance().nowMs();
        float elapsed = HudRenderSupport.elapsedSeconds();

        HudRenderSupport.beginTransform(graphics, this);
        try {
            for (int i = 0; i < visibleCount; i++) {
                CombatStateTracker.PopToast toast = toasts.get(i);
                float ageFrac = previewMode
                    ? 0.15f
                    : ColorMath.clamp((float) (now - toast.timestampMs()) / Math.max(1.0f, (float) durationMs), 0.0f, 1.0f);
                float fadeOut = ageFrac > 0.80f ? ColorMath.clamp(1.0f - (ageFrac - 0.80f) / 0.20f, 0.0f, 1.0f) : 1.0f;
                float alpha = previewMode ? 1.0f : (presence * fadeOut);
                if (alpha <= 0.02f) {
                    continue;
                }

                float slideY = (1.0f - presence) * -6.0f + i * (BANNER_HEIGHT + BANNER_GAP);
                float bannerFlash = previewMode
                    ? (0.28f + 0.18f * (float) Math.sin(elapsed * 3.8f))
                    : (i == 0 ? Math.max(flash, ageFrac < 0.16f ? (1.0f - ageFrac / 0.16f) : 0.0f) : 0.0f);

                CornerRadii radii = (i == 0 && visibleCount == 1)
                    ? HudRenderSupport.cornerRadii(this)
                    : CornerRadii.uniform(style.cornerRadius());

                GlassRenderer.drawGlassPanel(
                    graphics,
                    0.0f,
                    slideY,
                    BANNER_WIDTH,
                    BANNER_HEIGHT,
                    radii,
                    style.withGlassOpacity(style.glassOpacity() * alpha),
                    0.55f,
                    0.35f + bannerFlash * 0.65f
                );

                // Crystal-flash rim + sweeping shimmer bar
                int flashAccent = ColorMath.lerpArgb(theme.accentPrimary(), HudRenderSupport.COLOR_GOLD, 0.55f);
                if (bannerFlash > 0.02f) {
                    GlassRenderer.drawRoundedRect(
                        graphics,
                        0.0f,
                        slideY,
                        BANNER_WIDTH,
                        BANNER_HEIGHT,
                        radii,
                        ColorMath.withAlphaF(flashAccent, bannerFlash * 0.14f * alpha),
                        ColorMath.withAlphaF(flashAccent, bannerFlash * 0.85f * alpha),
                        1.15f
                    );
                }

                // Left accent diamond bar
                GlassRenderer.drawRoundedGradient(
                    graphics,
                    3.0f,
                    slideY + 5.0f,
                    2.5f,
                    BANNER_HEIGHT - 10.0f,
                    CornerRadii.pill(2.5f),
                    ColorMath.withAlphaF(HudRenderSupport.COLOR_GOLD, alpha),
                    ColorMath.withAlphaF(theme.accentPrimary(), alpha),
                    true
                );

                // Totem icon (or sleek micro-badge when previewing on Title Screen before components bind)
                HudRenderSupport.drawItemOrBadge(
                    graphics,
                    totemIcon(),
                    9,
                    Math.round(slideY + 8.0f),
                    "T",
                    HudRenderSupport.COLOR_GOLD
                );

                // Player name + "popped X totems"
                int textPrimary = ColorMath.withAlphaF(theme.textPrimary(), alpha);
                int textMuted = ColorMath.withAlphaF(theme.textSecondary(), alpha);
                String name = HudRenderSupport.truncate(toast.playerName(), 13);
                CpucFonts.drawUiBold(graphics, name, 29, Math.round(slideY + 6.0f), textPrimary);
                CpucFonts.drawUi(
                    graphics,
                    "popped " + toast.popCount() + (toast.popCount() == 1 ? " totem" : " totems"),
                    29,
                    Math.round(slideY + 17.0f),
                    textMuted
                );

                // Right mono count pill badge
                String badge = toast.popCount() + (toast.popCount() == 1 ? " POP" : " POPS");
                float badgeW = Math.max(38.0f, CpucFonts.width(CpucFonts.Face.MONO, badge) + 10.0f);
                float badgeH = 16.0f;
                float badgeX = BANNER_WIDTH - badgeW - 7.0f;
                float badgeY = slideY + (BANNER_HEIGHT - badgeH) * 0.5f;
                int badgeTint = toast.popCount() >= 3 ? HudRenderSupport.COLOR_CRIMSON : HudRenderSupport.COLOR_GOLD;
                GlassRenderer.drawRoundedRect(
                    graphics,
                    badgeX,
                    badgeY,
                    badgeW,
                    badgeH,
                    CornerRadii.pill(badgeH),
                    ColorMath.withAlphaF(badgeTint, 0.22f * alpha),
                    ColorMath.withAlphaF(badgeTint, 0.72f * alpha),
                    0.85f
                );
                CpucFonts.drawMono(
                    graphics,
                    badge,
                    Math.round(badgeX + (badgeW - CpucFonts.width(CpucFonts.Face.MONO, badge)) * 0.5f),
                    Math.round(badgeY + 4.0f),
                    ColorMath.withAlphaF(0xFFFDF4E3, alpha)
                );

                // Bottom micro decay bar
                float remain = 1.0f - ageFrac;
                GlassRenderer.drawProgressBar(
                    graphics,
                    9.0f,
                    slideY + BANNER_HEIGHT - 2.6f,
                    BANNER_WIDTH - 18.0f,
                    1.8f,
                    remain,
                    ColorMath.withAlphaF(HudRenderSupport.COLOR_GOLD, alpha * 0.85f),
                    ColorMath.withAlphaF(theme.accentPrimary(), alpha * 0.85f),
                    ColorMath.withAlphaF(0xFF0A0F1A, alpha * 0.45f)
                );
            }
        } finally {
            HudRenderSupport.endTransform(graphics);
        }
    }

    private ItemStack totemIcon() {
        if (totemIconCache != null) {
            return totemIconCache;
        }
        if (!HudRenderSupport.areItemComponentsBound(Items.TOTEM_OF_UNDYING)) {
            return ItemStack.EMPTY;
        }
        totemIconCache = HudRenderSupport.safeItemStack(Items.TOTEM_OF_UNDYING);
        return totemIconCache;
    }

    public BoolSetting showBannerToastSetting() {
        return showBannerToast;
    }

    public BoolSetting chatAlertSetting() {
        return chatAlert;
    }

    public BoolSetting trackSelfSetting() {
        return trackSelf;
    }

    public BoolSetting resetOnDeathSetting() {
        return resetOnDeath;
    }

    public NumberSetting toastDurationSetting() {
        return toastDuration;
    }

    public NumberSetting maxToastsSetting() {
        return maxToasts;
    }
}

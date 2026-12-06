package dev.cpuc.modules.hud;

import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix3x2fStack;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Prismatic Target HUD card that springs into view when attacking an opponent.
 * Displays player skin head, name, smooth spring health + absorption bars,
 * worn armor icons, tabular distance &amp; ping, and live Totem Pop pill badge.
 */
public final class TargetHudModule extends HudModule {
    private static final float CARD_WIDTH = 194.0f;
    private static final float CARD_HEIGHT = 64.0f;
    private static final String[] ARMOR_CODES = {"H", "Ch", "L", "B"};

    private record TargetSnapshot(
        String name,
        float health,
        float maxHealth,
        float absorption,
        float distanceMeters,
        int pingMs,
        int totemPops,
        PlayerSkin skin,
        List<ItemStack> armor
    ) {
    }

    private final BoolSetting showArmor;
    private final BoolSetting showDistance;
    private final BoolSetting showPing;
    private final BoolSetting showTotemPops;

    private final SpringFloat visibilitySpring = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private final SpringFloat healthSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 1.0f);
    private final SpringFloat absorptionSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    private TargetSnapshot lastRenderedTarget;
    private List<ItemStack> previewArmorCache;

    public TargetHudModule() {
        super(
            "target_hud",
            "Target HUD",
            "Animated opponent combat card with skin avatar, spring health/absorption bar, armor, distance, ping, and totem pops.",
            Category.HUD,
            true,
            false,
            "",
            KeybindSetting.UNBOUND,
            BindMode.TOGGLE,
            0.5f, 0.5f,
            0.0f, -8.0f,
            0.82f,
            CARD_WIDTH, CARD_HEIGHT
        );

        this.showArmor = boolSetting("show_armor", "Show Armor", "Display target's worn armor pieces.", true);
        this.showDistance = boolSetting("show_distance", "Show Distance", "Display distance to target in meters.", true);
        this.showPing = boolSetting("show_ping", "Show Ping", "Display target latency in milliseconds.", true);
        this.showTotemPops = boolSetting("show_totem_pops", "Show Totem Pops", "Display live totem pop pill badge.", true);
    }

    @Override
    public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
        HudRenderSupport.updateSize(this, CARD_WIDTH, CARD_HEIGHT);

        float dt = HudRenderSupport.frameDelta();
        TargetSnapshot liveTarget = previewMode ? buildPreviewTarget() : resolveLiveTarget();

        if (liveTarget != null) {
            lastRenderedTarget = liveTarget;
        }

        float targetFade = previewMode ? 1.0f : (liveTarget != null ? CombatStateTracker.getInstance().getTargetFadeFactor() : 0.0f);
        visibilitySpring.setTarget(targetFade);
        float vis = ColorMath.clamp(visibilitySpring.update(dt), 0.0f, 1.0f);

        if (vis <= 0.02f || lastRenderedTarget == null) {
            return;
        }

        TargetSnapshot target = liveTarget != null ? liveTarget : lastRenderedTarget;

        float hpRatio = ColorMath.clamp(target.health() / Math.max(1.0f, target.maxHealth()), 0.0f, 1.0f);
        float absRatio = ColorMath.clamp(target.absorption() / Math.max(1.0f, target.maxHealth()), 0.0f, 1.0f);
        healthSpring.setTarget(hpRatio);
        absorptionSpring.setTarget(absRatio);
        float smoothHp = ColorMath.clamp(healthSpring.update(dt), 0.0f, 1.0f);
        float smoothAbs = ColorMath.clamp(absorptionSpring.update(dt), 0.0f, 1.0f);

        Theme theme = HudRenderSupport.theme();
        GlassStyle style = HudRenderSupport.glassStyle();

        HudRenderSupport.beginTransform(graphics, this);
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        try {
            // Spring slide + subtle scale-in around card center
            float animScale = ColorMath.lerp(0.90f, 1.0f, vis);
            float slideX = (1.0f - vis) * 10.0f;
            pose.translate(CARD_WIDTH * 0.5f + slideX, CARD_HEIGHT * 0.5f);
            pose.scale(animScale, animScale);
            pose.translate(-CARD_WIDTH * 0.5f, -CARD_HEIGHT * 0.5f);

            GlassRenderer.drawGlassPanel(
                graphics,
                0.0f,
                0.0f,
                CARD_WIDTH,
                CARD_HEIGHT,
                HudRenderSupport.cornerRadii(this),
                style.withGlassOpacity(style.glassOpacity() * vis),
                0.55f,
                0.28f * vis
            );

            // Opponent skin head frame (28x28)
            float headBoxX = 8.0f;
            float headBoxY = 8.0f;
            float headBoxSize = 28.0f;
            GlassRenderer.drawRoundedRect(
                graphics,
                headBoxX,
                headBoxY,
                headBoxSize,
                headBoxSize,
                CornerRadii.uniform(6.0f),
                ColorMath.withAlphaF(0xFF0A0F1A, 0.72f * vis),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.50f * vis),
                0.9f
            );
            if (target.skin() != null) {
                PlayerFaceExtractor.extractRenderState(
                    graphics,
                    target.skin(),
                    Math.round(headBoxX + 2.0f),
                    Math.round(headBoxY + 2.0f),
                    24
                );
            } else {
                GlassRenderer.drawCpucMonogram(graphics, headBoxX + headBoxSize * 0.5f, headBoxY + headBoxSize * 0.5f, 18.0f, style);
            }

            // Header row: Target Name + Totem Pop pill badge
            float contentX = 42.0f;
            float contentRight = CARD_WIDTH - 8.0f;
            int primaryText = ColorMath.withAlphaF(theme.textPrimary(), vis);
            int secondaryText = ColorMath.withAlphaF(theme.textSecondary(), vis);

            String displayName = HudRenderSupport.truncate(target.name(), 12);
            CpucFonts.drawUiBold(graphics, displayName, Math.round(contentX), 8, primaryText);

            if (showTotemPops.isEnabled() && target.totemPops() > 0) {
                String popText = target.totemPops() + (target.totemPops() == 1 ? " POP" : " POPS");
                float pillW = Math.max(36.0f, CpucFonts.scaledWidth(CpucFonts.Face.MONO, popText, 0.78f) + 10.0f);
                float pillH = 13.0f;
                float pillX = contentRight - pillW;
                float pillY = 7.0f;
                int pillCol = target.totemPops() >= 3 ? HudRenderSupport.COLOR_CRIMSON : HudRenderSupport.COLOR_GOLD;
                GlassRenderer.drawRoundedRect(
                    graphics,
                    pillX,
                    pillY,
                    pillW,
                    pillH,
                    CornerRadii.pill(pillH),
                    ColorMath.withAlphaF(pillCol, 0.24f * vis),
                    ColorMath.withAlphaF(pillCol, 0.78f * vis),
                    0.85f
                );
                CpucFonts.drawScaled(
                    graphics,
                    CpucFonts.Face.MONO,
                    popText,
                    pillX + (pillW - CpucFonts.scaledWidth(CpucFonts.Face.MONO, popText, 0.78f)) * 0.5f,
                    pillY + 3.2f,
                    0.78f,
                    ColorMath.withAlphaF(0xFFFDF4E3, vis),
                    false
                );
            }

            // Telemetry row: HP number + distance + ping (tabular mono)
            String hpStr = String.format(Locale.ROOT, "%.1f HP", target.health());
            if (target.absorption() > 0.05f) {
                hpStr += String.format(Locale.ROOT, " +%.0f", target.absorption());
            }
            CpucFonts.drawScaled(graphics, CpucFonts.Face.MONO, hpStr, contentX, 20.0f, 0.80f, secondaryText, false);

            StringBuilder meta = new StringBuilder();
            if (showDistance.isEnabled()) {
                meta.append(String.format(Locale.ROOT, "%.1fm", target.distanceMeters()));
            }
            if (showPing.isEnabled() && target.pingMs() >= 0) {
                if (!meta.isEmpty()) {
                    meta.append(" · ");
                }
                meta.append(target.pingMs()).append("ms");
            }
            if (!meta.isEmpty()) {
                String metaStr = meta.toString();
                float metaW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, metaStr, 0.76f);
                CpucFonts.drawScaled(
                    graphics,
                    CpucFonts.Face.MONO,
                    metaStr,
                    contentRight - metaW,
                    20.2f,
                    0.76f,
                    ColorMath.withAlphaF(theme.accentPrimary(), 0.92f * vis),
                    false
                );
            }

            // Smooth spring health + golden absorption bar
            float barX = contentX;
            float barY = 31.0f;
            float barW = contentRight - contentX;
            float barH = 5.5f;
            int hpStart = smoothHp < 0.30f ? HudRenderSupport.COLOR_CRIMSON : theme.accentPrimary();
            int hpEnd = smoothHp < 0.30f ? HudRenderSupport.COLOR_AMBER : theme.accentSecondary();

            GlassRenderer.drawProgressBar(
                graphics,
                barX,
                barY,
                barW,
                barH,
                smoothHp,
                ColorMath.withAlphaF(hpStart, vis),
                ColorMath.withAlphaF(hpEnd, vis),
                ColorMath.withAlphaF(HudRenderSupport.COLOR_TRACK_BG, vis)
            );

            // Overlay golden absorption ribbon along bottom edge of health bar
            if (smoothAbs > 0.01f) {
                float absW = Math.max(4.0f, barW * smoothAbs);
                GlassRenderer.drawRoundedGradient(
                    graphics,
                    barX,
                    barY + barH + 1.5f,
                    Math.min(barW, absW),
                    2.2f,
                    CornerRadii.pill(2.2f),
                    ColorMath.withAlphaF(HudRenderSupport.COLOR_GOLD, vis),
                    ColorMath.withAlphaF(0xFFFDE68A, vis)
                );
            }

            // Bottom row: Worn armor icons
            if (showArmor.isEnabled() && !target.armor().isEmpty()) {
                float ax = 8.0f;
                float ay = 42.0f;
                CpucFonts.drawKicker(graphics, "GEAR", ax, ay + 6.0f, ColorMath.withAlphaF(theme.textMuted(), vis), 0.72f);
                float iconStartX = 42.0f;
                for (int i = 0; i < target.armor().size(); i++) {
                    ItemStack stack = target.armor().get(i);
                    float ix = iconStartX + i * 22.0f;
                    GlassRenderer.drawRoundedRect(
                        graphics,
                        ix,
                        ay,
                        18.0f,
                        17.0f,
                        CornerRadii.uniform(4.5f),
                        ColorMath.withAlphaF(0xFFFFFFFF, 0.05f * vis),
                        ColorMath.withAlphaF(0xFFFFFFFF, 0.10f * vis),
                        0.7f
                    );
                    if (!stack.isEmpty() || previewMode) {
                        String code = i < ARMOR_CODES.length ? ARMOR_CODES[i] : "G";
                        HudRenderSupport.drawItemOrBadge(
                            graphics,
                            stack,
                            Math.round(ix + 1.0f),
                            Math.round(ay + 0.5f),
                            code,
                            theme.accentPrimary()
                        );
                    }
                }
            }
        } finally {
            pose.popMatrix();
            HudRenderSupport.endTransform(graphics);
        }
    }

    private TargetSnapshot resolveLiveTarget() {
        Optional<CombatStateTracker.TargetRecord> opt = CombatStateTracker.getInstance().getActiveTarget();
        if (opt.isEmpty()) {
            return null;
        }
        CombatStateTracker.TargetRecord rec = opt.get();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            return null;
        }

        AbstractClientPlayer match = null;
        for (AbstractClientPlayer candidate : mc.level.players()) {
            if (candidate.getUUID().equals(rec.playerUuid()) || candidate.getId() == rec.entityId()) {
                match = candidate;
                break;
            }
        }
        if (match == null || !match.isAlive()) {
            return null;
        }

        UUID uuid = match.getUUID();
        int ping = -1;
        ClientPacketListener conn = mc.getConnection();
        if (conn != null) {
            PlayerInfo info = conn.getPlayerInfo(uuid);
            if (info != null) {
                ping = Math.max(0, info.getLatency());
            }
        }

        List<ItemStack> armor = List.of(
            match.getItemBySlot(EquipmentSlot.HEAD),
            match.getItemBySlot(EquipmentSlot.CHEST),
            match.getItemBySlot(EquipmentSlot.LEGS),
            match.getItemBySlot(EquipmentSlot.FEET)
        );

        return new TargetSnapshot(
            match.getName().getString(),
            Math.max(0.0f, match.getHealth()),
            Math.max(1.0f, match.getMaxHealth()),
            Math.max(0.0f, match.getAbsorptionAmount()),
            mc.player.distanceTo(match),
            ping,
            CombatStateTracker.getInstance().getPops(uuid),
            match.getSkin(),
            armor
        );
    }

    private TargetSnapshot buildPreviewTarget() {
        Minecraft mc = Minecraft.getInstance();
        PlayerSkin skin = (mc != null && mc.player != null) ? mc.player.getSkin() : null;
        return new TargetSnapshot(
            "VortexCPvP",
            14.5f,
            20.0f,
            4.0f,
            3.4f,
            28,
            3,
            skin,
            previewArmor()
        );
    }

    private List<ItemStack> previewArmor() {
        if (previewArmorCache != null) {
            return previewArmorCache;
        }
        boolean bound = HudRenderSupport.areItemComponentsBound(Items.NETHERITE_HELMET)
            && HudRenderSupport.areItemComponentsBound(Items.NETHERITE_CHESTPLATE)
            && HudRenderSupport.areItemComponentsBound(Items.NETHERITE_LEGGINGS)
            && HudRenderSupport.areItemComponentsBound(Items.NETHERITE_BOOTS);
        if (!bound) {
            return List.of(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
        }
        previewArmorCache = List.of(
            HudRenderSupport.safeItemStack(Items.NETHERITE_HELMET),
            HudRenderSupport.safeItemStack(Items.NETHERITE_CHESTPLATE),
            HudRenderSupport.safeItemStack(Items.NETHERITE_LEGGINGS),
            HudRenderSupport.safeItemStack(Items.NETHERITE_BOOTS)
        );
        return previewArmorCache;
    }

    public BoolSetting showArmorSetting() {
        return showArmor;
    }

    public BoolSetting showDistanceSetting() {
        return showDistance;
    }

    public BoolSetting showPingSetting() {
        return showPing;
    }

    public BoolSetting showTotemPopsSetting() {
        return showTotemPops;
    }
}

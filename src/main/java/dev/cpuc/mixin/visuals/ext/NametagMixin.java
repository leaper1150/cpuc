package dev.cpuc.mixin.visuals.ext;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.modules.hud.CombatStateTracker;
import dev.cpuc.modules.visuals.ext.EnhancedNametagsModule;
import dev.cpuc.modules.visuals.ext.TierTaggerModule;
import dev.cpuc.modules.visuals.ext.TierTaggerService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Player nametag enhancer &amp; TierTagger decorator for Minecraft 26.2 ({@link AvatarRenderer}).
 * <ul>
 *   <li>When only {@link TierTaggerModule} is active, prepends a crisp colored {@code [HT3] } prefix
 *       directly onto {@code state.nameTag}.</li>
 *   <li>When {@link EnhancedNametagsModule} is active, renders a frosted-glass rounded pill with
 *       TierTagger badge, player name, hearts HP (with obfuscated-health guard), live totem pops,
 *       and ping ms using standard {@link SubmitNodeCollector} primitives (Sodium/Iris safe).</li>
 * </ul>
 */
@Mixin(AvatarRenderer.class)
public abstract class NametagMixin {

    @Unique
    private final WeakHashMap<AvatarRenderState, NametagSnapshot> cpuc$snapshots = new WeakHashMap<>();

    @Unique
    private record NametagSnapshot(
        UUID uuid,
        Component baseNameTag,
        TierTaggerService.TierBadge tierBadge,
        int pingMs,
        int totemPops,
        float health,
        float maxHealth,
        float absorption,
        boolean healthReliable
    ) {
    }

    @Unique
    private record PillSegment(
        Component text,
        int textColorArgb,
        int pillBgArgb,
        int widthPx,
        boolean boxed
    ) {
    }

    @Inject(
        method = "shouldShowName(Lnet/minecraft/world/entity/Avatar;D)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$allowSelfNametag(Avatar entity, double distanceSq, CallbackInfoReturnable<Boolean> cir) {
        if (CpucClient.getInstance() == null || entity == null) {
            return;
        }
        EnhancedNametagsModule enhanced = EnhancedNametagsModule.getActive();
        if (enhanced == null || !enhanced.isShowSelf()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && entity == mc.player && !entity.isInvisible() && mc.gui != null && mc.gui.hud != null && !mc.gui.hud.isHidden()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(
        method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
        at = @At("TAIL")
    )
    private void cpuc$extractNametagTelemetry(
        Avatar entity,
        AvatarRenderState state,
        float partialTick,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || entity == null || state == null) {
            return;
        }
        if (!(entity instanceof Player player)) {
            cpuc$snapshots.remove(state);
            return;
        }

        EnhancedNametagsModule enhanced = EnhancedNametagsModule.getActive();
        TierTaggerModule tierModule = TierTaggerModule.getActive();

        if (enhanced == null && tierModule == null) {
            cpuc$snapshots.remove(state);
            return;
        }

        UUID uuid = player.getUUID();
        TierTaggerService.TierBadge badge = (tierModule != null)
            ? tierModule.getBadgeFor(uuid).orElse(null)
            : null;

        if (enhanced == null) {
            // TierTagger-only mode: cleanly decorate the vanilla nametag Component without touching geometry
            cpuc$snapshots.remove(state);
            if (tierModule != null
                && tierModule.isShowInVanillaNametags()
                && badge != null
                && state.nameTag != null
            ) {
                MutableComponent decorated = badge.toPrefixComponent().append(state.nameTag.copy());
                state.nameTag = decorated;
            }
            return;
        }

        int pingMs = -1;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            ClientPacketListener connection = mc.getConnection();
            if (connection != null) {
                PlayerInfo info = connection.getPlayerInfo(uuid);
                if (info != null) {
                    pingMs = info.getLatency();
                }
            }
        }

        int pops = CombatStateTracker.getInstance().getPops(uuid);
        float health = player.getHealth();
        float maxHealth = player.getMaxHealth();
        float absorption = player.getAbsorptionAmount();
        boolean reliable = EnhancedNametagsModule.isPlayerHealthReliable(player);

        Component baseName = state.nameTag != null ? state.nameTag : player.getDisplayName();
        cpuc$snapshots.put(
            state,
            new NametagSnapshot(uuid, baseName, badge, pingMs, pops, health, maxHealth, absorption, reliable)
        );
    }

    @Inject(
        method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$submitEnhancedNametag(
        AvatarRenderState state,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        CameraRenderState cameraRenderState,
        CallbackInfo ci
    ) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null || state == null || state.nameTag == null || state.nameTagAttachment == null) {
            return;
        }
        EnhancedNametagsModule enhanced = EnhancedNametagsModule.getActive();
        if (enhanced == null) {
            return;
        }
        NametagSnapshot snap = cpuc$snapshots.get(state);
        if (snap == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return;
        }

        Font font = mc.font;
        List<PillSegment> segments = cpuc$buildSegments(enhanced, snap, font);
        if (segments.isEmpty()) {
            return;
        }

        final float padX = 5.0f;
        final float gap = 4.0f;
        final float subPadX = 2.5f;
        float contentWidth = 0.0f;
        for (int i = 0; i < segments.size(); i++) {
            PillSegment seg = segments.get(i);
            contentWidth += seg.widthPx() + (seg.boxed() ? subPadX * 2.0f : 0.0f);
            if (i + 1 < segments.size()) {
                contentWidth += gap;
            }
        }

        final float pillW = contentWidth + padX * 2.0f;
        final float pillH = 13.0f;
        final float left = -pillW * 0.5f;
        final float top = (state.showExtraEars ? -12.0f : -2.0f) - (state.scoreText != null ? 10.5f : 0.0f);
        final float right = left + pillW;
        final float bottom = top + pillH;

        boolean sneaking = state.isDiscrete;
        boolean seeThrough = enhanced.isThroughWalls() && !sneaking;
        float alphaScale = sneaking ? 0.55f : 1.0f;
        float bgAlpha = Math.max(0.15f, Math.min(1.0f, enhanced.getBackgroundOpacity() * alphaScale));

        Theme theme = cpuc.themeManager().getRenderedTheme();
        int glassFillArgb = ColorMath.withAlphaF(theme.glassBaseColor(), bgAlpha);
        int topHighlightArgb = ColorMath.withAlphaF(0xFFFFFFFF, 0.14f * alphaScale);
        int borderAccentArgb = ColorMath.withAlphaF(theme.accentPrimary(), 0.42f * alphaScale);

        RenderType bgType = seeThrough ? RenderTypes.textBackgroundSeeThrough() : RenderTypes.textBackground();
        Font.DisplayMode textMode = seeThrough ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL;

        Vec3 att = state.nameTagAttachment;
        float worldScale = 0.025f * enhanced.getScale();

        poseStack.pushPose();
        poseStack.translate(att.x, att.y + 0.5, att.z);
        poseStack.mulPose(cameraRenderState.orientation);
        poseStack.scale(worldScale, -worldScale, worldScale);

        // 1. Frosted-glass rounded pill backdrop + subtle glass sheen + micro-pill highlights
        final List<PillSegment> immutableSegments = List.copyOf(segments);
        collector.order(0).submitCustomGeometry(poseStack, bgType, (pose, consumer) -> {
            cpuc$emitRoundedPill(consumer, pose, left, top, right, bottom, 2.5f, 0.0f, glassFillArgb);
            // Subtle top specular highlight strip
            cpuc$emitQuad(consumer, pose, left + 2.5f, top, right - 2.5f, top + 0.75f, -0.002f, topHighlightArgb);
            // Crisp theme accent hairline along bottom edge
            cpuc$emitQuad(consumer, pose, left + 2.5f, bottom - 0.75f, right - 2.5f, bottom, -0.002f, borderAccentArgb);

            float cursorX = left + padX;
            for (PillSegment seg : immutableSegments) {
                float segTotalW = seg.widthPx() + (seg.boxed() ? subPadX * 2.0f : 0.0f);
                if (seg.boxed() && (seg.pillBgArgb() >>> 24) > 0) {
                    int subBg = ColorMath.withAlphaF(seg.pillBgArgb(), ((seg.pillBgArgb() >>> 24) / 255.0f) * alphaScale);
                    cpuc$emitRoundedPill(
                        consumer,
                        pose,
                        cursorX,
                        top + 1.5f,
                        cursorX + segTotalW,
                        bottom - 1.5f,
                        1.5f,
                        -0.004f,
                        subBg
                    );
                }
                cursorX += segTotalW + gap;
            }
        });

        // 2. Crisp text segments slightly in front of the frosted pill to avoid Z-fighting
        poseStack.pushPose();
        poseStack.translate(0.0f, 0.0f, -0.015f);
        float textY = top + 2.5f;
        float cursorX = left + padX;
        for (PillSegment seg : immutableSegments) {
            float drawX = cursorX + (seg.boxed() ? subPadX : 0.0f);
            int textColor = sneaking
                ? ColorMath.withAlphaF(seg.textColorArgb(), 0.72f)
                : seg.textColorArgb();
            collector.order(1).submitText(
                poseStack,
                drawX,
                textY,
                seg.text().getVisualOrderText(),
                false,
                textMode,
                LightCoordsUtil.FULL_BRIGHT,
                textColor,
                0,
                0
            );
            cursorX += seg.widthPx() + (seg.boxed() ? subPadX * 2.0f : 0.0f) + gap;
        }
        poseStack.popPose();

        // 3. Optional below-name scoreboard text (if present)
        if (state.scoreText != null) {
            int scoreW = font.width(state.scoreText);
            collector.order(1).submitText(
                poseStack,
                -scoreW * 0.5f,
                bottom + 2.0f,
                state.scoreText.getVisualOrderText(),
                false,
                textMode,
                LightCoordsUtil.FULL_BRIGHT,
                0xFFD5DCE8,
                0,
                0
            );
        }

        poseStack.popPose();
        ci.cancel();
    }

    @Unique
    private static List<PillSegment> cpuc$buildSegments(
        EnhancedNametagsModule enhanced,
        NametagSnapshot snap,
        Font font
    ) {
        List<PillSegment> segments = new ArrayList<>(5);

        // 1. TierTagger badge sub-pill
        if (enhanced.isShowTierBadge() && snap.tierBadge() != null) {
            TierTaggerService.TierBadge badge = snap.tierBadge();
            Component badgeComp = Component.literal(badge.label())
                .withStyle(style -> style.withBold(badge.rank().tier() == 1 && !badge.retired()));
            int badgeBg = ColorMath.withAlphaF(badge.colorArgb(), 0.24f);
            segments.add(new PillSegment(badgeComp, badge.colorArgb(), badgeBg, font.width(badgeComp), true));
        }

        // 2. Player display name
        Component nameComp = snap.baseNameTag() != null ? snap.baseNameTag() : Component.literal("Player");
        segments.add(new PillSegment(nameComp, 0xFFF4F7FC, 0, font.width(nameComp), false));

        // 3. Hearts HP (auto-hidden when obfuscated!)
        boolean allowHealth = enhanced.isShowHealth()
            && (!enhanced.isHideObfuscatedHealth() || snap.healthReliable());
        if (allowHealth) {
            String hpStr = EnhancedNametagsModule.formatHearts(snap.health(), snap.absorption());
            Component hpComp = Component.literal(hpStr);
            int hpColor = EnhancedNametagsModule.healthColorArgb(snap.health(), snap.maxHealth());
            int hpBg = ColorMath.withAlphaF(hpColor, 0.18f);
            segments.add(new PillSegment(hpComp, hpColor, hpBg, font.width(hpComp), true));
        }

        // 4. Live Totem Pops pill (only shown when > 0)
        if (enhanced.isShowTotemPops() && snap.totemPops() > 0) {
            Component popComp = Component.literal("-" + snap.totemPops() + "P");
            int popColor = 0xFFFFD166;
            int popBg = 0x40FFD166;
            segments.add(new PillSegment(popComp, popColor, popBg, font.width(popComp), true));
        }

        // 5. Latency ping ms
        if (enhanced.isShowPing() && snap.pingMs() >= 0) {
            Component pingComp = Component.literal(snap.pingMs() + "ms");
            int pingColor = EnhancedNametagsModule.pingColorArgb(snap.pingMs());
            segments.add(new PillSegment(pingComp, pingColor, 0, font.width(pingComp), false));
        }

        return segments;
    }

    /**
     * Tessellates a crisp 3-band chamfered/rounded pill using {@code POSITION_COLOR_LIGHTMAP} quads.
     */
    @Unique
    private static void cpuc$emitRoundedPill(
        VertexConsumer consumer,
        PoseStack.Pose pose,
        float x0,
        float y0,
        float x1,
        float y1,
        float radius,
        float z,
        int argb
    ) {
        float r = Math.min(radius, Math.min((x1 - x0) * 0.45f, (y1 - y0) * 0.45f));
        if (r <= 0.1f) {
            cpuc$emitQuad(consumer, pose, x0, y0, x1, y1, z, argb);
            return;
        }
        float rHalf = r * 0.42f;
        // Top bevel band
        cpuc$emitTrapezoid(consumer, pose, x0 + r, x1 - r, y0, x0 + rHalf, x1 - rHalf, y0 + rHalf, z, argb);
        cpuc$emitTrapezoid(consumer, pose, x0 + rHalf, x1 - rHalf, y0 + rHalf, x0, x1, y0 + r, z, argb);
        // Center body
        cpuc$emitQuad(consumer, pose, x0, y0 + r, x1, y1 - r, z, argb);
        // Bottom bevel band
        cpuc$emitTrapezoid(consumer, pose, x0, x1, y1 - r, x0 + rHalf, x1 - rHalf, y1 - rHalf, z, argb);
        cpuc$emitTrapezoid(consumer, pose, x0 + rHalf, x1 - rHalf, y1 - rHalf, x0 + r, x1 - r, y1, z, argb);
    }

    @Unique
    private static void cpuc$emitQuad(
        VertexConsumer consumer,
        PoseStack.Pose pose,
        float x0,
        float y0,
        float x1,
        float y1,
        float z,
        int argb
    ) {
        cpuc$emitTrapezoid(consumer, pose, x0, x1, y0, x0, x1, y1, z, argb);
    }

    @Unique
    private static void cpuc$emitTrapezoid(
        VertexConsumer consumer,
        PoseStack.Pose pose,
        float topLeftX,
        float topRightX,
        float topY,
        float botLeftX,
        float botRightX,
        float botY,
        float z,
        int argb
    ) {
        consumer.addVertex(pose, topLeftX, topY, z).setColor(argb).setLight(LightCoordsUtil.FULL_BRIGHT);
        consumer.addVertex(pose, botLeftX, botY, z).setColor(argb).setLight(LightCoordsUtil.FULL_BRIGHT);
        consumer.addVertex(pose, botRightX, botY, z).setColor(argb).setLight(LightCoordsUtil.FULL_BRIGHT);
        consumer.addVertex(pose, topRightX, topY, z).setColor(argb).setLight(LightCoordsUtil.FULL_BRIGHT);
    }
}

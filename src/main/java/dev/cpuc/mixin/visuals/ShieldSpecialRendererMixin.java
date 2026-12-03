package dev.cpuc.mixin.visuals;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.modules.visuals.LowShieldModule;
import java.util.Objects;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BannerRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.special.ShieldSpecialRenderer;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Unit;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShieldSpecialRenderer.class)
public abstract class ShieldSpecialRendererMixin {

    @Shadow
    @Final
    private SpriteGetter sprites;

    @Shadow
    @Final
    private ShieldModel model;

    @Inject(
        method = "submit(Lnet/minecraft/core/component/DataComponentMap;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IIZI)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$applyShieldOpacity(
        DataComponentMap components,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        int lightCoords,
        int overlayCoords,
        boolean hasFoil,
        int outlineColor,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || !LowShieldModule.isRenderingFirstPersonShield()) {
            return;
        }
        float opacity = LowShieldModule.getActiveFirstPersonShieldOpacity();
        if (opacity >= 0.99f) {
            return;
        }
        if (opacity <= 0.01f) {
            ci.cancel();
            return;
        }

        BannerPatternLayers patterns = components != null
            ? components.getOrDefault(DataComponents.BANNER_PATTERNS, BannerPatternLayers.EMPTY)
            : BannerPatternLayers.EMPTY;
        DyeColor baseColor = components != null ? components.get(DataComponents.BASE_COLOR) : null;
        boolean hasBanner = !patterns.layers().isEmpty() || baseColor != null;
        SpriteId spriteId = hasBanner ? Sheets.SHIELD_BASE : Sheets.SHIELD_BASE_NO_PATTERN;

        int tintArgb = ColorMath.withAlphaF(0xFFFFFFFF, opacity);
        collector.submitModel(
            this.model,
            Unit.INSTANCE,
            poseStack,
            RenderTypes.entityTranslucent(spriteId.atlasLocation()),
            lightCoords,
            overlayCoords,
            tintArgb,
            this.sprites.get(spriteId),
            outlineColor,
            null
        );

        // Only draw opaque banner pattern layers when opacity is still fairly high so low opacity stays clean
        if (hasBanner && opacity >= 0.65f) {
            BannerRenderer.submitPatterns(
                this.sprites,
                poseStack,
                collector,
                lightCoords,
                overlayCoords,
                this.model,
                Unit.INSTANCE,
                false,
                Objects.requireNonNullElse(baseColor, DyeColor.WHITE),
                patterns,
                null
            );
        }

        if (hasFoil && opacity >= 0.25f) {
            collector.order(patterns.layers().size() + 1).submitModel(
                this.model,
                Unit.INSTANCE,
                poseStack,
                RenderTypes.entityGlint(),
                lightCoords,
                overlayCoords,
                tintArgb,
                this.sprites.get(spriteId),
                0,
                null
            );
        }

        ci.cancel();
    }
}

package dev.cpuc.mixin.visuals.ext;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.ext.LegacyVisualsModule;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Classic 1.7 sword block-hit first-person animation hook for Minecraft 26.2 ({@link ItemInHandRenderer}).
 */
@Mixin(ItemInHandRenderer.class)
public abstract class LegacyBlockHitMixin {

    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            shift = At.Shift.BEFORE
        )
    )
    private void cpuc$applyLegacyBlockHitPose(
        AbstractClientPlayer player,
        float partialTick,
        float pitch,
        InteractionHand hand,
        float swingProgress,
        ItemStack stack,
        float equipProgress,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        int packedLight,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || player == null || stack == null || stack.isEmpty()) {
            return;
        }
        LegacyVisualsModule legacy = LegacyVisualsModule.getActive();
        if (legacy == null || !legacy.isSwordBlockHit()) {
            return;
        }

        boolean usingShield = player.isUsingItem()
            && player.getUseItemRemainingTicks() > 0
            && player.getUseItem().is(Items.SHIELD);
        boolean blockingMainSword = player.isUsingItem()
            && player.getUseItemRemainingTicks() > 0
            && player.getUsedItemHand() == InteractionHand.MAIN_HAND
            && stack.getUseAnimation() == ItemUseAnimation.BLOCK;
        boolean activeBlock = player.isBlocking() || usingShield || blockingMainSword;

        if (!activeBlock) {
            return;
        }

        if (hand == InteractionHand.MAIN_HAND && stack.is(ItemTags.SWORDS)) {
            float side = (player.getMainArm() == HumanoidArm.RIGHT) ? 1.0f : -1.0f;
            float strength = legacy.getBlockTiltStrength();
            float swingCurve = Mth.sin(Mth.sqrt(Math.max(0.0f, swingProgress)) * (float) Math.PI);

            // Iconic 1.7 diagonal sword block-hit tilt + rhythmic swing-dip impulse
            poseStack.translate(-0.08f * side * strength, 0.055f * strength - 0.045f * swingCurve, -0.05f * strength);
            poseStack.mulPose(Axis.YP.rotationDegrees(48.0f * side * strength));
            poseStack.mulPose(Axis.XP.rotationDegrees(-62.0f * strength - 18.0f * swingCurve));
            poseStack.mulPose(Axis.ZP.rotationDegrees(-18.0f * side * strength));
        } else if (hand == InteractionHand.OFF_HAND
            && legacy.isHideOffhandShieldWhileBlocking()
            && stack.is(Items.SHIELD)
            && player.getMainHandItem().is(ItemTags.SWORDS)
        ) {
            poseStack.translate(0.0f, -0.28f, 0.08f);
        }
    }
}

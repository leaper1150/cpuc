package dev.cpuc.mixin.visuals;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.LowShieldModule;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {

    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            shift = At.Shift.BEFORE
        )
    )
    private void cpuc$beforeRenderFirstPersonItem(
        AbstractClientPlayer player,
        float partialTick,
        float pitch,
        InteractionHand hand,
        float swingProgress,
        ItemStack stack,
        float equipProgress,
        PoseStack poseStack,
        SubmitNodeCollector submitNodeCollector,
        int lightCoords,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || stack == null || !stack.is(Items.SHIELD)) {
            return;
        }
        LowShieldModule module = LowShieldModule.getActive();
        if (module == null) {
            return;
        }
        boolean blocking = player != null
            && player.isUsingItem()
            && player.getUseItemRemainingTicks() > 0
            && player.getUsedItemHand() == hand
            && stack.getUseAnimation() == ItemUseAnimation.BLOCK;

        float yOffset = module.resolveYOffset(blocking);
        if (Math.abs(yOffset) > 0.0005f) {
            poseStack.translate(0.0f, yOffset, 0.0f);
        }
        LowShieldModule.beginFirstPersonShieldRender(module.resolveOpacity(blocking));
    }

    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            shift = At.Shift.AFTER
        )
    )
    private void cpuc$afterRenderFirstPersonItem(
        AbstractClientPlayer player,
        float partialTick,
        float pitch,
        InteractionHand hand,
        float swingProgress,
        ItemStack stack,
        float equipProgress,
        PoseStack poseStack,
        SubmitNodeCollector submitNodeCollector,
        int lightCoords,
        CallbackInfo ci
    ) {
        if (LowShieldModule.isRenderingFirstPersonShield()) {
            LowShieldModule.endFirstPersonShieldRender();
        }
    }
}

package dev.cpuc.mixin.animations;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.animations.ViewmodelModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * First-person viewmodel transforms and no-equip-reset hook for Minecraft 26.2
 * ({@link ItemInHandRenderer}).
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private ItemStack mainHandItem;

    @Shadow
    private ItemStack offHandItem;

    @Shadow
    private float mainHandHeight;

    @Shadow
    private float oMainHandHeight;

    @Shadow
    private float offHandHeight;

    @Shadow
    private float oOffHandHeight;

    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V",
            shift = At.Shift.AFTER
        )
    )
    private void cpuc$applyViewmodelTranslation(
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
        if (stack.isEmpty() || stack.is(Items.FILLED_MAP)) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        ViewmodelModule vm = cpuc.moduleManager().getByClass(ViewmodelModule.class).orElse(null);
        if (vm == null || !vm.isActive()) {
            return;
        }

        float armMirror = player.getMainArm() == HumanoidArm.LEFT ? -1.0f : 1.0f;
        float tx = vm.getOffsetX(hand) * armMirror;
        float ty = vm.getOffsetY(hand);
        float tz = vm.getOffsetZ(hand);
        if (Math.abs(tx) > 1.0e-4f || Math.abs(ty) > 1.0e-4f || Math.abs(tz) > 1.0e-4f) {
            poseStack.translate(tx, ty, tz);
        }
    }

    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"
        )
    )
    private void cpuc$applyViewmodelScale(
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
        if (stack.isEmpty() || stack.is(Items.FILLED_MAP)) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        ViewmodelModule vm = cpuc.moduleManager().getByClass(ViewmodelModule.class).orElse(null);
        if (vm == null || !vm.isActive()) {
            return;
        }

        float scale = vm.getScale(hand);
        if (Math.abs(scale - 1.0f) > 1.0e-3f) {
            poseStack.scale(scale, scale, scale);
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void cpuc$applyNoEquipReset(CallbackInfo ci) {
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        ViewmodelModule vm = cpuc.moduleManager().getByClass(ViewmodelModule.class).orElse(null);
        if (vm == null || !vm.isActive() || !vm.isNoEquipReset()) {
            return;
        }

        this.mainHandItem = minecraft.player.getMainHandItem();
        this.offHandItem = minecraft.player.getOffhandItem();
        this.mainHandHeight = 1.0f;
        this.oMainHandHeight = 1.0f;
        this.offHandHeight = 1.0f;
        this.oOffHandHeight = 1.0f;
    }

    @Inject(method = "itemUsed", at = @At("HEAD"), cancellable = true)
    private void cpuc$cancelEquipDropOnItemUse(InteractionHand hand, CallbackInfo ci) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        ViewmodelModule vm = cpuc.moduleManager().getByClass(ViewmodelModule.class).orElse(null);
        if (vm != null && vm.isActive() && vm.isNoEquipReset()) {
            ci.cancel();
        }
    }
}

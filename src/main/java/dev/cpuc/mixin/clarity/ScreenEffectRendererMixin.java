package dev.cpuc.mixin.clarity;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.modules.clarity.LowFireModule;
import dev.cpuc.modules.visuals.CleanTotemOverlayModule;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {

    @Shadow
    private ItemStack itemActivationItem;

    @Unique
    private static final ThreadLocal<Boolean> CPUC_FIRE_POSE_PUSHED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Inject(method = "displayItemActivation", at = @At("HEAD"))
    private void cpuc$onDisplayItemActivation(ItemStack stack, RandomSource random, CallbackInfo ci) {
        if (CpucClient.getInstance() == null || stack == null) {
            return;
        }
        CleanTotemOverlayModule module = CleanTotemOverlayModule.getActive();
        if (module != null) {
            module.onTotemActivated(stack);
        }
    }

    @Inject(method = "renderItemActivationAnimation", at = @At("HEAD"), cancellable = true)
    private void cpuc$cancelVanillaTotemOverlay(
        PoseStack poseStack,
        float partialTick,
        SubmitNodeCollector collector,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || this.itemActivationItem == null || !this.itemActivationItem.is(Items.TOTEM_OF_UNDYING)) {
            return;
        }
        CleanTotemOverlayModule module = CleanTotemOverlayModule.getActive();
        if (module != null
            && module.isEffectivelyEnabled(CpucClient.getInstance().moduleManager().isCompetitiveSafeMode())
            && module.shouldCancelVanillaAnimation()) {
            ci.cancel();
        }
    }

    @Inject(
        method = "renderItemActivationAnimation",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;scale(FFF)V",
            shift = At.Shift.AFTER
        )
    )
    private void cpuc$compactVanillaTotemAnimation(
        PoseStack poseStack,
        float partialTick,
        SubmitNodeCollector collector,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || this.itemActivationItem == null || !this.itemActivationItem.is(Items.TOTEM_OF_UNDYING)) {
            return;
        }
        CleanTotemOverlayModule module = CleanTotemOverlayModule.getActive();
        if (module == null
            || !module.isEffectivelyEnabled(CpucClient.getInstance().moduleManager().isCompetitiveSafeMode())
            || module.isHideCompletely()
            || module.isGlassPulseMode()) {
            return;
        }
        float yShift = -module.getYOffset() * 2.2f;
        if (Math.abs(yShift) > 0.001f) {
            poseStack.translate(0.0f, yShift, 0.0f);
        }
        float scale = module.getScale();
        if (Math.abs(scale - 1.0f) > 0.001f) {
            poseStack.scale(scale, scale, scale);
        }
    }

    @Inject(method = "submitFire", at = @At("HEAD"), cancellable = true)
    private static void cpuc$beforeSubmitFire(
        PoseStack poseStack,
        SubmitNodeCollector collector,
        TextureAtlasSprite sprite,
        CallbackInfo ci
    ) {
        CPUC_FIRE_POSE_PUSHED.set(Boolean.FALSE);
        if (CpucClient.getInstance() == null) {
            return;
        }
        LowFireModule module = LowFireModule.getActive();
        if (module == null) {
            return;
        }
        if (module.getOpacity() <= 0.01f) {
            ci.cancel();
            return;
        }
        poseStack.pushPose();
        poseStack.translate(0.0f, module.getYOffset(), 0.0f);
        poseStack.scale(1.0f, module.getFireScale(), 1.0f);
        CPUC_FIRE_POSE_PUSHED.set(Boolean.TRUE);
    }

    @Inject(method = "submitFire", at = @At("RETURN"))
    private static void cpuc$afterSubmitFire(
        PoseStack poseStack,
        SubmitNodeCollector collector,
        TextureAtlasSprite sprite,
        CallbackInfo ci
    ) {
        if (Boolean.TRUE.equals(CPUC_FIRE_POSE_PUSHED.get())) {
            poseStack.popPose();
            CPUC_FIRE_POSE_PUSHED.set(Boolean.FALSE);
        }
    }

    @ModifyArg(
        method = "buildFireQuad",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;buildSpriteQuad(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;FFFFFI)V"
        ),
        index = 8
    )
    private static int cpuc$modifyFireQuadOpacity(int vanillaColor) {
        if (CpucClient.getInstance() == null) {
            return vanillaColor;
        }
        LowFireModule module = LowFireModule.getActive();
        if (module == null) {
            return vanillaColor;
        }
        return ColorMath.withAlphaF(vanillaColor, module.getOpacity());
    }
}

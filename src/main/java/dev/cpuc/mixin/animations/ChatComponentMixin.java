package dev.cpuc.mixin.animations;

import com.llamalad7.mixinextras.sugar.Local;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.animations.SmoothChatTooltipModule;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Smooth critically-damped spring slide-in and fade animation for incoming chat messages
 * in Minecraft 26.2 ({@link ChatComponent}).
 */
@Mixin(ChatComponent.class)
public abstract class ChatComponentMixin {
    @Unique
    private ChatComponent.ChatGraphicsAccess cpuc$activeGraphics;

    @Unique
    private float cpuc$activeSlideX;

    @Inject(method = "addMessageToDisplayQueue", at = @At("HEAD"))
    private void cpuc$onAddChatMessage(GuiMessage message, CallbackInfo ci) {
        SmoothChatTooltipModule module = cpuc$getModule();
        if (module != null) {
            module.recordMessageArrival(message);
        }
    }

    @Inject(method = "clearMessages", at = @At("HEAD"))
    private void cpuc$onClearChatMessages(boolean clearSentHistory, CallbackInfo ci) {
        SmoothChatTooltipModule module = cpuc$getModule();
        if (module != null) {
            module.clearTrackedMessages();
        }
    }

    @Inject(
        method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V",
        at = @At("HEAD")
    )
    private void cpuc$beginExtractRenderState(
        ChatComponent.ChatGraphicsAccess graphics,
        int screenHeight,
        int ticks,
        ChatComponent.DisplayMode mode,
        CallbackInfo ci
    ) {
        this.cpuc$activeGraphics = graphics;
        this.cpuc$activeSlideX = 0.0f;
    }

    @Inject(
        method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V",
        at = @At("RETURN")
    )
    private void cpuc$endExtractRenderState(
        ChatComponent.ChatGraphicsAccess graphics,
        int screenHeight,
        int ticks,
        ChatComponent.DisplayMode mode,
        CallbackInfo ci
    ) {
        this.cpuc$activeGraphics = null;
        this.cpuc$activeSlideX = 0.0f;
    }

    @ModifyVariable(
        method = "forEachLine",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent$LineConsumer;accept(Lnet/minecraft/client/multiplayer/chat/GuiMessage$Line;IF)V",
            shift = At.Shift.BEFORE
        ),
        ordinal = 0
    )
    private float cpuc$applyFadeAlpha(float alpha, @Local GuiMessage.Line line) {
        SmoothChatTooltipModule module = cpuc$getModule();
        if (module == null || !module.isSmoothChatActive() || line == null) {
            return alpha;
        }
        return alpha * module.computeFadeMultiplier(line.parent());
    }

    @Inject(
        method = "forEachLine",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent$LineConsumer;accept(Lnet/minecraft/client/multiplayer/chat/GuiMessage$Line;IF)V",
            shift = At.Shift.BEFORE
        )
    )
    private void cpuc$pushLineSlide(
        @Coerce Object alphaCalc,
        @Coerce Object consumer,
        CallbackInfoReturnable<Integer> cir,
        @Local GuiMessage.Line line
    ) {
        this.cpuc$activeSlideX = 0.0f;
        if (this.cpuc$activeGraphics == null || line == null) {
            return;
        }
        SmoothChatTooltipModule module = cpuc$getModule();
        if (module == null || !module.isSmoothChatActive()) {
            return;
        }
        float slideX = module.computeSlideOffsetX(line.parent());
        if (Math.abs(slideX) > 0.05f) {
            this.cpuc$activeSlideX = slideX;
            this.cpuc$activeGraphics.updatePose(pose -> pose.translate(slideX, 0.0f));
        }
    }

    @Inject(
        method = "forEachLine",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent$LineConsumer;accept(Lnet/minecraft/client/multiplayer/chat/GuiMessage$Line;IF)V",
            shift = At.Shift.AFTER
        )
    )
    private void cpuc$popLineSlide(
        @Coerce Object alphaCalc,
        @Coerce Object consumer,
        CallbackInfoReturnable<Integer> cir
    ) {
        float applied = this.cpuc$activeSlideX;
        if (this.cpuc$activeGraphics != null && Math.abs(applied) > 0.05f) {
            this.cpuc$activeGraphics.updatePose(pose -> pose.translate(-applied, 0.0f));
        }
        this.cpuc$activeSlideX = 0.0f;
    }

    @Unique
    private static SmoothChatTooltipModule cpuc$getModule() {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return null;
        }
        return cpuc.moduleManager().getByClass(SmoothChatTooltipModule.class).orElse(null);
    }
}

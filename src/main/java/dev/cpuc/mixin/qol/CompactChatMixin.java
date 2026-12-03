package dev.cpuc.mixin.qol;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ChatReceiveEvent;
import dev.cpuc.modules.qol.CompactChatModule;
import dev.cpuc.modules.qol.NameProtectModule;
import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chat QoL pipeline hook for Minecraft 26.2 ({@link ChatComponent}):
 * <ul>
 *   <li>Dispatches {@link ChatReceiveEvent} on CPUC's EventBus (powering AutoGG &amp; listeners)</li>
 *   <li>Applies {@link NameProtectModule} client-side username masking to chat messages</li>
 *   <li>Applies {@link CompactChatModule} consecutive duplicate collapsing ({@code [xN]}),
 *       {@code [HH:mm]} timestamps, click-to-copy hover/click actions, and disconnect history retention</li>
 * </ul>
 */
@Mixin(ChatComponent.class)
public abstract class CompactChatMixin {
    @Shadow
    @Final
    private List<GuiMessage> allMessages;

    @Shadow
    @Final
    private List<GuiMessage.Line> trimmedMessages;

    @Inject(method = "clearMessages(Z)V", at = @At("HEAD"), cancellable = true)
    private void cpuc$keepChatOnDisconnect(boolean clearSentHistory, CallbackInfo ci) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        CompactChatModule compactChat = cpuc.moduleManager().getByClass(CompactChatModule.class).orElse(null);
        if (compactChat == null) {
            return;
        }
        if (compactChat.shouldPreserveOnDisconnect(clearSentHistory)) {
            ci.cancel();
            return;
        }
        compactChat.resetDeduplicator();
    }

    @Inject(
        method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$processIncomingChatMessage(
        Component message,
        MessageSignature signature,
        GuiMessageSource source,
        GuiMessageTag tag,
        CallbackInfo ci,
        @Local(argsOnly = true) LocalRef<Component> messageRef
    ) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null || message == null) {
            return;
        }

        // 1. Post ChatReceiveEvent (AutoGG & event listeners see original text before timestamps/masking)
        ChatReceiveEvent event = cpuc.eventBus().post(
            new ChatReceiveEvent(message, message.getString(), false, System.currentTimeMillis())
        );
        if (event.isCancelled()) {
            ci.cancel();
            return;
        }

        Component working = event.getMessage() != null ? event.getMessage() : message;

        // 2. Apply NameProtect masking to chat
        NameProtectModule nameProtect = cpuc.moduleManager().getByClass(NameProtectModule.class).orElse(null);
        if (nameProtect != null) {
            working = nameProtect.maskChatComponent(working);
        }

        // 3. Apply CompactChat deduplication, timestamps & click-to-copy
        CompactChatModule compactChat = cpuc.moduleManager().getByClass(CompactChatModule.class).orElse(null);
        if (compactChat != null) {
            CompactChatModule.DecoratedChatResult decorated = compactChat.decorateIncoming(working);
            if (decorated.replacePrevious() && !this.allMessages.isEmpty()) {
                GuiMessage previous = this.allMessages.removeFirst();
                this.trimmedMessages.removeIf(line -> line.parent() == previous);
            }
            working = decorated.message();
        }

        messageRef.set(working);
    }
}

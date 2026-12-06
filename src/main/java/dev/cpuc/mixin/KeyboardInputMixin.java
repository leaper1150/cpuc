package dev.cpuc.mixin;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.KeyInputEvent;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Global keyboard input hook for Minecraft 26.2 ({@link KeyboardHandler#keyPress(long, int, KeyEvent)}).
 * Posts {@link KeyInputEvent} on CPUC's EventBus and dispatches key press/release actions to
 * {@link dev.cpuc.core.input.KeybindManager}.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardInputMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void cpuc$onKeyPress(long window, int action, KeyEvent keyEvent, CallbackInfo ci) {
        if (minecraft == null || minecraft.getWindow() == null || window != minecraft.getWindow().handle()) {
            return;
        }
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null || keyEvent == null) {
            return;
        }

        boolean screenOpen = minecraft.gui != null && minecraft.gui.screen() != null;
        KeyInputEvent event = new KeyInputEvent(
            keyEvent.key(),
            keyEvent.scancode(),
            action,
            keyEvent.modifiers(),
            false,
            screenOpen
        );
        cpuc.eventBus().post(event);
        if (event.isCancelled()) {
            ci.cancel();
            return;
        }

        cpuc.keybindManager().onKeyAction(keyEvent.key(), action, screenOpen);
        // Critical: if a global bind (e.g. RSHIFT ClickGUI or RCTRL HUD Editor) just opened a screen,
        // cancel the raw GLFW key event so the newly opened screen doesn't immediately receive the same
        // key press and close itself on the exact same frame!
        if (!screenOpen && minecraft.gui != null && minecraft.gui.screen() != null) {
            ci.cancel();
        }
    }
}

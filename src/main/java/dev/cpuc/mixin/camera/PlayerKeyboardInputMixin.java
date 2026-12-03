package dev.cpuc.mixin.camera;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.camera.ToggleSprintModule;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies {@link ToggleSprintModule}'s persistent Toggle Sprint and Toggle Sneak
 * directly to {@link KeyboardInput#tick()} so vanilla movement and server input
 * packets stay 100% synchronized.
 */
@Mixin(KeyboardInput.class)
public abstract class PlayerKeyboardInputMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void cpuc$applyToggleSprintSneak(CallbackInfo ci) {
        CpucClient cpuc = CpucClient.getInstance();
        if (cpuc == null) {
            return;
        }
        ToggleSprintModule module = cpuc.moduleManager().getByClass(ToggleSprintModule.class).orElse(null);
        if (module == null) {
            return;
        }
        ClientInput self = (ClientInput) (Object) this;
        self.keyPresses = module.processPlayerInput(self.keyPresses);
    }
}

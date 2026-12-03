package dev.cpuc.mixin.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.CustomHitboxModule;
import net.minecraft.client.renderer.debug.EntityHitboxDebugRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityHitboxDebugRenderer.class)
public abstract class EntityHitboxDebugRendererMixin {

    @Inject(method = "showHitboxes", at = @At("HEAD"), cancellable = true)
    private void cpuc$renderCustomEntityHitboxes(Entity entity, float partialTick, boolean isServerEntity, CallbackInfo ci) {
        if (CpucClient.getInstance() == null || isServerEntity) {
            return;
        }
        CustomHitboxModule module = CustomHitboxModule.getActive();
        if (module == null) {
            return;
        }
        module.emitCustomHitbox(entity, partialTick);
        ci.cancel();
    }
}

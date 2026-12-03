package dev.cpuc.mixin.visuals;

import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.CustomHitboxModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.debug.DebugRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugRenderer.class)
public abstract class DebugRendererMixin {

    @Inject(method = "emitGizmos", at = @At("TAIL"))
    private void cpuc$emitAlwaysOnCustomHitboxes(
        Frustum frustum,
        double camX,
        double camY,
        double camZ,
        float partialTick,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null) {
            return;
        }
        CustomHitboxModule module = CustomHitboxModule.getActive();
        if (module == null || module.isRequireF3B()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.debugEntries == null) {
            return;
        }
        // Avoid duplicating when vanilla F3+B EntityHitboxDebugRenderer already ran
        if (mc.debugEntries.isCurrentlyEnabled(DebugScreenEntries.ENTITY_HITBOXES)) {
            return;
        }
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (frustum == null || frustum.isVisible(entity.getBoundingBox())) {
                module.emitCustomHitbox(entity, partialTick);
            }
        }
    }
}

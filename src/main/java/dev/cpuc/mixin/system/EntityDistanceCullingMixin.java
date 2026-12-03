package dev.cpuc.mixin.system;

import dev.cpuc.modules.system.PerformanceCullingModule;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * PvP-safe entity distance culling in {@link EntityRenderDispatcher#shouldRender}.
 * Skips distant item frames, dropped items, and non-boss ambient mobs while strictly preserving
 * Players, End Crystals, projectiles, and TNT. Compatible with Sodium 0.9, Iris 1.11, and ImmediatelyFast 1.16.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityDistanceCullingMixin {
    @Inject(
        method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private <E extends Entity> void cpuc$cullDistantEntity(
        E entity, Frustum frustum, double camX, double camY, double camZ, CallbackInfoReturnable<Boolean> cir
    ) {
        PerformanceCullingModule module = PerformanceCullingModule.getInstance();
        if (module != null && module.shouldCullEntity(entity, camX, camY, camZ)) {
            cir.setReturnValue(false);
        }
    }
}

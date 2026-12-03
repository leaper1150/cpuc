package dev.cpuc.mixin.system;

import dev.cpuc.modules.system.PerformanceCullingModule;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Granular per-category block entity distance culling in {@link BlockEntityRenderDispatcher}.
 * Uses a non-destructive {@code @Inject} returning {@code null} from {@code tryExtractRenderState}
 * (matching vanilla's own cull contract), ensuring full compatibility with Sodium 0.9, Iris 1.11,
 * and ImmediatelyFast 1.16.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityCullingMixin {
    @Shadow
    private Vec3 cameraPos;

    @Inject(
        method = "tryExtractRenderState(Lnet/minecraft/world/level/block/entity/BlockEntity;FLnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;Z)Lnet/minecraft/client/renderer/blockentity/state/BlockEntityRenderState;",
        at = @At("HEAD"),
        cancellable = true
    )
    private <E extends BlockEntity, S extends BlockEntityRenderState> void cpuc$cullDistantBlockEntity(
        E blockEntity,
        float partialTick,
        ModelFeatureRenderer.CrumblingOverlay crumblingOverlay,
        boolean offScreen,
        CallbackInfoReturnable<S> cir
    ) {
        PerformanceCullingModule module = PerformanceCullingModule.getInstance();
        if (module != null && module.shouldCullBlockEntity(blockEntity, this.cameraPos)) {
            cir.setReturnValue(null);
        }
    }
}

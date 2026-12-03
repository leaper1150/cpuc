package dev.cpuc.mixin.visuals.ext;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.ext.ItemPhysicsModule;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Custom dropped-item renderer supporting {@code REALISTIC_FLAT} (flat on ground + smooth airborne tumble)
 * and {@code SPRITE_2D} (clean non-bobbing 2D billboard sprites) for Minecraft 26.2 ({@link ItemEntityRenderer}).
 */
@Mixin(ItemEntityRenderer.class)
public abstract class ItemPhysicsMixin extends EntityRenderer<ItemEntity, ItemEntityRenderState> {

    @Shadow
    @Final
    private RandomSource random;

    @Unique
    private final WeakHashMap<ItemEntityRenderState, PhysicsSnapshot> cpuc$physicsStates = new WeakHashMap<>();

    @Unique
    private record PhysicsSnapshot(boolean onGround, boolean inFluid, boolean blockItem, float restingYawRad) {
    }

    protected ItemPhysicsMixin(EntityRendererProvider.Context context) {
        super(context);
    }

    @Inject(
        method = "extractRenderState(Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;F)V",
        at = @At("TAIL")
    )
    private void cpuc$extractItemPhysicsState(
        ItemEntity entity,
        ItemEntityRenderState state,
        float partialTick,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || entity == null || state == null) {
            return;
        }
        ItemPhysicsModule module = ItemPhysicsModule.getActive();
        if (module == null) {
            cpuc$physicsStates.remove(state);
            return;
        }
        boolean onGround = entity.onGround();
        boolean inFluid = entity.isInWater() || entity.isInLava();
        boolean blockItem = entity.getItem().getItem() instanceof BlockItem;
        float restingYaw = (entity.bobOffs * 3.7f) % (Mth.TWO_PI);
        cpuc$physicsStates.put(state, new PhysicsSnapshot(onGround, inFluid, blockItem, restingYaw));
    }

    @Inject(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$submitCustomItemPhysics(
        ItemEntityRenderState state,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        CameraRenderState cameraRenderState,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || state == null || state.item.isEmpty()) {
            return;
        }
        ItemPhysicsModule module = ItemPhysicsModule.getActive();
        if (module == null) {
            return;
        }

        AABB modelBox = state.item.getModelBoundingBox();
        float scale = module.getItemScale();
        PhysicsSnapshot phys = cpuc$physicsStates.get(state);

        poseStack.pushPose();

        if (module.getMode() == ItemPhysicsModule.Mode.SPRITE_2D) {
            // Crisp, clean 2D billboard facing the camera without bobbing
            float baseLift = (float) (-modelBox.minY) + 0.0625f;
            poseStack.translate(0.0f, baseLift * scale, 0.0f);
            poseStack.mulPose(cameraRenderState.orientation);
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0f));
            poseStack.scale(scale, scale, scale * 0.08f);
        } else {
            // REALISTIC_FLAT: flat on ground, smooth multi-axis tumble while airborne
            boolean onGround = phys != null && phys.onGround();
            boolean inFluid = phys != null && phys.inFluid();
            boolean isFlatModel = (modelBox.getZsize() <= 0.075) || (phys != null && !phys.blockItem());
            float restingYaw = phys != null ? phys.restingYawRad() : state.bobOffset;
            float tumbleSpeed = module.getTumbleSpeed();

            if (onGround && !inFluid) {
                if (isFlatModel) {
                    poseStack.translate(0.0f, 0.028f * scale, 0.0f);
                    poseStack.mulPose(Axis.YP.rotation(restingYaw));
                    poseStack.mulPose(Axis.XP.rotationDegrees(90.0f));
                } else {
                    float groundOffset = (float) (-modelBox.minY) * scale + 0.01f;
                    poseStack.translate(0.0f, groundOffset, 0.0f);
                    poseStack.mulPose(Axis.YP.rotation(restingYaw));
                }
            } else {
                float fluidDamp = inFluid ? 0.35f : 1.0f;
                float age = state.ageInTicks;
                float hoverY = inFluid
                    ? 0.08f + Mth.sin(age * 0.09f + state.bobOffset) * 0.03f
                    : 0.14f;
                poseStack.translate(0.0f, hoverY, 0.0f);
                poseStack.mulPose(Axis.YP.rotation(restingYaw + age * 0.07f * tumbleSpeed * fluidDamp));
                poseStack.mulPose(Axis.XP.rotationDegrees(age * 16.0f * tumbleSpeed * fluidDamp));
                poseStack.mulPose(Axis.ZP.rotationDegrees(Mth.sin(age * 0.14f + state.bobOffset) * 24.0f * fluidDamp));
            }

            if (Math.abs(scale - 1.0f) > 0.001f) {
                poseStack.scale(scale, scale, scale);
            }
        }

        ItemEntityRenderer.submitMultipleFromCount(poseStack, collector, state.lightCoords, state, this.random, modelBox);
        poseStack.popPose();
        super.submit(state, poseStack, collector, cameraRenderState);
        ci.cancel();
    }
}

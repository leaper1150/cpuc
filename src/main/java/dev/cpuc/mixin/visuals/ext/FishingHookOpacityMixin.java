package dev.cpuc.mixin.visuals.ext;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.modules.visuals.ext.ProjectileOpacityModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.FishingHookRenderer;
import net.minecraft.client.renderer.entity.state.FishingHookRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.FishingHook;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies configurable bobber and fishing-line opacity for Minecraft 26.2 ({@link FishingHookRenderer}).
 */
@Mixin(FishingHookRenderer.class)
public abstract class FishingHookOpacityMixin extends EntityRenderer<FishingHook, FishingHookRenderState> {

    @Shadow
    @Final
    private static Identifier TEXTURE_LOCATION;

    protected FishingHookOpacityMixin(EntityRendererProvider.Context context) {
        super(context);
    }

    @Inject(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/FishingHookRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$submitTranslucentBobber(
        FishingHookRenderState state,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        CameraRenderState cameraRenderState,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || state == null) {
            return;
        }
        ProjectileOpacityModule module = ProjectileOpacityModule.getActive();
        if (module == null) {
            return;
        }
        float bobberOpacity = module.getBobberOpacity();
        if (bobberOpacity >= 0.99f) {
            return;
        }

        int bobberArgb = ColorMath.withAlphaF(0xFFFFFFFF, bobberOpacity);
        int lineArgb = module.isAffectFishingLine()
            ? ColorMath.withAlphaF(0xFF000000, bobberOpacity)
            : 0xFF000000;

        poseStack.pushPose();
        poseStack.pushPose();
        poseStack.scale(0.5f, 0.5f, 0.5f);
        poseStack.mulPose(cameraRenderState.orientation);

        final int lightCoords = state.lightCoords;
        collector.submitCustomGeometry(
            poseStack,
            RenderTypes.entityTranslucent(TEXTURE_LOCATION),
            (pose, consumer) -> {
                cpuc$bobberVertex(consumer, pose, lightCoords, bobberArgb, 0.0f, 0, 0, 1);
                cpuc$bobberVertex(consumer, pose, lightCoords, bobberArgb, 1.0f, 0, 1, 1);
                cpuc$bobberVertex(consumer, pose, lightCoords, bobberArgb, 1.0f, 1, 1, 0);
                cpuc$bobberVertex(consumer, pose, lightCoords, bobberArgb, 0.0f, 1, 0, 0);
            }
        );
        poseStack.popPose();

        float dx = (float) state.lineOriginOffset.x;
        float dy = (float) state.lineOriginOffset.y;
        float dz = (float) state.lineOriginOffset.z;
        float lineWidth = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth;

        collector.submitCustomGeometry(
            poseStack,
            RenderTypes.lines(),
            (pose, consumer) -> {
                final int segments = 16;
                for (int i = 0; i < segments; i++) {
                    float f0 = (float) i / (float) segments;
                    float f1 = (float) (i + 1) / (float) segments;
                    cpuc$stringVertex(dx, dy, dz, consumer, pose, f0, f1, lineWidth, lineArgb);
                    cpuc$stringVertex(dx, dy, dz, consumer, pose, f1, f0, lineWidth, lineArgb);
                }
            }
        );

        poseStack.popPose();
        super.submit(state, poseStack, collector, cameraRenderState);
        ci.cancel();
    }

    @Unique
    private static void cpuc$bobberVertex(
        VertexConsumer consumer,
        PoseStack.Pose pose,
        int lightCoords,
        int argb,
        float x,
        int y,
        int u,
        int v
    ) {
        consumer.addVertex(pose, x - 0.5f, (float) y - 0.5f, 0.0f)
            .setColor(argb)
            .setUv((float) u, (float) v)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(lightCoords)
            .setNormal(pose, 0.0f, 1.0f, 0.0f);
    }

    @Unique
    private static void cpuc$stringVertex(
        float dx,
        float dy,
        float dz,
        VertexConsumer consumer,
        PoseStack.Pose pose,
        float f0,
        float f1,
        float lineWidth,
        int argb
    ) {
        float x0 = dx * f0;
        float y0 = dy * (f0 * f0 + f0) * 0.5f + 0.25f;
        float z0 = dz * f0;
        float nx = dx * f1 - x0;
        float ny = dy * (f1 * f1 + f1) * 0.5f + 0.25f - y0;
        float nz = dz * f1 - z0;
        float len = Mth.sqrt(nx * nx + ny * ny + nz * nz);
        if (len > 1.0e-5f) {
            nx /= len;
            ny /= len;
            nz /= len;
        }
        consumer.addVertex(pose, x0, y0, z0)
            .setColor(argb)
            .setNormal(pose, nx, ny, nz)
            .setLineWidth(lineWidth);
    }
}

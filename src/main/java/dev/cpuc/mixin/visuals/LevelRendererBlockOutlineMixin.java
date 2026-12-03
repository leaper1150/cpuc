package dev.cpuc.mixin.visuals;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.cpuc.CpucClient;
import dev.cpuc.modules.visuals.BlockOutlineModule;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererBlockOutlineMixin {

    @Inject(method = "submitBlockOutline", at = @At("HEAD"), cancellable = true)
    private void cpuc$submitCustomBlockOutline(
        PoseStack poseStack,
        SubmitNodeCollector collector,
        LevelRenderState levelRenderState,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || levelRenderState == null) {
            return;
        }
        BlockOutlineModule module = BlockOutlineModule.getActive();
        if (module == null) {
            return;
        }
        BlockOutlineRenderState outline = levelRenderState.blockOutlineRenderState;
        if (outline == null) {
            return;
        }

        Vec3 camPos = levelRenderState.cameraRenderState.pos;
        BlockPos pos = outline.pos();

        poseStack.pushPose();
        poseStack.translate(pos.getX() - camPos.x, pos.getY() - camPos.y, pos.getZ() - camPos.z);

        if (module.getOutlineAlpha() > 0.005f) {
            collector.submitShapeOutline(
                poseStack,
                outline.shape(),
                RenderTypes.lines(),
                module.resolveOutlineArgb(),
                module.getLineWidth(),
                outline.isTranslucent()
            );
        }

        if (module.isFaceFillEnabled()) {
            final int fillArgb = module.resolveFillArgb();
            final List<AABB> boxes = outline.shape().toAabbs();
            if (!boxes.isEmpty()) {
                collector.submitCustomGeometry(
                    poseStack,
                    RenderTypes.debugFilledBox(),
                    (pose, consumer) -> {
                        Matrix4f mat = pose.pose();
                        for (AABB box : boxes) {
                            cpuc$emitFilledBox(mat, consumer, box, fillArgb);
                        }
                    }
                );
            }
        }

        poseStack.popPose();
        ci.cancel();
    }

    @Unique
    private static void cpuc$emitFilledBox(Matrix4f mat, VertexConsumer consumer, AABB box, int argb) {
        float eps = 0.0015f;
        float x0 = (float) box.minX - eps;
        float y0 = (float) box.minY - eps;
        float z0 = (float) box.minZ - eps;
        float x1 = (float) box.maxX + eps;
        float y1 = (float) box.maxY + eps;
        float z1 = (float) box.maxZ + eps;

        // Bottom (Y-)
        cpuc$quad(mat, consumer, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, argb);
        // Top (Y+)
        cpuc$quad(mat, consumer, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, argb);
        // North (Z-)
        cpuc$quad(mat, consumer, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, argb);
        // South (Z+)
        cpuc$quad(mat, consumer, x1, y0, z1, x1, y1, z1, x0, y1, z1, x0, y0, z1, argb);
        // West (X-)
        cpuc$quad(mat, consumer, x0, y0, z1, x0, y1, z1, x0, y1, z0, x0, y0, z0, argb);
        // East (X+)
        cpuc$quad(mat, consumer, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, argb);
    }

    @Unique
    private static void cpuc$quad(
        Matrix4f mat,
        VertexConsumer c,
        float x0, float y0, float z0,
        float x1, float y1, float z1,
        float x2, float y2, float z2,
        float x3, float y3, float z3,
        int argb
    ) {
        c.addVertex(mat, x0, y0, z0).setColor(argb);
        c.addVertex(mat, x1, y1, z1).setColor(argb);
        c.addVertex(mat, x2, y2, z2).setColor(argb);
        c.addVertex(mat, x3, y3, z3).setColor(argb);
    }
}

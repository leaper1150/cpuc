package dev.cpuc.mixin.visuals.ext;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.modules.visuals.ext.ProjectileOpacityModule;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ThrownItemRenderer;
import net.minecraft.client.renderer.entity.state.ThrownItemRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ItemSupplier;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies configurable opacity to thrown item projectiles (Ender Pearls, Splash/Lingering Potions,
 * Snowballs, Eggs, XP Bottles, Fire Charges) using translucent item rendering ({@link ThrownItemRenderer}).
 */
@Mixin(ThrownItemRenderer.class)
public abstract class ThrownItemOpacityMixin<T extends Entity & ItemSupplier>
    extends EntityRenderer<T, ThrownItemRenderState> {

    @Shadow
    @Final
    private float scale;

    protected ThrownItemOpacityMixin(EntityRendererProvider.Context context) {
        super(context);
    }

    @Inject(
        method = "submit(Lnet/minecraft/client/renderer/entity/state/ThrownItemRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void cpuc$submitTranslucentThrownProjectile(
        ThrownItemRenderState state,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        CameraRenderState cameraRenderState,
        CallbackInfo ci
    ) {
        if (CpucClient.getInstance() == null || state == null || state.item == null || state.item.isEmpty()) {
            return;
        }
        ProjectileOpacityModule module = ProjectileOpacityModule.getActive();
        if (module == null) {
            return;
        }
        float opacity = module.getProjectileOpacity();
        if (opacity >= 0.99f) {
            return;
        }

        ItemStackRenderStateAccessor itemAccessor = (ItemStackRenderStateAccessor) (Object) state.item;
        int activeLayers = itemAccessor.cpuc$getActiveLayerCount();
        ItemStackRenderState.LayerRenderState[] layers = itemAccessor.cpuc$getLayers();
        if (activeLayers <= 0 || layers == null) {
            return;
        }

        // Bail gracefully to vanilla if any layer requires a special model renderer
        for (int i = 0; i < activeLayers; i++) {
            if (layers[i] == null) {
                continue;
            }
            ItemLayerRenderStateAccessor layerAcc = (ItemLayerRenderStateAccessor) (Object) layers[i];
            if (layerAcc.cpuc$getSpecialRenderer() != null) {
                return;
            }
        }

        ItemDisplayContext displayContext = itemAccessor.cpuc$getDisplayContext();
        boolean leftHand = displayContext != null && displayContext.leftHand();
        int lightCoords = state.lightCoords;

        poseStack.pushPose();
        poseStack.scale(this.scale, this.scale, this.scale);
        poseStack.mulPose(cameraRenderState.orientation);

        for (int i = 0; i < activeLayers; i++) {
            ItemStackRenderState.LayerRenderState layer = layers[i];
            if (layer == null) {
                continue;
            }
            ItemLayerRenderStateAccessor layerAcc = (ItemLayerRenderStateAccessor) (Object) layer;
            List<BakedQuad> quads = layerAcc.cpuc$getQuads();
            if (quads == null || quads.isEmpty()) {
                continue;
            }

            IntList tintList = layerAcc.cpuc$getTintLayers();
            int[] tints = (tintList != null && !tintList.isEmpty()) ? tintList.toIntArray() : ItemStackRenderState.LayerRenderState.EMPTY_TINTS;
            ItemTransform itemTransform = layerAcc.cpuc$getItemTransform();
            Matrix4f localTransform = layerAcc.cpuc$getLocalTransform();

            // Group quads by texture atlas so each translucent batch uses its exact sprite atlas
            Map<Identifier, List<BakedQuad>> byAtlas = new LinkedHashMap<>();
            for (BakedQuad quad : quads) {
                if (quad == null || quad.materialInfo() == null || quad.materialInfo().sprite() == null) {
                    continue;
                }
                Identifier atlas = quad.materialInfo().sprite().atlasLocation();
                byAtlas.computeIfAbsent(atlas, ignored -> new ArrayList<>()).add(quad);
            }
            if (byAtlas.isEmpty()) {
                continue;
            }

            poseStack.pushPose();
            if (itemTransform != null) {
                itemTransform.apply(leftHand, poseStack.last());
            }
            if (localTransform != null) {
                poseStack.last().mulPose(localTransform);
            }

            for (Map.Entry<Identifier, List<BakedQuad>> entry : byAtlas.entrySet()) {
                Identifier atlas = entry.getKey();
                List<BakedQuad> batch = entry.getValue();
                collector.submitCustomGeometry(
                    poseStack,
                    RenderTypes.itemTranslucent(atlas),
                    (pose, consumer) -> {
                        QuadInstance quadInstance = new QuadInstance();
                        quadInstance.setLightCoords(lightCoords);
                        quadInstance.setOverlayCoords(OverlayTexture.NO_OVERLAY);
                        for (BakedQuad quad : batch) {
                            int baseColor = cpuc$resolveQuadTint(tints, quad.materialInfo());
                            quadInstance.setColor(ColorMath.withAlphaF(baseColor, opacity));
                            consumer.putBakedQuad(pose, quad, quadInstance);
                        }
                    }
                );
            }

            poseStack.popPose();
        }

        poseStack.popPose();
        super.submit(state, poseStack, collector, cameraRenderState);
        ci.cancel();
    }

    @Unique
    private static int cpuc$resolveQuadTint(int[] tints, BakedQuad.MaterialInfo info) {
        if (info == null || !info.isTinted()) {
            return 0xFFFFFFFF;
        }
        int idx = info.tintIndex();
        if (idx < 0 || idx >= tints.length) {
            return 0xFFFFFFFF;
        }
        return tints[idx];
    }
}

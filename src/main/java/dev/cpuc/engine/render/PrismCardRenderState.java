package dev.cpuc.engine.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/**
 * Custom MC 26.2 {@link GuiElementRenderState} for CPUC's seeded procedural crystal-caustic
 * and aurora mist shader used on interactive module cards and the Title Screen backdrop.
 */
public final class PrismCardRenderState implements GuiElementRenderState {
    private static final float AA_PAD = 1.5f;

    private final RenderPipeline pipeline;
    private final TextureSetup textureSetup;
    private final Matrix3x2fc pose;
    private final float x;
    private final float y;
    private final float width;
    private final float height;
    private final CornerRadii radii;
    private final int primaryArgb;
    private final int secondaryRgb;
    private final float packedSeedTime;
    private final float packedInteract;
    private final ScreenRectangle scissorArea;
    private final ScreenRectangle bounds;

    public PrismCardRenderState(
            Matrix3x2fc pose,
            float x,
            float y,
            float width,
            float height,
            CornerRadii radii,
            GlassStyle style,
            float seed,
            float hoverFactor,
            float activeFactor,
            float mouseRelX,
            float mouseRelY,
            float timeSec,
            ScreenRectangle scissorArea
    ) {
        this.pipeline = SdfRenderPipelines.PRISM_CARD;
        this.textureSetup = TextureSetup.noTexture();
        this.pose = new Matrix3x2f(pose);
        this.x = x;
        this.y = y;
        this.width = Math.max(1.0f, width);
        this.height = Math.max(1.0f, height);
        this.radii = radii != null ? radii : CornerRadii.ZERO;

        int intensityByte = GlassPanelRenderState.toByte(style.cardShaderIntensity());
        this.primaryArgb = (intensityByte << 24) | (style.accentPrimary() & 0x00FFFFFF);
        this.secondaryRgb = style.accentSecondary() & 0x00FFFFFF;

        int seedIdx = Math.floorMod(Math.round(Float.isFinite(seed) ? seed * 17.0f : 0.0f), 64);
        float safeTime = Float.isFinite(timeSec) ? timeSec : 0.0f;
        float wrappedTime = ((safeTime % 256.0f) + 256.0f) % 256.0f;
        this.packedSeedTime = seedIdx * 256.0f + wrappedTime;

        int hover6 = to6Bit(GlassPanelRenderState.clamp01(hoverFactor));
        int active6 = to6Bit(GlassPanelRenderState.clamp01(activeFactor));
        int mx6 = to6Bit(GlassPanelRenderState.clamp01((mouseRelX + 0.25f) / 1.5f));
        int my6 = to6Bit(GlassPanelRenderState.clamp01((mouseRelY + 0.25f) / 1.5f));
        this.packedInteract = (float) ((hover6 << 18) | (active6 << 12) | (mx6 << 6) | my6);

        this.scissorArea = scissorArea;
        this.bounds = GlassPanelRenderState.computeBounds(
                x - AA_PAD, y - AA_PAD,
                x + this.width + AA_PAD, y + this.height + AA_PAD,
                this.pose, scissorArea
        );
    }

    @Override
    public void buildVertices(VertexConsumer consumer) {
        float x0 = x - AA_PAD;
        float y0 = y - AA_PAD;
        float x1 = x + width + AA_PAD;
        float y1 = y + height + AA_PAD;

        float lx0 = -AA_PAD;
        float ly0 = -AA_PAD;
        float lx1 = width + AA_PAD;
        float ly1 = height + AA_PAD;

        int uv1x = Math.max(1, Math.min(32767, Math.round(width * 8.0f)));
        int uv1y = Math.max(1, Math.min(32767, Math.round(height * 8.0f)));

        int rTL = GlassPanelRenderState.packRadiusHalfPx(radii.topLeft());
        int rTR = GlassPanelRenderState.packRadiusHalfPx(radii.topRight());
        int rBR = GlassPanelRenderState.packRadiusHalfPx(radii.bottomRight());
        int rBL = GlassPanelRenderState.packRadiusHalfPx(radii.bottomLeft());
        int uv2x = (short) ((rTL & 0xFF) | ((rTR & 0xFF) << 8));
        int uv2y = (short) ((rBR & 0xFF) | ((rBL & 0xFF) << 8));

        float nx = (((secondaryRgb >>> 16) & 0xFF) / 255.0f) * 2.0f - 1.0f;
        float ny = (((secondaryRgb >>> 8) & 0xFF) / 255.0f) * 2.0f - 1.0f;
        float nz = ((secondaryRgb & 0xFF) / 255.0f) * 2.0f - 1.0f;

        emit(consumer, x0, y0, packedSeedTime, primaryArgb, lx0, ly0, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedInteract);
        emit(consumer, x0, y1, packedSeedTime, primaryArgb, lx0, ly1, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedInteract);
        emit(consumer, x1, y1, packedSeedTime, primaryArgb, lx1, ly1, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedInteract);
        emit(consumer, x1, y0, packedSeedTime, primaryArgb, lx1, ly0, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedInteract);
    }

    private void emit(
            VertexConsumer consumer,
            float vx, float vy, float packedZ,
            int argb,
            float lx, float ly,
            int uv1x, int uv1y,
            int uv2x, int uv2y,
            float nx, float ny, float nz,
            float lineWidth
    ) {
        float tx = pose.m00() * vx + pose.m10() * vy + pose.m20();
        float ty = pose.m01() * vx + pose.m11() * vy + pose.m21();
        consumer.addVertex(tx, ty, packedZ)
                .setColor(argb)
                .setUv(lx, ly)
                .setUv1(uv1x, uv1y)
                .setUv2(uv2x, uv2y)
                .setNormal(nx, ny, nz)
                .setLineWidth(lineWidth);
    }

    private static int to6Bit(float v) {
        return Math.max(0, Math.min(63, Math.round(v * 63.0f)));
    }

    @Override
    public RenderPipeline pipeline() {
        return pipeline;
    }

    @Override
    public TextureSetup textureSetup() {
        return textureSetup;
    }

    @Override
    public ScreenRectangle scissorArea() {
        return scissorArea;
    }

    @Override
    public ScreenRectangle bounds() {
        return bounds;
    }
}

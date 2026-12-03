package dev.cpuc.engine.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/**
 * Custom MC 26.2 {@link GuiElementRenderState} for optical-glass SDF panels with
 * Kawase backdrop sampling, per-corner radii, frost micro-grain, directional bevel rim,
 * prismatic sheen, and analytical drop shadow.
 */
public final class GlassPanelRenderState implements GuiElementRenderState {
    private final RenderPipeline pipeline;
    private final TextureSetup textureSetup;
    private final Matrix3x2fc pose;
    private final float x;
    private final float y;
    private final float width;
    private final float height;
    private final CornerRadii radii;
    private final int baseArgb;
    private final int accentRgb;
    private final float shadowOpacity;
    private final float borderOpacity;
    private final float elevation;
    private final float blurStrength;
    private final float grainIntensity;
    private final float accentGlow;
    private final float pad;
    private final ScreenRectangle scissorArea;
    private final ScreenRectangle bounds;

    public GlassPanelRenderState(
            TextureSetup textureSetup,
            Matrix3x2fc pose,
            float x,
            float y,
            float width,
            float height,
            CornerRadii radii,
            GlassStyle style,
            float elevation,
            float accentGlow,
            boolean blurAvailable,
            ScreenRectangle scissorArea
    ) {
        this.pipeline = SdfRenderPipelines.GLASS_PANEL;
        this.textureSetup = textureSetup;
        this.pose = new Matrix3x2f(pose);
        this.x = x;
        this.y = y;
        this.width = Math.max(1.0f, width);
        this.height = Math.max(1.0f, height);
        this.radii = radii != null ? radii : CornerRadii.ZERO;
        this.elevation = clamp01(elevation);
        this.accentGlow = clamp01(accentGlow);
        this.shadowOpacity = clamp01(style.shadowOpacity());
        this.borderOpacity = clamp01(style.borderOpacity());
        this.blurStrength = blurAvailable ? clamp01(style.blurStrength()) : 0.0f;
        this.grainIntensity = Math.max(0.0f, Math.min(0.10f, style.grainIntensity()));

        int alphaByte = toByte(clamp01(style.glassOpacity()));
        this.baseArgb = (alphaByte << 24) | (style.glassBaseColor() & 0x00FFFFFF);
        this.accentRgb = style.accentPrimary() & 0x00FFFFFF;

        float shadowSpread = 5.0f + 13.0f * this.elevation;
        this.pad = this.shadowOpacity > 0.002f ? (float) Math.ceil(shadowSpread + 6.0f) : 2.0f;
        this.scissorArea = scissorArea;
        this.bounds = computeBounds(
                x - pad, y - pad,
                x + this.width + pad, y + this.height + pad,
                this.pose, scissorArea
        );
    }

    @Override
    public void buildVertices(VertexConsumer consumer) {
        float x0 = x - pad;
        float y0 = y - pad;
        float x1 = x + width + pad;
        float y1 = y + height + pad;

        float lx0 = -pad;
        float ly0 = -pad;
        float lx1 = width + pad;
        float ly1 = height + pad;

        int uv1x = Math.max(1, Math.min(32767, Math.round(width * 8.0f)));
        int uv1y = Math.max(1, Math.min(32767, Math.round(height * 8.0f)));

        int rTL = packRadiusHalfPx(radii.topLeft());
        int rTR = packRadiusHalfPx(radii.topRight());
        int rBR = packRadiusHalfPx(radii.bottomRight());
        int rBL = packRadiusHalfPx(radii.bottomLeft());
        int uv2x = (short) ((rTL & 0xFF) | ((rTR & 0xFF) << 8));
        int uv2y = (short) ((rBR & 0xFF) | ((rBL & 0xFF) << 8));

        float nx = (((accentRgb >>> 16) & 0xFF) / 255.0f) * 2.0f - 1.0f;
        float ny = (((accentRgb >>> 8) & 0xFF) / 255.0f) * 2.0f - 1.0f;
        float nz = ((accentRgb & 0xFF) / 255.0f) * 2.0f - 1.0f;

        float packedA = pack3BytesToFloat(toByte(shadowOpacity), toByte(borderOpacity), toByte(elevation));
        float packedB = pack3BytesToFloat(toByte(blurStrength), toByte(grainIntensity * 10.0f), toByte(accentGlow));

        emit(consumer, x0, y0, packedA, baseArgb, lx0, ly0, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedB);
        emit(consumer, x0, y1, packedA, baseArgb, lx0, ly1, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedB);
        emit(consumer, x1, y1, packedA, baseArgb, lx1, ly1, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedB);
        emit(consumer, x1, y0, packedA, baseArgb, lx1, ly0, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, packedB);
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

    static ScreenRectangle computeBounds(
            float x0, float y0, float x1, float y1,
            Matrix3x2fc pose, ScreenRectangle scissorArea
    ) {
        int ix0 = (int) Math.floor(x0);
        int iy0 = (int) Math.floor(y0);
        int ix1 = (int) Math.ceil(x1);
        int iy1 = (int) Math.ceil(y1);
        ScreenRectangle rect = new ScreenRectangle(ix0, iy0, Math.max(1, ix1 - ix0), Math.max(1, iy1 - iy0))
                .transformMaxBounds(pose);
        return scissorArea != null ? scissorArea.intersection(rect) : rect;
    }

    static int packRadiusHalfPx(float radius) {
        return Math.max(0, Math.min(255, Math.round(radius * 2.0f)));
    }

    static int toByte(float v) {
        return Math.max(0, Math.min(255, Math.round(clamp01(v) * 255.0f)));
    }

    static float pack3BytesToFloat(int b2, int b1, int b0) {
        int val = ((b2 & 0xFF) << 16) | ((b1 & 0xFF) << 8) | (b0 & 0xFF);
        return (float) val;
    }

    static float clamp01(float v) {
        if (!Float.isFinite(v)) {
            return 0.0f;
        }
        return v < 0.0f ? 0.0f : Math.min(v, 1.0f);
    }
}

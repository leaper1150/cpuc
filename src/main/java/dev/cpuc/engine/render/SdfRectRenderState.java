package dev.cpuc.engine.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/**
 * Custom MC 26.2 {@link GuiElementRenderState} for anti-aliased SDF primitives:
 * rounded rectangles with borders, horizontal/vertical rounded gradients,
 * chamfered micro-diamonds, and cursor-tracked spotlight borders.
 */
public final class SdfRectRenderState implements GuiElementRenderState {
    public static final int MODE_ROUNDED_RECT = 0;
    public static final int MODE_GRADIENT = 1;
    public static final int MODE_DIAMOND = 2;
    public static final int MODE_SPOTLIGHT_BORDER = 3;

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
    private final int auxByte2;
    private final int auxByte1;
    private final int auxByte0;
    private final int mode;
    private final ScreenRectangle scissorArea;
    private final ScreenRectangle bounds;

    private SdfRectRenderState(
            Matrix3x2fc pose,
            float x,
            float y,
            float width,
            float height,
            CornerRadii radii,
            int primaryArgb,
            int secondaryRgb,
            int auxByte2,
            int auxByte1,
            int auxByte0,
            int mode,
            ScreenRectangle scissorArea
    ) {
        this.pipeline = SdfRenderPipelines.SDF_RECT;
        this.textureSetup = TextureSetup.noTexture();
        this.pose = new Matrix3x2f(pose);
        this.x = x;
        this.y = y;
        this.width = Math.max(0.5f, width);
        this.height = Math.max(0.5f, height);
        this.radii = radii != null ? radii : CornerRadii.ZERO;
        this.primaryArgb = primaryArgb;
        this.secondaryRgb = secondaryRgb & 0x00FFFFFF;
        this.auxByte2 = auxByte2 & 0xFF;
        this.auxByte1 = auxByte1 & 0xFF;
        this.auxByte0 = auxByte0 & 0xFF;
        this.mode = mode;
        this.scissorArea = scissorArea;
        this.bounds = GlassPanelRenderState.computeBounds(
                x - AA_PAD, y - AA_PAD,
                x + this.width + AA_PAD, y + this.height + AA_PAD,
                this.pose, scissorArea
        );
    }

    public static SdfRectRenderState roundedRect(
            Matrix3x2fc pose, float x, float y, float w, float h,
            CornerRadii radii, int fillArgb, int borderArgb, float borderWidth,
            ScreenRectangle scissorArea
    ) {
        int borderAlpha = (borderArgb >>> 24) & 0xFF;
        int bwQuarterPx = Math.max(0, Math.min(255, Math.round(Math.max(0.0f, borderWidth) * 4.0f)));
        return new SdfRectRenderState(
                pose, x, y, w, h, radii,
                fillArgb, borderArgb & 0x00FFFFFF,
                borderAlpha, bwQuarterPx, 0,
                MODE_ROUNDED_RECT, scissorArea
        );
    }

    public static SdfRectRenderState roundedGradient(
            Matrix3x2fc pose, float x, float y, float w, float h,
            CornerRadii radii, int colorStart, int colorEnd, boolean vertical,
            ScreenRectangle scissorArea
    ) {
        int endAlpha = (colorEnd >>> 24) & 0xFF;
        return new SdfRectRenderState(
                pose, x, y, w, h, radii,
                colorStart, colorEnd & 0x00FFFFFF,
                endAlpha, vertical ? 255 : 0, 0,
                MODE_GRADIENT, scissorArea
        );
    }

    public static SdfRectRenderState diamond(
            Matrix3x2fc pose, float cx, float cy, float size, int argb,
            ScreenRectangle scissorArea
    ) {
        float s = Math.max(1.0f, size);
        return new SdfRectRenderState(
                pose, cx - s * 0.5f, cy - s * 0.5f, s, s, CornerRadii.ZERO,
                argb, argb & 0x00FFFFFF,
                40, 0, 0,
                MODE_DIAMOND, scissorArea
        );
    }

    public static SdfRectRenderState spotlightBorder(
            Matrix3x2fc pose, float x, float y, float w, float h,
            CornerRadii radii, float mouseX, float mouseY, int accentArgb, float intensity,
            ScreenRectangle scissorArea
    ) {
        float relX = w > 0.0f ? (mouseX - x) / w : 0.5f;
        float relY = h > 0.0f ? (mouseY - y) / h : 0.5f;
        int mxByte = GlassPanelRenderState.toByte((relX + 0.5f) * 0.5f);
        int myByte = GlassPanelRenderState.toByte((relY + 0.5f) * 0.5f);
        int intByte = GlassPanelRenderState.toByte(intensity);
        return new SdfRectRenderState(
                pose, x, y, w, h, radii,
                accentArgb, accentArgb & 0x00FFFFFF,
                mxByte, myByte, intByte,
                MODE_SPOTLIGHT_BORDER, scissorArea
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

        float packedAux = GlassPanelRenderState.pack3BytesToFloat(auxByte2, auxByte1, auxByte0);
        float modeFloat = (float) mode;

        emit(consumer, x0, y0, packedAux, primaryArgb, lx0, ly0, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, modeFloat);
        emit(consumer, x0, y1, packedAux, primaryArgb, lx0, ly1, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, modeFloat);
        emit(consumer, x1, y1, packedAux, primaryArgb, lx1, ly1, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, modeFloat);
        emit(consumer, x1, y0, packedAux, primaryArgb, lx1, ly0, uv1x, uv1y, uv2x, uv2y, nx, ny, nz, modeFloat);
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
}

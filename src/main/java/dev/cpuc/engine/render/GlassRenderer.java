package dev.cpuc.engine.render;

import com.mojang.blaze3d.textures.GpuTextureView;
import dev.cpuc.engine.asset.AssetOverrideManager;
import dev.cpuc.mixin.GuiGraphicsExtractorAccessor;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;

import java.util.Optional;

/**
 * High-level Prismatic Precision optical-glass & SDF rendering API for Minecraft 26.2.
 * <p>
 * Submits custom {@link GuiElementRenderState} primitives directly into {@link GuiGraphicsExtractor}'s
 * {@code GuiRenderState} while respecting the active 2D pose stack and scissor stack.
 */
public final class GlassRenderer {

    private GlassRenderer() {
    }

    // -------------------------------------------------------------------------
    // Optical-Glass Panels
    // -------------------------------------------------------------------------

    public static void drawGlassPanel(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            GlassStyle style,
            float elevation,
            float accentGlow
    ) {
        if (w <= 0.0f || h <= 0.0f || style == null) {
            return;
        }
        BlurManager blur = BlurManager.getInstance();
        boolean wantBlur = blur.isEnabled() && style.blurStrength() > 0.01f;
        if (wantBlur) {
            blur.captureBackdrop(style.blurStrength());
        }
        boolean blurReady = wantBlur && blur.isBlurReady();
        GpuTextureView view = blur.getBlurredOrFallbackView();
        TextureSetup textureSetup = view != null
                ? TextureSetup.singleTexture(view, blur.getLinearSampler())
                : TextureSetup.noTexture();

        submit(gui, new GlassPanelRenderState(
                textureSetup,
                gui.pose(),
                x, y, w, h,
                radii,
                style,
                elevation,
                accentGlow,
                blurReady,
                peekScissor(gui)
        ));
    }

    public static void drawGlassPanel(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            float radius,
            GlassStyle style
    ) {
        drawGlassPanel(gui, x, y, w, h, CornerRadii.uniform(radius), style, 0.45f, 0.0f);
    }

    public static void drawGlassPanel(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            GlassStyle style
    ) {
        drawGlassPanel(gui, x, y, w, h, CornerRadii.uniform(style.cornerRadius()), style, 0.45f, 0.0f);
    }

    // -------------------------------------------------------------------------
    // SDF Rectangles, Gradients, Diamonds & Spotlight Borders
    // -------------------------------------------------------------------------

    public static void drawRoundedRect(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            int fillArgb,
            int borderArgb,
            float borderWidth
    ) {
        if (w <= 0.0f || h <= 0.0f) {
            return;
        }
        if (((fillArgb >>> 24) & 0xFF) == 0 && (((borderArgb >>> 24) & 0xFF) == 0 || borderWidth <= 0.0f)) {
            return;
        }
        submit(gui, SdfRectRenderState.roundedRect(
                gui.pose(), x, y, w, h, radii, fillArgb, borderArgb, borderWidth, peekScissor(gui)
        ));
    }

    public static void drawRoundedRect(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            float radius,
            int fillArgb
    ) {
        drawRoundedRect(gui, x, y, w, h, CornerRadii.uniform(radius), fillArgb, 0, 0.0f);
    }

    public static void drawRoundedGradient(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            int colorLeft,
            int colorRight
    ) {
        drawRoundedGradient(gui, x, y, w, h, radii, colorLeft, colorRight, false);
    }

    public static void drawRoundedGradient(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            int colorStart,
            int colorEnd,
            boolean vertical
    ) {
        if (w <= 0.0f || h <= 0.0f) {
            return;
        }
        submit(gui, SdfRectRenderState.roundedGradient(
                gui.pose(), x, y, w, h, radii, colorStart, colorEnd, vertical, peekScissor(gui)
        ));
    }

    public static void drawPrismCard(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            GlassStyle style,
            float seed,
            float hoverFactor,
            float activeFactor,
            float mouseRelX,
            float mouseRelY,
            float timeSec
    ) {
        if (w <= 0.0f || h <= 0.0f || style == null) {
            return;
        }
        submit(gui, new PrismCardRenderState(
                gui.pose(), x, y, w, h, radii, style,
                seed, hoverFactor, activeFactor, mouseRelX, mouseRelY, timeSec,
                peekScissor(gui)
        ));
    }

    public static void drawSpotlightBorder(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            float mouseX, float mouseY,
            int accentArgb,
            float intensity
    ) {
        if (w <= 0.0f || h <= 0.0f || intensity <= 0.004f) {
            return;
        }
        submit(gui, SdfRectRenderState.spotlightBorder(
                gui.pose(), x, y, w, h, radii, mouseX, mouseY, accentArgb, intensity, peekScissor(gui)
        ));
    }

    public static void drawDiamondAccent(
            GuiGraphicsExtractor gui,
            float cx, float cy, float size,
            int argb
    ) {
        if (size <= 0.0f || ((argb >>> 24) & 0xFF) == 0) {
            return;
        }
        submit(gui, SdfRectRenderState.diamond(
                gui.pose(), cx, cy, size, argb, peekScissor(gui)
        ));
    }

    public static void drawCircle(
            GuiGraphicsExtractor gui,
            float cx, float cy, float radius,
            int fillArgb, int borderArgb, float borderWidth
    ) {
        float d = radius * 2.0f;
        drawRoundedRect(gui, cx - radius, cy - radius, d, d, CornerRadii.uniform(radius), fillArgb, borderArgb, borderWidth);
    }

    // -------------------------------------------------------------------------
    // High-Craft Interactive Micro-Controls
    // -------------------------------------------------------------------------

    /**
     * Renders an animated optical-glass pill toggle switch.
     * {@code progress} in {@code [0, 1]} smoothly drives both fill color and thumb position.
     */
    public static void drawToggleSwitch(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            float progress,
            GlassStyle style
    ) {
        float t = clamp01(progress);
        CornerRadii pill = CornerRadii.pill(h);

        int trackOff = withAlpha(0xFF1A2236, 0.88f);
        int trackOn = mixArgb(style.accentPrimary(), style.accentSecondary(), 0.25f);
        int trackFill = mixArgb(trackOff, trackOn, t);
        int borderCol = mixArgb(withAlpha(0xFFFFFFFF, 0.16f), withAlpha(style.accentPrimary(), 0.85f), t);

        drawRoundedRect(gui, x, y, w, h, pill, trackFill, borderCol, 1.0f);

        // Luminous inner gradient when active
        if (t > 0.05f) {
            int gradL = withAlpha(style.accentPrimary(), t * 0.92f);
            int gradR = withAlpha(style.accentSecondary(), t * 0.88f);
            drawRoundedGradient(gui, x + 1.0f, y + 1.0f, Math.max(1.0f, w - 2.0f), Math.max(1.0f, h - 2.0f),
                    CornerRadii.pill(h - 2.0f), gradL, gradR);
        }

        // Thumb with subtle stretch during mid-transition
        float pad = Math.max(2.0f, h * 0.15f);
        float thumbD = Math.max(4.0f, h - pad * 2.0f);
        float stretch = (float) Math.sin(t * Math.PI) * Math.min(3.0f, w * 0.08f);
        float thumbW = thumbD + stretch;
        float travel = Math.max(0.0f, w - pad * 2.0f - thumbW);
        float thumbX = x + pad + travel * t;
        float thumbY = y + pad;

        // Soft thumb drop halo
        drawRoundedRect(gui, thumbX, thumbY + 0.75f, thumbW, thumbD, CornerRadii.pill(thumbD),
                withAlpha(0xFF050811, 0.45f), 0, 0.0f);
        // Crisp alabaster thumb
        int thumbCol = mixArgb(0xFFCBD5E1, 0xFFF8FAFC, t);
        drawRoundedRect(gui, thumbX, thumbY, thumbW, thumbD, CornerRadii.pill(thumbD),
                thumbCol, withAlpha(0xFFFFFFFF, 0.65f), 0.75f);
    }

    /**
     * Renders a sleek precision slider with gradient active track and glowing diamond-core knob.
     */
    public static void drawSlider(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            float normalizedValue,
            boolean hovered,
            GlassStyle style
    ) {
        float t = clamp01(normalizedValue);
        float trackH = Math.max(3.5f, Math.min(5.0f, h * 0.34f));
        float trackY = y + (h - trackH) * 0.5f;
        CornerRadii trackRadii = CornerRadii.pill(trackH);

        // Track background
        int bgCol = withAlpha(0xFF151C2E, 0.90f);
        int bgBorder = withAlpha(0xFFFFFFFF, hovered ? 0.22f : 0.11f);
        drawRoundedRect(gui, x, trackY, w, trackH, trackRadii, bgCol, bgBorder, 0.75f);

        // Filled active track
        float fillW = Math.max(trackH, w * t);
        if (t > 0.002f) {
            drawRoundedGradient(gui, x, trackY, Math.min(w, fillW), trackH, trackRadii,
                    style.accentPrimary(), style.accentSecondary());
        }

        // Precision thumb knob
        float knobR = hovered ? Math.max(5.2f, h * 0.42f) : Math.max(4.4f, h * 0.35f);
        float knobX = x + knobR + (Math.max(0.0f, w - knobR * 2.0f)) * t;
        float knobY = y + h * 0.5f;

        if (hovered) {
            drawCircle(gui, knobX, knobY, knobR + 2.5f, withAlpha(style.accentPrimary(), 0.24f), 0, 0.0f);
        }
        drawCircle(gui, knobX, knobY, knobR, 0xFFF8FAFC, style.accentPrimary(), 1.25f);
        drawDiamondAccent(gui, knobX, knobY, knobR * 0.85f, style.accentPrimary());
    }

    /**
     * Renders an anti-aliased pill progress bar with horizontal gradient fill.
     */
    public static void drawProgressBar(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            float progress,
            int colorStart,
            int colorEnd,
            int bgArgb
    ) {
        if (w <= 0.0f || h <= 0.0f) {
            return;
        }
        float t = clamp01(progress);
        CornerRadii pill = CornerRadii.pill(h);
        drawRoundedRect(gui, x, y, w, h, pill, bgArgb, withAlpha(0xFFFFFFFF, 0.10f), 0.75f);

        float fillW = w * t;
        if (fillW > 0.75f) {
            float effW = Math.max(Math.min(w, h), fillW);
            drawRoundedGradient(gui, x, y, Math.min(w, effW), h, pill, colorStart, colorEnd);
        }
    }

    // -------------------------------------------------------------------------
    // Procedural Vector/SDF Iconography (with PNG Override Hot-Swap)
    // -------------------------------------------------------------------------

    public static void drawProceduralIcon(
            GuiGraphicsExtractor gui,
            IconId icon,
            float x, float y, float size,
            int argb
    ) {
        if (icon == null || size <= 0.0f || ((argb >>> 24) & 0xFF) == 0) {
            return;
        }

        // Check user hot-swap PNG override first
        Optional<AssetOverrideManager.LoadedAsset> override = AssetOverrideManager.getInstance().getIcon(icon.overrideKey());
        if (override.isPresent()) {
            AssetOverrideManager.LoadedAsset asset = override.get();
            int ix = Math.round(x);
            int iy = Math.round(y);
            int is = Math.max(1, Math.round(size));
            gui.blit(RenderPipelines.GUI_TEXTURED, asset.textureId(),
                    ix, iy, 0.0f, 0.0f, is, is, asset.width(), asset.height(), asset.width(), asset.height(), argb);
            return;
        }

        float cx = x + size * 0.5f;
        float cy = y + size * 0.5f;
        float s = size;
        float st = Math.max(1.15f, s * 0.11f); // crisp vector stroke thickness
        int soft = withAlpha(argb, ((argb >>> 24) & 0xFF) / 255.0f * 0.35f);

        switch (icon) {
            case HUD -> {
                // 4-quadrant tactical HUD grid
                float g = s * 0.12f;
                float bw = (s - g * 3.0f) * 0.5f;
                float r = Math.max(1.2f, s * 0.10f);
                drawRoundedRect(gui, x + g, y + g, bw, bw, r, argb);
                drawRoundedRect(gui, x + g * 2 + bw, y + g, bw, bw * 0.65f, r, soft);
                drawRoundedRect(gui, x + g, y + g * 2 + bw, bw * 0.65f, bw, r, soft);
                drawRoundedRect(gui, x + g * 2 + bw, y + g * 2 + bw * 0.65f, bw, bw * 1.35f, r, argb);
            }
            case COMBAT -> {
                // Crosshair / blade prism
                drawCircle(gui, cx, cy, s * 0.36f, 0, argb, st);
                drawRoundedRect(gui, cx - st * 0.5f, y + s * 0.06f, st, s * 0.24f, st * 0.5f, argb);
                drawRoundedRect(gui, cx - st * 0.5f, y + s * 0.70f, st, s * 0.24f, st * 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.06f, cy - st * 0.5f, s * 0.24f, st, st * 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.70f, cy - st * 0.5f, s * 0.24f, st, st * 0.5f, argb);
                drawDiamondAccent(gui, cx, cy, s * 0.26f, argb);
            }
            case VISUALS -> {
                // Layered prism lenses
                drawRoundedRect(gui, x + s * 0.12f, y + s * 0.22f, s * 0.56f, s * 0.56f,
                        CornerRadii.uniform(s * 0.14f), soft, argb, st);
                drawRoundedRect(gui, x + s * 0.32f, y + s * 0.12f, s * 0.56f, s * 0.56f,
                        CornerRadii.uniform(s * 0.14f), 0, argb, st);
                drawDiamondAccent(gui, cx + s * 0.10f, cy - s * 0.10f, s * 0.22f, argb);
            }
            case CLARITY -> {
                // Sparkle clarity diamond + orbital dots
                drawDiamondAccent(gui, cx, cy, s * 0.56f, argb);
                drawCircle(gui, x + s * 0.22f, y + s * 0.24f, st * 0.75f, argb, 0, 0);
                drawCircle(gui, x + s * 0.78f, y + s * 0.76f, st * 0.75f, argb, 0, 0);
                drawCircle(gui, x + s * 0.78f, y + s * 0.24f, st * 0.55f, soft, 0, 0);
            }
            case ANIMATIONS -> {
                // Motion trail circles
                drawCircle(gui, x + s * 0.25f, cy + s * 0.08f, s * 0.12f, soft, 0, 0);
                drawCircle(gui, x + s * 0.46f, cy, s * 0.16f, withAlpha(argb, 0.65f), 0, 0);
                drawCircle(gui, x + s * 0.72f, cy - s * 0.08f, s * 0.22f, argb, 0, 0);
            }
            case CAMERA -> {
                // Viewfinder body + lens
                drawRoundedRect(gui, x + s * 0.10f, y + s * 0.26f, s * 0.80f, s * 0.54f,
                        CornerRadii.uniform(s * 0.14f), 0, argb, st);
                drawRoundedRect(gui, x + s * 0.32f, y + s * 0.15f, s * 0.36f, s * 0.14f,
                        CornerRadii.topOnly(s * 0.07f), argb, 0, 0);
                drawCircle(gui, cx, y + s * 0.53f, s * 0.16f, soft, argb, st);
            }
            case CHAT -> {
                // Speech bubble + tail diamond
                drawRoundedRect(gui, x + s * 0.10f, y + s * 0.14f, s * 0.80f, s * 0.56f,
                        CornerRadii.uniform(s * 0.16f), 0, argb, st);
                drawRoundedRect(gui, x + s * 0.26f, y + s * 0.33f, s * 0.48f, st, st * 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.26f, y + s * 0.49f, s * 0.32f, st, st * 0.5f, soft);
                drawDiamondAccent(gui, x + s * 0.30f, y + s * 0.74f, s * 0.22f, argb);
            }
            case SYSTEM -> {
                // Terminal / processor chip
                drawRoundedRect(gui, x + s * 0.20f, y + s * 0.20f, s * 0.60f, s * 0.60f,
                        CornerRadii.uniform(s * 0.12f), soft, argb, st);
                drawRoundedRect(gui, x + s * 0.36f, y + s * 0.36f, s * 0.28f, s * 0.28f, s * 0.06f, argb);
                // Pins
                drawRoundedRect(gui, x + s * 0.34f, y + s * 0.07f, st, s * 0.13f, 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.60f, y + s * 0.07f, st, s * 0.13f, 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.34f, y + s * 0.80f, st, s * 0.13f, 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.60f, y + s * 0.80f, st, s * 0.13f, 0.5f, argb);
            }
            case KEYBINDS -> {
                // Keycap outline + center key glyph
                drawRoundedRect(gui, x + s * 0.12f, y + s * 0.16f, s * 0.76f, s * 0.68f,
                        CornerRadii.uniform(s * 0.16f), soft, argb, st);
                drawRoundedRect(gui, x + s * 0.28f, y + s * 0.36f, s * 0.44f, st * 1.1f, st * 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.36f, y + s * 0.56f, s * 0.28f, st * 1.1f, st * 0.5f, argb);
            }
            case PROFILES -> {
                // Stacked profile cards
                drawRoundedRect(gui, x + s * 0.14f, y + s * 0.14f, s * 0.72f, s * 0.20f, s * 0.08f, argb);
                drawRoundedRect(gui, x + s * 0.14f, y + s * 0.41f, s * 0.72f, s * 0.20f, s * 0.08f, withAlpha(argb, 0.70f));
                drawRoundedRect(gui, x + s * 0.14f, y + s * 0.68f, s * 0.52f, s * 0.20f, s * 0.08f, soft);
            }
            case THEME -> {
                // Palette ring + 3 accent droplets
                drawCircle(gui, cx, cy, s * 0.38f, 0, argb, st);
                drawCircle(gui, cx - s * 0.13f, cy - s * 0.11f, s * 0.09f, argb, 0, 0);
                drawCircle(gui, cx + s * 0.14f, cy - s * 0.09f, s * 0.09f, argb, 0, 0);
                drawCircle(gui, cx, cy + s * 0.14f, s * 0.10f, soft, argb, st * 0.7f);
            }
            case SEARCH -> {
                // Magnifying lens + angled handle
                drawCircle(gui, x + s * 0.43f, y + s * 0.43f, s * 0.27f, 0, argb, st);
                drawLineApprox(gui, x + s * 0.62f, y + s * 0.62f, x + s * 0.86f, y + s * 0.86f, st * 1.15f, argb);
            }
            case GEAR -> {
                // Precision mechanical ring + 4 cardinal teeth
                drawCircle(gui, cx, cy, s * 0.28f, 0, argb, st * 1.15f);
                drawCircle(gui, cx, cy, s * 0.10f, argb, 0, 0);
                drawRoundedRect(gui, cx - st * 0.65f, y + s * 0.06f, st * 1.3f, s * 0.18f, 0.7f, argb);
                drawRoundedRect(gui, cx - st * 0.65f, y + s * 0.76f, st * 1.3f, s * 0.18f, 0.7f, argb);
                drawRoundedRect(gui, x + s * 0.06f, cy - st * 0.65f, s * 0.18f, st * 1.3f, 0.7f, argb);
                drawRoundedRect(gui, x + s * 0.76f, cy - st * 0.65f, s * 0.18f, st * 1.3f, 0.7f, argb);
            }
            case LOCK -> {
                // Shackle arch + lock body
                drawRoundedRect(gui, x + s * 0.30f, y + s * 0.12f, s * 0.40f, s * 0.36f,
                        CornerRadii.topOnly(s * 0.20f), 0, argb, st);
                drawRoundedRect(gui, x + s * 0.18f, y + s * 0.42f, s * 0.64f, s * 0.46f,
                        CornerRadii.uniform(s * 0.12f), argb, 0, 0);
                drawCircle(gui, cx, y + s * 0.64f, s * 0.07f, 0xFF0C101C, 0, 0);
            }
            case RESET -> {
                // Circular refresh arc + arrow diamond
                drawCircle(gui, cx, cy, s * 0.34f, 0, argb, st);
                drawRoundedRect(gui, x + s * 0.54f, y + s * 0.06f, s * 0.36f, s * 0.30f, 0, 0x00000000);
                drawDiamondAccent(gui, x + s * 0.74f, y + s * 0.28f, s * 0.26f, argb);
            }
            case CLOSE -> {
                // Crisp X cross
                drawLineApprox(gui, x + s * 0.22f, y + s * 0.22f, x + s * 0.78f, y + s * 0.78f, st, argb);
                drawLineApprox(gui, x + s * 0.78f, y + s * 0.22f, x + s * 0.22f, y + s * 0.78f, st, argb);
            }
            case PIN -> {
                // Pushpin head + needle
                drawRoundedRect(gui, x + s * 0.26f, y + s * 0.14f, s * 0.48f, s * 0.22f, s * 0.08f, argb);
                drawRoundedRect(gui, x + s * 0.36f, y + s * 0.34f, s * 0.28f, s * 0.24f, s * 0.05f, argb);
                drawRoundedRect(gui, cx - st * 0.5f, y + s * 0.56f, st, s * 0.32f, st * 0.5f, argb);
            }
            case SHIELD -> {
                // Armored shield silhouette
                drawRoundedRect(gui, x + s * 0.18f, y + s * 0.12f, s * 0.64f, s * 0.56f,
                        new CornerRadii(s * 0.10f, s * 0.10f, s * 0.30f, s * 0.30f), soft, argb, st);
                drawDiamondAccent(gui, cx, y + s * 0.66f, s * 0.44f, argb);
            }
            case CRYSTAL -> {
                // End Crystal dual-nested prismatic diamond
                drawDiamondAccent(gui, cx, cy, s * 0.84f, soft);
                drawDiamondAccent(gui, cx, cy, s * 0.56f, argb);
                drawDiamondAccent(gui, cx, cy, s * 0.24f, 0xFFF8FAFC);
            }
            case EYE -> {
                // Optical eye oval + iris
                drawRoundedRect(gui, x + s * 0.08f, y + s * 0.26f, s * 0.84f, s * 0.48f,
                        CornerRadii.uniform(s * 0.24f), 0, argb, st);
                drawCircle(gui, cx, cy, s * 0.15f, argb, 0, 0);
            }
            case SUN -> {
                // Luminous sun core + 4 rays
                drawCircle(gui, cx, cy, s * 0.22f, argb, 0, 0);
                drawRoundedRect(gui, cx - st * 0.5f, y + s * 0.06f, st, s * 0.16f, st * 0.5f, argb);
                drawRoundedRect(gui, cx - st * 0.5f, y + s * 0.78f, st, s * 0.16f, st * 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.06f, cy - st * 0.5f, s * 0.16f, st, st * 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.78f, cy - st * 0.5f, s * 0.16f, st, st * 0.5f, argb);
            }
            case SOUND -> {
                // Speaker cone + twin wave bars
                drawRoundedRect(gui, x + s * 0.12f, y + s * 0.36f, s * 0.22f, s * 0.28f, s * 0.06f, argb);
                drawDiamondAccent(gui, x + s * 0.38f, cy, s * 0.42f, argb);
                drawRoundedRect(gui, x + s * 0.66f, y + s * 0.32f, st, s * 0.36f, st * 0.5f, argb);
                drawRoundedRect(gui, x + s * 0.80f, y + s * 0.22f, st, s * 0.56f, st * 0.5f, soft);
            }
        }
    }

    /**
     * Renders CPUC's signature geometric faceted crystal monogram centered at {@code (cx, cy)},
     * or automatically draws the user's {@code config/cpuc/assets/logo.png} override if present.
     */
    public static void drawCpucMonogram(
            GuiGraphicsExtractor gui,
            float cx, float cy, float size,
            GlassStyle style
    ) {
        if (size <= 0.0f) {
            return;
        }
        Optional<AssetOverrideManager.LoadedAsset> logoOverride = AssetOverrideManager.getInstance().getLogo();
        if (logoOverride.isPresent()) {
            AssetOverrideManager.LoadedAsset asset = logoOverride.get();
            int is = Math.max(1, Math.round(size));
            int ix = Math.round(cx - size * 0.5f);
            int iy = Math.round(cy - size * 0.5f);
            gui.blit(RenderPipelines.GUI_TEXTURED, asset.textureId(),
                    ix, iy, 0.0f, 0.0f, is, is, asset.width(), asset.height(), asset.width(), asset.height(), 0xFFFFFFFF);
            return;
        }

        GlassStyle s = style != null ? style : GlassStyle.PRISM_DEFAULT;
        // Outer luminous atmospheric halo
        drawDiamondAccent(gui, cx, cy, size * 1.08f, withAlpha(s.accentPrimary(), 0.20f));
        // Primary crystal body
        drawDiamondAccent(gui, cx, cy, size * 0.94f, s.accentPrimary());
        // Secondary violet offset facet for prismatic depth
        drawDiamondAccent(gui, cx + size * 0.05f, cy + size * 0.04f, size * 0.72f, withAlpha(s.accentSecondary(), 0.88f));
        // Obsidian inner prism chamber
        drawDiamondAccent(gui, cx, cy, size * 0.52f, withAlpha(s.glassBaseColor(), 0.95f));
        // Luminous white-cyan crystal core
        drawDiamondAccent(gui, cx, cy, size * 0.26f, 0xFFF8FAFC);
        // Subtle specular top-left pinpoint
        drawCircle(gui, cx - size * 0.16f, cy - size * 0.16f, Math.max(1.0f, size * 0.055f),
                withAlpha(0xFFFFFFFF, 0.85f), 0, 0.0f);
    }

    // -------------------------------------------------------------------------
    // Internal Helpers
    // -------------------------------------------------------------------------

    private static void drawLineApprox(
            GuiGraphicsExtractor gui,
            float x0, float y0, float x1, float y1,
            float thickness,
            int argb
    ) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.001f) {
            return;
        }
        int steps = Math.max(4, (int) Math.ceil(len / Math.max(0.8f, thickness * 0.45f)));
        float r = thickness * 0.5f;
        for (int i = 0; i <= steps; i++) {
            float t = (float) i / steps;
            float px = x0 + dx * t;
            float py = y0 + dy * t;
            drawCircle(gui, px, py, r, argb, 0, 0.0f);
        }
    }

    private static void submit(GuiGraphicsExtractor gui, GuiElementRenderState state) {
        ((GuiGraphicsExtractorAccessor) gui).getGuiRenderState().addGuiElement(state);
    }

    private static ScreenRectangle peekScissor(GuiGraphicsExtractor gui) {
        return ((GuiGraphicsExtractorAccessor) gui).getScissorStack().peek();
    }

    private static float clamp01(float v) {
        if (!Float.isFinite(v)) {
            return 0.0f;
        }
        return v < 0.0f ? 0.0f : Math.min(v, 1.0f);
    }

    public static int withAlpha(int argb, float alpha01) {
        int a = Math.max(0, Math.min(255, Math.round(clamp01(alpha01) * 255.0f)));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    public static int mixArgb(int c0, int c1, float t) {
        float f = clamp01(t);
        int a = Math.round(((c0 >>> 24) & 0xFF) + (((c1 >>> 24) & 0xFF) - ((c0 >>> 24) & 0xFF)) * f);
        int r = Math.round(((c0 >>> 16) & 0xFF) + (((c1 >>> 16) & 0xFF) - ((c0 >>> 16) & 0xFF)) * f);
        int g = Math.round(((c0 >>> 8) & 0xFF) + (((c1 >>> 8) & 0xFF) - ((c0 >>> 8) & 0xFF)) * f);
        int b = Math.round((c0 & 0xFF) + ((c1 & 0xFF) - (c0 & 0xFF)) * f);
        return ((a & 0xFF) << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }
}

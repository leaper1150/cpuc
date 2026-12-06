package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.IconId;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Skippable first-boot Prismatic Precision walkthrough overlay for CPUC.
 * Shown automatically once on first launch over {@link CpucTitleScreen} (and replayable anytime),
 * persisting completion in {@code state.json}.
 */
public final class CpucTutorialOverlay {
    private record Step(String kicker, String title, String summary, String[] bullets) {
    }

    private static final List<Step> STEPS = List.of(
        new Step(
            "STEP 1 OF 4 // QUICK START",
            "Welcome to CPUC",
            "100% legit frosted-glass Crystal PvP utility client for Minecraft 26.2.",
            new String[]{
                "Press [RSHIFT] to open ClickGUI & [RCTRL] to drag/resize HUD widgets.",
                "Use [TAB] & Arrow Keys to navigate every CPUC menu without a mouse.",
                "Clean PvP defaults applied: Damage Tilt 0%, FOV Effects 20%, View Bobbing OFF."
            }
        ),
        new Step(
            "STEP 2 OF 4 // VISUAL KEYBOARD",
            "Vanilla & Multi-Action Keybinds",
            "Rebind Minecraft controls and CPUC modules from one interactive keyboard.",
            new String[]{
                "Open ClickGUI → Keybinds and click any key or mouse button (LMB–MB5).",
                "Click [+ Add Action] → [Vanilla Key] to bind keys like X → Hotbar Slot 9.",
                "Stack multiple CPUC modules, themes, or drills onto a single keybind."
            }
        ),
        new Step(
            "STEP 3 OF 4 // SERVERS & PRACTICE ARENA",
            "Jump Straight Into PvP",
            "Curated competitive servers + a 1-click indestructible Obsidian practice world.",
            new String[]{
                "Multiplayer opens on Featured PvP first and remembers your last used tab.",
                "Click Singleplayer → ⚡ CPvP Practice to enter the walled Obsidian duel box.",
                "Auto-Restock only stocks your main inventory while alive & restores hotbar on death."
            }
        ),
        new Step(
            "STEP 4 OF 4 // TRAINING LAB",
            "Quick Anchoring & Double-Handing",
            "Focused 2-mode training designed for real Crystal PvP muscle memory.",
            new String[]{
                "Quick Anchoring tracks free-flow Place → Charge → Detonate ms + wasted glowstone.",
                "Quick Toteming pops your offhand Totem + rapid Double-Hand follow-up pops.",
                "Target Bot strafes, jumps & rushes in — or switch to Stand for hit-crystal physics."
            }
        )
    );

    private boolean visible = false;
    private int stepIndex = 0;
    private final SpringFloat openSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    // Cached interactive rects
    private float cardX, cardY, cardW, cardH;
    private float skipX, skipY, skipW, skipH;
    private float backX, backY, backW, backH;
    private float nextX, nextY, nextW, nextH;

    public boolean isVisible() {
        return visible;
    }

    public boolean isRendering() {
        return visible || openSpring.getValue() > 0.02f;
    }

    public int getStepIndex() {
        return stepIndex;
    }

    public int getStepCount() {
        return STEPS.size();
    }

    public void open() {
        this.visible = true;
        this.stepIndex = 0;
        this.openSpring.snapTo(0.0f);
        this.openSpring.setTarget(1.0f);
    }

    public void dismiss(boolean markCompleted) {
        this.visible = false;
        this.openSpring.setTarget(0.0f);
        if (markCompleted) {
            CpucClient client = CpucClient.getInstance();
            if (client != null && client.profileManager() != null) {
                client.profileManager().getState().setFirstBootTutorialDone(true);
                try {
                    client.profileManager().saveState();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public void nextStep() {
        if (stepIndex + 1 < STEPS.size()) {
            stepIndex++;
            CpucClient.getInstance().playTactileClick(1.24f);
        } else {
            CpucClient.getInstance().playTactileClick(1.32f);
            dismiss(true);
        }
    }

    public void prevStep() {
        if (stepIndex > 0) {
            stepIndex--;
            CpucClient.getInstance().playTactileClick(1.05f);
        }
    }

    public void render(
        GuiGraphicsExtractor gui,
        int screenW, int screenH,
        int mouseX, int mouseY,
        float dt,
        Theme theme, GlassStyle style
    ) {
        openSpring.setTarget(visible ? 1.0f : 0.0f);
        float t = ColorMath.clamp(openSpring.update(dt), 0.0f, 1.0f);
        if (t <= 0.015f) {
            return;
        }

        // Dimmed glass backdrop veil
        gui.fill(0, 0, screenW, screenH, ColorMath.withAlphaF(0xFF04070F, 0.72f * t));

        cardW = Math.min(448.0f, Math.max(300.0f, screenW - 44.0f));
        cardH = Math.min(278.0f, Math.max(236.0f, screenH - 56.0f));
        cardX = (screenW - cardW) * 0.5f;
        cardY = (screenH - cardH) * 0.5f + (1.0f - t) * 14.0f;

        CornerRadii radii = CornerRadii.uniform(Math.max(12.0f, theme.cornerRadius() + 2.0f));
        GlassRenderer.drawGlassPanel(gui, cardX, cardY, cardW, cardH, radii,
            style.withGlassOpacity(style.glassOpacity() * t), 0.70f, 0.35f * t);
        GlassRenderer.drawRoundedRect(
            gui, cardX, cardY, cardW, cardH, radii,
            ColorMath.withAlphaF(theme.glassBaseColor(), 0.76f * t),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.52f * t), 1.15f
        );
        GlassRenderer.drawRoundedGradient(
            gui, cardX + 1.0f, cardY + 1.0f, cardW - 2.0f, 54.0f,
            CornerRadii.topOnly(Math.max(10.0f, radii.topLeft() - 1.0f)),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.16f * t),
            0x00000000,
            true
        );

        Step step = STEPS.get(Math.max(0, Math.min(STEPS.size() - 1, stepIndex)));
        float pad = 18.0f;
        float contentX = cardX + pad;
        float contentW = cardW - pad * 2.0f;

        // Top-right Skip pill (always visible & one click away)
        skipW = 58.0f;
        skipH = 20.0f;
        skipX = cardX + cardW - pad - skipW;
        skipY = cardY + 14.0f;
        boolean hoverSkip = visible && UiDraw.isInside(mouseX, mouseY, skipX, skipY, skipW, skipH);
        UiDraw.drawGlassButton(gui, skipX, skipY, skipW, skipH, "Skip", null,
            hoverSkip, false, false, mouseX, mouseY, theme, style);

        // Kicker + Title + Subtitle
        CpucFonts.drawKicker(gui, step.kicker(), contentX, cardY + 18.0f,
            ColorMath.withAlphaF(theme.accentPrimary(), t), 0.68f);
        CpucFonts.drawScaled(gui, CpucFonts.Face.DISPLAY_BOLD, step.title(),
            contentX, cardY + 32.0f, 1.32f, ColorMath.withAlphaF(theme.textPrimary(), t), false);

        List<String> summaryLines = wrap(step.summary(), contentW / 0.86f, 2);
        float y = cardY + 56.0f;
        for (String line : summaryLines) {
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI, line,
                contentX, y, 0.86f, ColorMath.withAlphaF(theme.textSecondary(), t), false);
            y += 12.0f;
        }
        y += 8.0f;

        // Bullet cards
        CornerRadii bRad = CornerRadii.uniform(7.0f);
        for (String bullet : step.bullets()) {
            List<String> lines = wrap(bullet, (contentW - 26.0f) / 0.82f, 2);
            float bh = Math.max(24.0f, lines.size() * 11.0f + 12.0f);
            GlassRenderer.drawRoundedRect(
                gui, contentX, y, contentW, bh, bRad,
                ColorMath.withAlphaF(0xFF070B14, 0.62f * t),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.10f * t), 0.8f
            );
            GlassRenderer.drawDiamondAccent(
                gui, contentX + 10.0f, y + bh * 0.5f, 4.4f,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.90f * t)
            );
            float ly = y + (bh - lines.size() * 11.0f) * 0.5f + 1.0f;
            for (String l : lines) {
                CpucFonts.drawScaled(gui, CpucFonts.Face.UI, l,
                    contentX + 20.0f, ly, 0.82f, ColorMath.withAlphaF(theme.textPrimary(), 0.95f * t), false);
                ly += 11.0f;
            }
            y += bh + 6.0f;
        }

        // Bottom navigation bar: Step dots on left, [Back] + [Next / Get Started] on right
        float footerY = cardY + cardH - 36.0f;
        float dotX = contentX;
        for (int i = 0; i < STEPS.size(); i++) {
            boolean active = i == stepIndex;
            float dw = active ? 20.0f : 7.0f;
            GlassRenderer.drawRoundedRect(
                gui, dotX, footerY + 8.0f, dw, 5.0f, 2.5f,
                active
                    ? ColorMath.withAlphaF(theme.accentPrimary(), t)
                    : ColorMath.withAlphaF(0xFFFFFFFF, 0.22f * t)
            );
            dotX += dw + 5.0f;
        }

        nextH = 24.0f;
        nextW = stepIndex == STEPS.size() - 1 ? 98.0f : 76.0f;
        nextX = cardX + cardW - pad - nextW;
        nextY = footerY;
        boolean hoverNext = visible && UiDraw.isInside(mouseX, mouseY, nextX, nextY, nextW, nextH);
        String nextLabel = stepIndex == STEPS.size() - 1 ? "Get Started" : "Next →";
        UiDraw.drawGlassButton(gui, nextX, nextY, nextW, nextH, nextLabel, null,
            hoverNext, true, false, mouseX, mouseY, theme, style);

        backW = 64.0f;
        backH = 24.0f;
        backX = nextX - backW - 8.0f;
        backY = footerY;
        if (stepIndex > 0) {
            boolean hoverBack = visible && UiDraw.isInside(mouseX, mouseY, backX, backY, backW, backH);
            UiDraw.drawGlassButton(gui, backX, backY, backW, backH, "← Back", null,
                hoverBack, false, false, mouseX, mouseY, theme, style);
        }
    }

    public boolean mouseClicked(MouseButtonEvent event) {
        if (!visible || event.button() != 0) {
            return visible;
        }
        double mx = event.x();
        double my = event.y();

        if (UiDraw.isInside(mx, my, skipX, skipY, skipW, skipH)) {
            CpucClient.getInstance().playTactileClick(0.96f);
            dismiss(true);
            return true;
        }
        if (UiDraw.isInside(mx, my, nextX, nextY, nextW, nextH)) {
            nextStep();
            return true;
        }
        if (stepIndex > 0 && UiDraw.isInside(mx, my, backX, backY, backW, backH)) {
            prevStep();
            return true;
        }
        // Swallow clicks inside the backdrop while tutorial is active
        return true;
    }

    public boolean keyPressed(KeyEvent event) {
        if (!visible) {
            return false;
        }
        int key = event.key();
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            CpucClient.getInstance().playTactileClick(0.96f);
            dismiss(true);
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) {
            nextStep();
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT) {
            prevStep();
            return true;
        }
        return true;
    }

    private static List<String> wrap(String text, float maxW, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        String[] words = text.split(" ");
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String candidate = cur.isEmpty() ? w : (cur + " " + w);
            if (CpucFonts.width(CpucFonts.Face.UI, candidate) <= maxW || cur.isEmpty()) {
                cur.setLength(0);
                cur.append(candidate);
            } else {
                out.add(cur.toString());
                if (out.size() >= maxLines) {
                    return out;
                }
                cur.setLength(0);
                cur.append(w);
            }
        }
        if (!cur.isEmpty() && out.size() < maxLines) {
            out.add(cur.toString());
        }
        return out;
    }
}

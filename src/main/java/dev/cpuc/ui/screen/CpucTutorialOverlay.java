package dev.cpuc.ui.screen;

import dev.cpuc.CpucClient;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import dev.cpuc.ui.component.UiDraw;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Player-friendly, spacious, skippable first-boot walkthrough for CPUC.
 * Uses large keycap badges, clear plain-English explanations, and generous spacing
 * so new players immediately understand how to set up keys, HUD, camera tools, and CPvP training.
 */
public final class CpucTutorialOverlay {
    private record InfoCard(String badge, String heading, String body, int accentOverride) {
    }

    private record Page(
        String tabLabel,
        String title,
        String intro,
        List<InfoCard> cards,
        String footerNote
    ) {
    }

    private static final List<Page> PAGES = List.of(
        new Page(
            "START",
            "Welcome to CPUC!",
            "Everything is already set up for Crystal PvP. Here are the 3 keys you'll use most:",
            List.of(
                new InfoCard("RSHIFT", "Open the Mod Menu",
                    "Turn mods on or off, customize your crosshair, switch themes, or launch training.", 0),
                new InfoCard("RCTRL", "Move & Resize Your HUD",
                    "Drag Totems, Armor, Saturation & Keystrokes anywhere on screen and drag corners to resize.", 0),
                new InfoCard("TAB", "Navigate Without a Mouse",
                    "Use Tab, Arrow Keys, and Enter to move through every CPUC menu hands-free.", 0)
            ),
            "We also turned off Damage Tilt & View Bobbing and lowered FOV Effects so your aim stays smooth."
        ),
        new Page(
            "KEYS",
            "Set Up Your Keybinds Visually",
            "Rebind normal Minecraft controls (like X → Hotbar Slot 9) or stack multiple mods onto one key:",
            List.of(
                new InfoCard("STEP 1", "Pick Any Key or Mouse Button",
                    "Open Mod Menu (RSHIFT) → Keybinds, then click any key on the keyboard or MB4 / MB5.", 0),
                new InfoCard("STEP 2", "Rebind Minecraft Controls",
                    "Click [+ Add Action] → [Vanilla Key] to bind Hotbar Slots 1–9, Swap Offhand, Sprint, or Drop.", UiDraw.COLOR_AMBER),
                new InfoCard("STEP 3", "Or Stack Multi-Action Binds",
                    "Bind one key to toggle several mods, swap themes, or start a training drill all at once.", 0xFF22D3EE)
            ),
            "You can also click [×] on any bound row to unbind a vanilla key cleanly."
        ),
        new Page(
            "FIGHT",
            "Camera & Movement Helpers",
            "Built-in legit PvP movement and awareness tools — ready the second you join a world:",
            List.of(
                new InfoCard("C", "Smooth Zoom (Hold)",
                    "Hold C to zoom in and scroll your mouse wheel to zoom closer. Sensitivity snaps right back on release.", 0),
                new InfoCard("LALT", "Freelook (Hold)",
                    "Look around 360° behind and beside you while still running straight forward.", 0),
                new InfoCard("V", "SnapLook + Toggle Sprint",
                    "Hold V for a quick 180° glance behind you. Toggle Sprint is already on — just press W to sprint.", UiDraw.COLOR_EMERALD)
            ),
            "All of these keys can be changed anytime in the Visual Keyboard."
        ),
        new Page(
            "TRAIN",
            "Practice Arena: Anchors & Totems",
            "Click Singleplayer → ⚡ CPvP Practice to load into an indestructible walled Obsidian arena:",
            List.of(
                new InfoCard("ANCHOR", "Quick Anchoring",
                    "Place an Anchor, charge with Glowstone, and detonate with any other slot. Times your ms & warns on wasted glowstone.", UiDraw.COLOR_AMBER),
                new InfoCard("TOTEM", "Offhand Re-Totem & Double-Handing",
                    "Auto-Pop pops your offhand Totem! In Double-Hand mode, a fast 2nd pop hits 0.25–0.45s later — hotkey your hotbar Totem to survive!", UiDraw.COLOR_CRIMSON),
                new InfoCard("BOT", "Strafing or Stand Target Bot",
                    "Strafe circles, jumps & rushes in with a sword like a real player. Stand stays put with full hit-crystal physics.", UiDraw.COLOR_EMERALD)
            ),
            "Auto-Restock only refills your main inventory while alive — your hotbar stays untouched until you die."
        ),
        new Page(
            "PLAY",
            "Servers, Themes & Sodium FPS",
            "You're ready to jump in! A few extra perks built right into CPUC:",
            List.of(
                new InfoCard("SERVERS", "Featured PvP Server List",
                    "Multiplayer opens on Featured PvP (PvPHQ, Hypixel, MCPvP, PvP Legacy, Minemen) and remembers your last tab.", 0),
                new InfoCard("THEMES", "Themes & Share Codes",
                    "Swap between 10 frosted-glass themes or export a CPUC1: share code in Profiles to send your setup to friends.", 0xFF22D3EE),
                new InfoCard("FPS", "Sodium Bundled Out of the Box",
                    "Sodium is included inside CPUC automatically for smooth, stutter-free high FPS.", UiDraw.COLOR_EMERALD)
            ),
            "Need this guide again later? Click [? Guide] in the bottom-right of the Title Screen anytime."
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
    private final float[] tabRectX = new float[PAGES.size()];
    private final float[] tabRectW = new float[PAGES.size()];
    private float tabBarY, tabBarH;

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
        return PAGES.size();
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
        if (stepIndex + 1 < PAGES.size()) {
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

        // Clean darkened glass backdrop
        gui.fill(0, 0, screenW, screenH, ColorMath.withAlphaF(0xFF03060D, 0.78f * t));

        // Generous, comfortable modal dimensions so every line breathes and is effortless to read
        cardW = Math.min(540.0f, Math.max(330.0f, screenW - 36.0f));
        cardH = Math.min(378.0f, Math.max(310.0f, screenH - 42.0f));
        cardX = (screenW - cardW) * 0.5f;
        cardY = (screenH - cardH) * 0.5f + (1.0f - t) * 14.0f;

        CornerRadii radii = CornerRadii.uniform(Math.max(13.0f, theme.cornerRadius() + 3.0f));
        GlassRenderer.drawGlassPanel(gui, cardX, cardY, cardW, cardH, radii,
            style.withGlassOpacity(style.glassOpacity() * t), 0.75f, 0.36f * t);
        GlassRenderer.drawRoundedRect(
            gui, cardX, cardY, cardW, cardH, radii,
            ColorMath.withAlphaF(theme.glassBaseColor(), 0.84f * t),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.52f * t), 1.2f
        );
        GlassRenderer.drawRoundedGradient(
            gui, cardX + 1.0f, cardY + 1.0f, cardW - 2.0f, 76.0f,
            CornerRadii.topOnly(Math.max(11.0f, radii.topLeft() - 1.0f)),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.14f * t),
            0x00000000,
            true
        );

        Page page = PAGES.get(Math.max(0, Math.min(PAGES.size() - 1, stepIndex)));
        float pad = 20.0f;
        float contentX = cardX + pad;
        float contentW = cardW - pad * 2.0f;

        // Top row: Clickable step tabs on left + [Skip] button on right
        skipW = 60.0f;
        skipH = 22.0f;
        skipX = cardX + cardW - pad - skipW;
        skipY = cardY + 14.0f;
        boolean hoverSkip = visible && UiDraw.isInside(mouseX, mouseY, skipX, skipY, skipW, skipH);
        UiDraw.drawGlassButton(gui, skipX, skipY, skipW, skipH, "Skip", null,
            hoverSkip, false, false, mouseX, mouseY, theme, style);

        tabBarY = cardY + 15.0f;
        tabBarH = 19.0f;
        float tabsAvailW = Math.max(120.0f, (skipX - 10.0f) - contentX);
        float tabGap = 5.0f;
        float singleTabW = Math.min(68.0f, (tabsAvailW - tabGap * (PAGES.size() - 1)) / PAGES.size());
        CornerRadii tabPill = CornerRadii.pill(tabBarH);
        for (int i = 0; i < PAGES.size(); i++) {
            float tx = contentX + i * (singleTabW + tabGap);
            tabRectX[i] = tx;
            tabRectW[i] = singleTabW;
            boolean active = i == stepIndex;
            boolean done = i < stepIndex;
            boolean hoverTab = visible && UiDraw.isInside(mouseX, mouseY, tx, tabBarY, singleTabW, tabBarH);
            int fill = active
                ? ColorMath.withAlphaF(theme.accentPrimary(), 0.24f * t)
                : (done ? ColorMath.withAlphaF(theme.accentPrimary(), 0.10f * t) : ColorMath.withAlphaF(0xFF0A101D, 0.72f * t));
            int border = active
                ? ColorMath.withAlphaF(theme.accentPrimary(), 0.90f * t)
                : (hoverTab ? ColorMath.withAlphaF(theme.accentPrimary(), 0.50f * t) : ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * t));
            GlassRenderer.drawRoundedRect(gui, tx, tabBarY, singleTabW, tabBarH, tabPill, fill, border, active ? 1.0f : 0.8f);
            String label = (i + 1) + ". " + PAGES.get(i).tabLabel();
            String clipped = UiDraw.truncate(CpucFonts.Face.MONO, label, (singleTabW - 8.0f) / 0.68f);
            CpucFonts.drawCentered(gui, CpucFonts.Face.MONO, clipped,
                tx + singleTabW * 0.5f, tabBarY + 6.0f, 0.68f,
                active ? theme.textPrimary() : (done ? theme.accentPrimary() : theme.textMuted()), false);
        }

        // Big crisp title + human intro line
        float titleY = cardY + 46.0f;
        CpucFonts.drawScaled(gui, CpucFonts.Face.DISPLAY_BOLD, page.title(),
            contentX, titleY, 1.38f, ColorMath.withAlphaF(theme.textPrimary(), t), false);

        float introScale = 0.94f;
        List<String> introLines = wrap(CpucFonts.Face.UI, page.intro(), contentW / introScale, 2);
        float curY = titleY + 24.0f;
        for (String line : introLines) {
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI, line,
                contentX, curY, introScale, ColorMath.withAlphaF(theme.textSecondary(), t), false);
            curY += 13.0f;
        }
        curY += 8.0f;

        // 3 roomy visual feature cards with prominent keycap/topic badges on the left
        float footerReserve = 66.0f;
        float cardsAvailH = Math.max(120.0f, (cardY + cardH - footerReserve) - curY);
        int cardCount = page.cards().size();
        float cardGap = 8.0f;
        float rowH = Math.min(64.0f, (cardsAvailH - cardGap * (cardCount - 1)) / cardCount);
        CornerRadii itemRadii = CornerRadii.uniform(9.0f);

        for (InfoCard info : page.cards()) {
            int accent = info.accentOverride() != 0 ? info.accentOverride() : theme.accentPrimary();

            GlassRenderer.drawRoundedRect(
                gui, contentX, curY, contentW, rowH, itemRadii,
                ColorMath.withAlphaF(0xFF080D18, 0.80f * t),
                ColorMath.withAlphaF(accent, 0.28f * t), 0.95f
            );

            // Left glowing keycap/topic badge
            float badgeW = 66.0f;
            float badgeH = Math.min(28.0f, rowH - 14.0f);
            float badgeX = contentX + 10.0f;
            float badgeY = curY + (rowH - badgeH) * 0.5f;
            GlassRenderer.drawRoundedRect(
                gui, badgeX, badgeY, badgeW, badgeH, CornerRadii.uniform(6.0f),
                ColorMath.withAlphaF(accent, 0.18f * t),
                ColorMath.withAlphaF(accent, 0.80f * t), 1.0f
            );
            String badgeTxt = UiDraw.truncate(CpucFonts.Face.MONO, info.badge(), (badgeW - 8.0f) / 0.84f);
            CpucFonts.drawCentered(
                gui, CpucFonts.Face.MONO, badgeTxt,
                badgeX + badgeW * 0.5f, badgeY + (badgeH - CpucFonts.lineHeight() * 0.84f) * 0.5f + 0.5f,
                0.84f, ColorMath.withAlphaF(0xFFF8FAFC, t), false
            );

            // Right side: bold heading + spacious wrapped description
            float textX = badgeX + badgeW + 12.0f;
            float textW = Math.max(80.0f, (contentX + contentW - 12.0f) - textX);
            float bodyScale = 0.86f;
            List<String> bodyLines = wrap(CpucFonts.Face.UI, info.body(), textW / bodyScale, 2);
            float totalTextH = 14.0f + bodyLines.size() * 11.5f;
            float textTop = curY + Math.max(6.0f, (rowH - totalTextH) * 0.5f);

            CpucFonts.drawScaled(gui, CpucFonts.Face.UI_BOLD,
                UiDraw.truncate(CpucFonts.Face.UI_BOLD, info.heading(), textW / 0.96f),
                textX, textTop, 0.96f, ColorMath.withAlphaF(theme.textPrimary(), t), false);

            float by = textTop + 14.0f;
            for (String bl : bodyLines) {
                CpucFonts.drawScaled(gui, CpucFonts.Face.UI, bl,
                    textX, by, bodyScale, ColorMath.withAlphaF(theme.textSecondary(), 0.96f * t), false);
                by += 11.5f;
            }

            curY += rowH + cardGap;
        }

        // Soft helpful footer tip line
        float noteY = cardY + cardH - 58.0f;
        float noteScale = 0.80f;
        List<String> noteLines = wrap(CpucFonts.Face.UI, page.footerNote(), contentW / noteScale, 2);
        for (int li = 0; li < noteLines.size(); li++) {
            CpucFonts.drawScaled(gui, CpucFonts.Face.UI, noteLines.get(li),
                contentX, noteY + li * 10.0f, noteScale, ColorMath.withAlphaF(theme.textMuted(), t), false);
        }

        // Bottom navigation bar: Page counter on left, [← Back] + [Next → / Let's Play!] on right
        float footerY = cardY + cardH - 34.0f;
        String progressTxt = "PAGE " + (stepIndex + 1) + " OF " + PAGES.size() + "  ·  ESC TO SKIP";
        CpucFonts.drawScaled(gui, CpucFonts.Face.MONO, progressTxt,
            contentX, footerY + 8.0f, 0.72f, ColorMath.withAlphaF(theme.textMuted(), t), false);

        nextH = 24.0f;
        nextW = stepIndex == PAGES.size() - 1 ? 104.0f : 82.0f;
        nextX = cardX + cardW - pad - nextW;
        nextY = footerY;
        boolean hoverNext = visible && UiDraw.isInside(mouseX, mouseY, nextX, nextY, nextW, nextH);
        String nextLabel = stepIndex == PAGES.size() - 1 ? "Let's Play!" : "Next →";
        UiDraw.drawGlassButton(gui, nextX, nextY, nextW, nextH, nextLabel, null,
            hoverNext, true, false, mouseX, mouseY, theme, style);

        backW = 68.0f;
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
        for (int i = 0; i < PAGES.size(); i++) {
            if (UiDraw.isInside(mx, my, tabRectX[i], tabBarY, tabRectW[i], tabBarH)) {
                if (stepIndex != i) {
                    stepIndex = i;
                    CpucClient.getInstance().playTactileClick(1.18f);
                }
                return true;
            }
        }
        if (UiDraw.isInside(mx, my, nextX, nextY, nextW, nextH)) {
            nextStep();
            return true;
        }
        if (stepIndex > 0 && UiDraw.isInside(mx, my, backX, backY, backW, backH)) {
            prevStep();
            return true;
        }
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

    private static List<String> wrap(CpucFonts.Face face, String text, float maxW, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        String[] words = text.split(" ");
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String candidate = cur.isEmpty() ? w : (cur + " " + w);
            if (CpucFonts.width(face, candidate) <= maxW || cur.isEmpty()) {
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

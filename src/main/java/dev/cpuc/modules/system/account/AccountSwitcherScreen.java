package dev.cpuc.modules.system.account;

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
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.ResolvableProfile;
import org.lwjgl.glfw.GLFW;

/**
 * Prismatic Precision frosted-glass modal screen for CPUC's In-Game Account Switcher.
 * Supports saved accounts with active highlight, live session switching without restart,
 * Microsoft Device-Code login card with clickable URL &amp; clipboard copy, inline offline
 * account creation, and vault removal.
 */
public final class AccountSwitcherScreen extends Screen {
    private static final float ROW_HEIGHT = 42.0f;
    private static final float ROW_GAP = 6.0f;

    private final Screen parent;
    private final AccountSwitcherService service;
    private final SpringFloat openSpring = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);

    // Inline offline account input state
    private boolean offlineInputOpen = false;
    private String offlineUsernameBuffer = "";
    private float caretBlinkTimer = 0.0f;

    // Scroll state
    private float scrollOffset = 0.0f;
    private float maxScroll = 0.0f;

    // Keyboard navigation focus
    // Normal view: 0..accounts-1 = saved accounts, accounts = Microsoft Login, accounts+1 = Offline Account, accounts+2 = Close
    private int focusIndex = -1;
    // Offline input bar: 0 = input field, 1 = Add, 2 = Cancel
    private int offlineFocus = 0;
    // Device-code overlay: 0 = Open URL, 1 = Copy Code, 2 = Cancel/Close
    private int dcFocus = -1;
    private int lastMouseX = -1;
    private int lastMouseY = -1;

    // Layout rects
    private float panelX, panelY, panelW, panelH;
    private float listX, listY, listW, listH;
    private float closeX, closeY, closeS;
    private float msBtnX, msBtnY, msBtnW, msBtnH;
    private float offBtnX, offBtnY, offBtnW, offBtnH;

    // Offline input rects
    private float offFieldX, offFieldY, offFieldW, offFieldH;
    private float offAddX, offAddY, offAddW, offAddH;
    private float offCancelX, offCancelY, offCancelW, offCancelH;

    // Device code overlay rects
    private float dcCardX, dcCardY, dcCardW, dcCardH;
    private float dcOpenUrlX, dcOpenUrlY, dcOpenUrlW, dcOpenUrlH;
    private float dcCopyX, dcCopyY, dcCopyW, dcCopyH;
    private float dcCancelX, dcCancelY, dcCancelW, dcCancelH;

    private final List<RowHit> rowHits = new ArrayList<>();

    private record RowHit(
        AccountRecord record,
        float rowX, float rowY, float rowW, float rowH,
        float switchX, float switchY, float switchW, float switchH,
        float removeX, float removeY, float removeW, float removeH
    ) {}

    public AccountSwitcherScreen(Screen parent, AccountSwitcherService service) {
        super(Component.literal("CPUC Account Switcher"));
        this.parent = parent;
        this.service = service;
    }

    @Override
    protected void init() {
        super.init();
        openSpring.snapTo(0.0f);
        openSpring.setTarget(1.0f);
        focusIndex = -1;
        offlineFocus = 0;
        dcFocus = -1;
        lastMouseX = -1;
        lastMouseY = -1;
        if (service != null) {
            service.syncActiveAccountFromMinecraft();
        }
    }

    @Override
    public void onClose() {
        if (service != null && service.getLoginSession().isActive()) {
            service.cancelMicrosoftLogin();
        }
        if (this.minecraft != null && this.minecraft.gui != null) {
            this.minecraft.gui.setScreen(this.parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        // Rendered with Prismatic Precision frosted glass inside extractRenderState
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
        UiDraw.FrameContext frame = UiDraw.beginGlassScreenFrame();
        Theme theme = frame.theme();
        GlassStyle style = frame.style();
        float dt = frame.dt();
        float elapsed = frame.elapsed();

        float open = ColorMath.clamp(openSpring.update(dt), 0.0f, 1.0f);
        caretBlinkTimer += dt;
        if (lastMouseX >= 0 && (Math.abs(mouseX - lastMouseX) > 2 || Math.abs(mouseY - lastMouseY) > 2)) {
            focusIndex = -1;
            dcFocus = -1;
        }
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        // Atmospheric backdrop
        renderBackdrop(gui, mouseX, mouseY, elapsed, theme, style);

        // Compute centered modal layout
        computeLayout(open);

        CornerRadii panelRadii = CornerRadii.uniform(Math.max(10.0f, theme.cornerRadius() + 4.0f));
        GlassRenderer.drawGlassPanel(gui, panelX, panelY, panelW, panelH, panelRadii, style, 0.90f, 0.25f * open);
        GlassRenderer.drawRoundedRect(
            gui, panelX, panelY, panelW, panelH, panelRadii,
            ColorMath.withAlphaF(theme.glassBaseColor(), 0.62f * open),
            ColorMath.withAlphaF(0xFFFFFFFF, Math.max(0.18f, theme.borderOpacity()) * open),
            1.1f
        );

        // Luminous prismatic top specular bar
        GlassRenderer.drawRoundedGradient(
            gui, panelX + 24.0f, panelY + 1.0f, panelW - 48.0f, 1.8f, CornerRadii.pill(1.8f),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.92f * open),
            ColorMath.withAlphaF(theme.accentSecondary(), 0.78f * open),
            false
        );

        AccountSwitcherService.LoginSession login = service != null
            ? service.getLoginSession()
            : AccountSwitcherService.LoginSession.idle();
        boolean modalOverlay = login.isActive() || login.phase() == AccountSwitcherService.LoginPhase.ERROR;

        // Header
        renderHeader(gui, mouseX, mouseY, open, !modalOverlay, theme, style);

        // Saved accounts list
        renderAccountsList(gui, mouseX, mouseY, open, !modalOverlay, theme, style);

        // Bottom action bar or inline offline account creator
        if (offlineInputOpen) {
            renderOfflineInputBar(gui, mouseX, mouseY, open, !modalOverlay, theme, style);
        } else {
            renderBottomActionBar(gui, mouseX, mouseY, open, !modalOverlay, theme, style);
        }

        // Device-code overlay card if active
        if (modalOverlay) {
            renderDeviceCodeOverlay(gui, mouseX, mouseY, elapsed, login, theme, style);
        }

        // Status toast banner (auto fades after 4.5s)
        if (service != null && !service.getStatusMessage().isEmpty()) {
            long ageMs = System.currentTimeMillis() - service.getStatusTimestampMs();
            if (ageMs < 4500L) {
                float alpha = ageMs > 3900L ? Math.max(0.0f, (4500L - ageMs) / 600.0f) : 1.0f;
                UiDraw.drawToast(gui, this.width, this.height, service.getStatusMessage(), service.isStatusError(), alpha, theme, style);
            }
        }
    }

    private void renderBackdrop(GuiGraphicsExtractor gui, int mouseX, int mouseY, float elapsed, Theme theme, GlassStyle style) {
        if (this.minecraft != null && this.minecraft.level == null) {
            int deepBg = ColorMath.lerpArgb(0xFF050810, theme.glassBaseColor(), 0.55f);
            gui.fill(0, 0, this.width, this.height, deepBg);
            GlassStyle bgStyle = new GlassStyle(
                style.accentPrimary(), style.accentSecondary(), style.accentTertiary(),
                style.glassBaseColor(), style.glassOpacity(), style.blurStrength(),
                style.grainIntensity(), 0.0f, style.borderOpacity(), style.shadowOpacity(),
                Math.max(0.75f, style.cardShaderIntensity())
            );
            float relX = (float) mouseX / Math.max(1, this.width);
            float relY = (float) mouseY / Math.max(1, this.height);
            GlassRenderer.drawPrismCard(gui, 0.0f, 0.0f, this.width, this.height, CornerRadii.ZERO,
                bgStyle, 0.61f, 0.65f, 0.85f, relX, relY, elapsed * 0.5f);
        }
        UiDraw.drawBackdropVeil(gui, this.width, this.height, theme, 0.48f);
    }

    private void computeLayout(float open) {
        panelW = Math.min(500.0f, Math.max(300.0f, this.width - 36.0f));
        panelH = Math.min(350.0f, Math.max(220.0f, this.height - 36.0f));
        panelX = (this.width - panelW) * 0.5f;
        panelY = (this.height - panelH) * 0.5f + (1.0f - open) * 14.0f;

        closeS = 22.0f;
        closeX = panelX + panelW - closeS - 14.0f;
        closeY = panelY + 14.0f;

        float pad = 16.0f;
        float headerH = 62.0f;
        float footerH = 48.0f;
        listX = panelX + pad;
        listY = panelY + headerH;
        listW = panelW - pad * 2.0f;
        listH = Math.max(70.0f, panelH - headerH - footerH);

        float btnY = panelY + panelH - 36.0f;
        float btnH = 24.0f;
        float gap = 8.0f;
        float halfW = (listW - gap) * 0.5f;

        msBtnX = listX;
        msBtnY = btnY;
        msBtnW = halfW;
        msBtnH = btnH;

        offBtnX = msBtnX + halfW + gap;
        offBtnY = btnY;
        offBtnW = halfW;
        offBtnH = btnH;

        // Inline offline creator layout
        offCancelW = 62.0f;
        offAddW = 68.0f;
        offFieldX = listX;
        offFieldY = btnY;
        offFieldH = btnH;
        offFieldW = Math.max(90.0f, listW - offAddW - offCancelW - gap * 2.0f);
        offAddX = offFieldX + offFieldW + gap;
        offAddY = btnY;
        offAddH = btnH;
        offCancelX = offAddX + offAddW + gap;
        offCancelY = btnY;
        offCancelH = btnH;

        // Device-code overlay card
        dcCardW = Math.min(370.0f, panelW - 28.0f);
        dcCardH = 178.0f;
        dcCardX = (this.width - dcCardW) * 0.5f;
        dcCardY = (this.height - dcCardH) * 0.5f;

        float dcPad = 16.0f;
        float dcInnerW = dcCardW - dcPad * 2.0f;
        float dcBtnY = dcCardY + dcCardH - 36.0f;
        float dcBtnH = 24.0f;
        dcCancelW = 66.0f;
        float pairW = (dcInnerW - dcCancelW - 12.0f) * 0.5f;
        dcOpenUrlX = dcCardX + dcPad;
        dcOpenUrlY = dcBtnY;
        dcOpenUrlW = pairW;
        dcOpenUrlH = dcBtnH;

        dcCopyX = dcOpenUrlX + pairW + 6.0f;
        dcCopyY = dcBtnY;
        dcCopyW = pairW;
        dcCopyH = dcBtnH;

        dcCancelX = dcCopyX + pairW + 6.0f;
        dcCancelY = dcBtnY;
        dcCancelW = dcCancelW;
        dcCancelH = dcBtnH;
    }

    private void renderHeader(
        GuiGraphicsExtractor gui, int mouseX, int mouseY,
        float open, boolean allowHover, Theme theme, GlassStyle style
    ) {
        float pad = 16.0f;
        GlassRenderer.drawProceduralIcon(gui, IconId.SHIELD, panelX + pad, panelY + 13.0f, 14.0f,
            ColorMath.withAlphaF(theme.accentPrimary(), open));
        CpucFonts.drawScaled(gui, CpucFonts.Face.DISPLAY_BOLD, "ACCOUNT SWITCHER",
            panelX + pad + 20.0f, panelY + 13.0f, 1.12f,
            ColorMath.withAlphaF(theme.textPrimary(), open), false);

        // Current live session badge cleanly aligned on Row 1 (bottom = panelY + 28)
        User currentUser = this.minecraft != null ? this.minecraft.getUser() : null;
        String liveName = currentUser != null && currentUser.getName() != null ? currentUser.getName() : "Player";
        String badgeText = "ACTIVE // " + liveName.toUpperCase(Locale.ROOT);
        float titleRight = panelX + pad + 20.0f + CpucFonts.scaledWidth(CpucFonts.Face.DISPLAY_BOLD, "ACCOUNT SWITCHER", 1.12f);
        float badgeW = CpucFonts.width(CpucFonts.Face.MONO, badgeText) + 14.0f;
        float badgeX = closeX - badgeW - 8.0f;
        if (badgeX > titleRight + 8.0f && badgeX + badgeW < closeX - 4.0f) {
            UiDraw.drawPillBadge(
                gui, badgeX, panelY + 12.0f, badgeText, CpucFonts.Face.MONO,
                ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.16f * open),
                ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, 0.55f * open),
                ColorMath.withAlphaF(UiDraw.COLOR_EMERALD, open),
                16.0f
            );
        }

        // Row 2 kicker subtitle cleanly 7px below the active pill (zero collision)
        CpucFonts.drawKicker(gui, "AES-256-GCM VAULT // ZERO-RESTART SESSION SWAP",
            panelX + pad + 20.0f, panelY + 35.0f,
            ColorMath.withAlphaF(theme.accentPrimary(), 0.85f * open), 0.62f);

        // Close button
        int accountCount = service != null ? service.getAccounts().size() : 0;
        boolean focusClose = allowHover && !offlineInputOpen && focusIndex == accountCount + 2;
        boolean hoverClose = allowHover && UiDraw.isInside(mouseX, mouseY, closeX, closeY, closeS, closeS);
        UiDraw.drawGlassButton(gui, closeX, closeY, closeS, closeS, "", IconId.CLOSE,
            hoverClose || focusClose, false, true, mouseX, mouseY, theme, style);
        if (focusClose) {
            drawFocusRing(gui, closeX, closeY, closeS, closeS, buttonRadii(closeS, theme), theme, open);
        }

        // Header divider
        GlassRenderer.drawRoundedRect(
            gui, panelX + pad, panelY + 52.0f, panelW - pad * 2.0f, 1.0f, 0.5f,
            ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * open)
        );
    }

    private void renderAccountsList(
        GuiGraphicsExtractor gui, int mouseX, int mouseY,
        float open, boolean allowHover, Theme theme, GlassStyle style
    ) {
        rowHits.clear();
        List<AccountRecord> accounts = service != null ? service.getAccounts() : List.of();
        float totalContentH = accounts.isEmpty() ? 0.0f : accounts.size() * (ROW_HEIGHT + ROW_GAP) - ROW_GAP;
        maxScroll = Math.max(0.0f, totalContentH - listH);
        scrollOffset = ColorMath.clamp(scrollOffset, 0.0f, maxScroll);

        if (accounts.isEmpty()) {
            CornerRadii r = CornerRadii.uniform(8.0f);
            GlassRenderer.drawRoundedRect(
                gui, listX, listY + 10.0f, listW, 74.0f, r,
                ColorMath.withAlphaF(theme.glassBaseColor(), 0.42f * open),
                ColorMath.withAlphaF(0xFFFFFFFF, 0.12f * open),
                0.85f
            );
            String title = "No saved accounts in vault yet";
            float tw = CpucFonts.width(CpucFonts.Face.UI_BOLD, title);
            CpucFonts.drawUiBold(gui, title, Math.round(listX + (listW - tw) * 0.5f),
                Math.round(listY + 28.0f), ColorMath.withAlphaF(theme.textPrimary(), open));
            String sub = "Use + Microsoft Login or + Offline Account below to add one.";
            float sw = CpucFonts.width(CpucFonts.Face.UI, sub);
            CpucFonts.drawUi(gui, sub, Math.round(listX + (listW - sw) * 0.5f),
                Math.round(listY + 46.0f), ColorMath.withAlphaF(theme.textSecondary(), open));
            return;
        }

        gui.enableScissor(
            Math.round(listX - 2.0f), Math.round(listY),
            Math.round(listX + listW + 2.0f), Math.round(listY + listH)
        );

        float curY = listY - scrollOffset;
        boolean busy = service != null && service.isSwitching();

        for (int idx = 0; idx < accounts.size(); idx++) {
            AccountRecord rec = accounts.get(idx);
            if (curY + ROW_HEIGHT >= listY - 4.0f && curY <= listY + listH + 4.0f) {
                boolean active = service != null && service.isRecordActive(rec);
                boolean rowFocused = allowHover && !offlineInputOpen && focusIndex == idx;
                boolean rowHovered = allowHover
                    && UiDraw.isInside(mouseX, mouseY, listX, listY, listW, listH)
                    && UiDraw.isInside(mouseX, mouseY, listX, curY, listW, ROW_HEIGHT);

                CornerRadii rowR = CornerRadii.uniform(8.0f);
                int rowFill = active
                    ? ColorMath.withAlphaF(theme.accentPrimary(), 0.16f * open)
                    : ColorMath.withAlphaF(theme.glassBaseColor(), ((rowHovered || rowFocused) ? 0.62f : 0.45f) * open);
                int rowBorder = active
                    ? ColorMath.withAlphaF(theme.accentPrimary(), 0.85f * open)
                    : (rowHovered
                        ? ColorMath.withAlphaF(0xFFFFFFFF, 0.30f * open)
                        : ColorMath.withAlphaF(0xFFFFFFFF, 0.13f * open));

                GlassRenderer.drawRoundedRect(gui, listX, curY, listW, ROW_HEIGHT, rowR, rowFill, rowBorder, active ? 1.15f : 0.9f);
                if (rowHovered) {
                    GlassRenderer.drawSpotlightBorder(gui, listX, curY, listW, ROW_HEIGHT, rowR, mouseX, mouseY, theme.accentPrimary(), 0.72f);
                }
                if (rowFocused) {
                    drawFocusRing(gui, listX, curY, listW, ROW_HEIGHT, rowR, theme, open);
                }

                // Avatar head
                int headSize = 24;
                int hx = Math.round(listX + 9.0f);
                int hy = Math.round(curY + (ROW_HEIGHT - headSize) * 0.5f);
                Identifier skin = resolvePlayerSkinTexture(rec.uuid());
                GlassRenderer.drawRoundedRect(gui, hx - 1.0f, hy - 1.0f, headSize + 2.0f, headSize + 2.0f, 4.0f,
                    ColorMath.withAlphaF(active ? theme.accentPrimary() : 0xFFFFFFFF, 0.28f * open));
                gui.blit(RenderPipelines.GUI_TEXTURED, skin, hx, hy, 8.0f, 8.0f, headSize, headSize, 8, 8, 64, 64);
                gui.blit(RenderPipelines.GUI_TEXTURED, skin, hx, hy, 40.0f, 8.0f, headSize, headSize, 8, 8, 64, 64);

                // Action buttons on right
                float remW = 56.0f;
                float swW = 62.0f;
                float btnH = 22.0f;
                float btnY = curY + (ROW_HEIGHT - btnH) * 0.5f;
                float remX = listX + listW - remW - 8.0f;
                float swX = remX - swW - 6.0f;

                boolean hoverSwitch = allowHover && !busy && UiDraw.isInside(mouseX, mouseY, listX, listY, listW, listH)
                    && UiDraw.isInside(mouseX, mouseY, swX, btnY, swW, btnH);
                boolean hoverRemove = allowHover && UiDraw.isInside(mouseX, mouseY, listX, listY, listW, listH)
                    && UiDraw.isInside(mouseX, mouseY, remX, btnY, remW, btnH);

                UiDraw.drawGlassButton(
                    gui, swX, btnY, swW, btnH,
                    active ? "Active" : (busy ? "..." : "Switch"),
                    null, hoverSwitch, !active && !busy, false, mouseX, mouseY, theme, style
                );
                UiDraw.drawGlassButton(
                    gui, remX, btnY, remW, btnH,
                    "Remove",
                    null, hoverRemove, false, true, mouseX, mouseY, theme, style
                );

                // Username + type pill + truncated UUID
                float textX = listX + 42.0f;
                float maxTextW = Math.max(60.0f, swX - textX - 10.0f);
                String name = UiDraw.truncate(CpucFonts.Face.UI_BOLD, rec.username(), maxTextW - 66.0f);
                CpucFonts.drawUiBold(gui, name, Math.round(textX), Math.round(curY + 8.5f),
                    ColorMath.withAlphaF(theme.textPrimary(), open));

                float pillX = textX + CpucFonts.width(CpucFonts.Face.UI_BOLD, name) + 6.0f;
                int typeCol = rec.isMicrosoft() ? UiDraw.COLOR_EMERALD : theme.textSecondary();
                String typeLabel = rec.isMicrosoft() ? "MS" : "OFFLINE";
                if (pillX + 44.0f < swX - 4.0f) {
                    UiDraw.drawPillBadge(
                        gui, pillX, curY + 6.5f, typeLabel, CpucFonts.Face.MONO,
                        ColorMath.withAlphaF(typeCol, 0.16f * open),
                        ColorMath.withAlphaF(typeCol, 0.52f * open),
                        ColorMath.withAlphaF(typeCol, open),
                        13.0f
                    );
                }

                String shortUuid = rec.uuid().toString();
                if (shortUuid.length() > 18) {
                    shortUuid = shortUuid.substring(0, 18) + "...";
                }
                CpucFonts.drawMono(gui, UiDraw.truncate(CpucFonts.Face.MONO, shortUuid, maxTextW),
                    Math.round(textX), Math.round(curY + 23.0f),
                    ColorMath.withAlphaF(theme.textMuted(), open));

                rowHits.add(new RowHit(rec, listX, curY, listW, ROW_HEIGHT, swX, btnY, swW, btnH, remX, btnY, remW, btnH));
            }
            curY += ROW_HEIGHT + ROW_GAP;
        }

        gui.disableScissor();

        // Scrollbar indicator if overflowing
        if (maxScroll > 0.5f) {
            float barH = Math.max(24.0f, listH * (listH / (listH + maxScroll)));
            float barY = listY + (listH - barH) * (scrollOffset / maxScroll);
            GlassRenderer.drawRoundedRect(
                gui, listX + listW + 4.0f, barY, 3.0f, barH, 1.5f,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.55f * open)
            );
        }
    }

    private void renderBottomActionBar(
        GuiGraphicsExtractor gui, int mouseX, int mouseY,
        float open, boolean allowHover, Theme theme, GlassStyle style
    ) {
        GlassRenderer.drawRoundedRect(
            gui, listX, msBtnY - 8.0f, listW, 1.0f, 0.5f,
            ColorMath.withAlphaF(0xFFFFFFFF, 0.10f * open)
        );
        int accountCount = service != null ? service.getAccounts().size() : 0;
        boolean focusMs = allowHover && focusIndex == accountCount;
        boolean focusOff = allowHover && focusIndex == accountCount + 1;
        boolean hoverMs = allowHover && UiDraw.isInside(mouseX, mouseY, msBtnX, msBtnY, msBtnW, msBtnH);
        boolean hoverOff = allowHover && UiDraw.isInside(mouseX, mouseY, offBtnX, offBtnY, offBtnW, offBtnH);

        UiDraw.drawGlassButton(gui, msBtnX, msBtnY, msBtnW, msBtnH, "+ Microsoft Login", IconId.LOCK,
            hoverMs || focusMs, true, false, mouseX, mouseY, theme, style);
        if (focusMs) {
            drawFocusRing(gui, msBtnX, msBtnY, msBtnW, msBtnH, buttonRadii(msBtnH, theme), theme, open);
        }
        UiDraw.drawGlassButton(gui, offBtnX, offBtnY, offBtnW, offBtnH, "+ Offline Account", IconId.SYSTEM,
            hoverOff || focusOff, false, false, mouseX, mouseY, theme, style);
        if (focusOff) {
            drawFocusRing(gui, offBtnX, offBtnY, offBtnW, offBtnH, buttonRadii(offBtnH, theme), theme, open);
        }
    }

    private void renderOfflineInputBar(
        GuiGraphicsExtractor gui, int mouseX, int mouseY,
        float open, boolean allowHover, Theme theme, GlassStyle style
    ) {
        GlassRenderer.drawRoundedRect(
            gui, listX, offFieldY - 8.0f, listW, 1.0f, 0.5f,
            ColorMath.withAlphaF(0xFFFFFFFF, 0.10f * open)
        );

        CornerRadii fieldR = CornerRadii.uniform(6.0f);
        GlassRenderer.drawRoundedRect(
            gui, offFieldX, offFieldY, offFieldW, offFieldH, fieldR,
            ColorMath.withAlphaF(0xFF070B14, 0.80f * open),
            ColorMath.withAlphaF(theme.accentPrimary(), (offlineFocus == 0 ? 0.90f : 0.45f) * open),
            1.0f
        );
        if (allowHover && offlineFocus == 0) {
            drawFocusRing(gui, offFieldX, offFieldY, offFieldW, offFieldH, fieldR, theme, open);
        }

        boolean showCaret = offlineFocus == 0 && ((int) (caretBlinkTimer * 2.0f) & 1) == 0;
        String display = offlineUsernameBuffer.isEmpty()
            ? "Enter offline username (1-16 chars)..."
            : offlineUsernameBuffer + (showCaret ? "_" : "");
        int textColor = offlineUsernameBuffer.isEmpty() ? theme.textMuted() : theme.textPrimary();
        CpucFonts.drawMono(
            gui,
            UiDraw.truncate(CpucFonts.Face.MONO, display, offFieldW - 14.0f),
            Math.round(offFieldX + 8.0f),
            Math.round(offFieldY + (offFieldH - CpucFonts.lineHeight()) * 0.5f + 0.5f),
            ColorMath.withAlphaF(textColor, open)
        );

        boolean hoverAdd = allowHover && UiDraw.isInside(mouseX, mouseY, offAddX, offAddY, offAddW, offAddH);
        boolean hoverCancel = allowHover && UiDraw.isInside(mouseX, mouseY, offCancelX, offCancelY, offCancelW, offCancelH);
        boolean focusAdd = allowHover && offlineFocus == 1;
        boolean focusCancel = allowHover && offlineFocus == 2;
        UiDraw.drawGlassButton(gui, offAddX, offAddY, offAddW, offAddH, "Add", null,
            hoverAdd || focusAdd, true, false, mouseX, mouseY, theme, style);
        if (focusAdd) {
            drawFocusRing(gui, offAddX, offAddY, offAddW, offAddH, buttonRadii(offAddH, theme), theme, open);
        }
        UiDraw.drawGlassButton(gui, offCancelX, offCancelY, offCancelW, offCancelH, "Cancel", null,
            hoverCancel || focusCancel, false, true, mouseX, mouseY, theme, style);
        if (focusCancel) {
            drawFocusRing(gui, offCancelX, offCancelY, offCancelW, offCancelH, buttonRadii(offCancelH, theme), theme, open);
        }
    }

    private void renderDeviceCodeOverlay(
        GuiGraphicsExtractor gui, int mouseX, int mouseY, float elapsed,
        AccountSwitcherService.LoginSession login, Theme theme, GlassStyle style
    ) {
        gui.fill(Math.round(panelX), Math.round(panelY), Math.round(panelX + panelW), Math.round(panelY + panelH), 0x8804070E);

        CornerRadii r = CornerRadii.uniform(11.0f);
        GlassRenderer.drawGlassPanel(gui, dcCardX, dcCardY, dcCardW, dcCardH, r, style, 0.92f, 0.30f);
        GlassRenderer.drawRoundedRect(
            gui, dcCardX, dcCardY, dcCardW, dcCardH, r,
            ColorMath.withAlphaF(theme.glassBaseColor(), 0.78f),
            ColorMath.withAlphaF(login.phase() == AccountSwitcherService.LoginPhase.ERROR ? UiDraw.COLOR_CRIMSON : theme.accentPrimary(), 0.80f),
            1.15f
        );

        float pad = 16.0f;
        CpucFonts.drawScaled(gui, CpucFonts.Face.DISPLAY_BOLD, "MICROSOFT DEVICE LOGIN",
            dcCardX + pad, dcCardY + 14.0f, 1.05f, theme.textPrimary(), false);

        int dots = ((int) (elapsed * 2.5f)) % 4;
        String dotSuffix = login.isActive() ? ".".repeat(dots) : "";
        CpucFonts.drawUi(
            gui,
            UiDraw.truncate(CpucFonts.Face.UI, login.message() + dotSuffix, dcCardW - pad * 2.0f),
            Math.round(dcCardX + pad), Math.round(dcCardY + 32.0f),
            login.phase() == AccountSwitcherService.LoginPhase.ERROR ? UiDraw.COLOR_CRIMSON : theme.textSecondary()
        );

        // Large monospace user code card
        float codeBoxY = dcCardY + 54.0f;
        float codeBoxH = 44.0f;
        GlassRenderer.drawRoundedRect(
            gui, dcCardX + pad, codeBoxY, dcCardW - pad * 2.0f, codeBoxH, CornerRadii.uniform(8.0f),
            ColorMath.withAlphaF(0xFF060A14, 0.85f),
            ColorMath.withAlphaF(theme.accentPrimary(), 0.55f),
            1.0f
        );

        String codeText = login.userCode() != null && !login.userCode().isEmpty() ? login.userCode() : "--------";
        float codeScale = 1.65f;
        float codeW = CpucFonts.scaledWidth(CpucFonts.Face.MONO, codeText, codeScale);
        CpucFonts.drawScaled(
            gui, CpucFonts.Face.MONO, codeText,
            dcCardX + (dcCardW - codeW) * 0.5f,
            codeBoxY + (codeBoxH - CpucFonts.lineHeight() * codeScale) * 0.5f + 1.0f,
            codeScale, theme.accentPrimary(), false
        );

        // Verification URI caption
        String uriText = login.verificationUri() != null && !login.verificationUri().isEmpty()
            ? login.verificationUri()
            : "https://www.microsoft.com/link";
        float uriW = CpucFonts.width(CpucFonts.Face.MONO, uriText);
        CpucFonts.drawMono(
            gui, UiDraw.truncate(CpucFonts.Face.MONO, uriText, dcCardW - pad * 2.0f),
            Math.round(dcCardX + Math.max(pad, (dcCardW - uriW) * 0.5f)),
            Math.round(codeBoxY + codeBoxH + 10.0f),
            theme.textMuted()
        );

        boolean hoverOpen = UiDraw.isInside(mouseX, mouseY, dcOpenUrlX, dcOpenUrlY, dcOpenUrlW, dcOpenUrlH);
        boolean hoverCopy = UiDraw.isInside(mouseX, mouseY, dcCopyX, dcCopyY, dcCopyW, dcCopyH);
        boolean hoverCancel = UiDraw.isInside(mouseX, mouseY, dcCancelX, dcCancelY, dcCancelW, dcCancelH);

        UiDraw.drawGlassButton(gui, dcOpenUrlX, dcOpenUrlY, dcOpenUrlW, dcOpenUrlH, "Open URL", null,
            hoverOpen || dcFocus == 0, true, false, mouseX, mouseY, theme, style);
        if (dcFocus == 0) {
            drawFocusRing(gui, dcOpenUrlX, dcOpenUrlY, dcOpenUrlW, dcOpenUrlH, buttonRadii(dcOpenUrlH, theme), theme, 1.0f);
        }
        UiDraw.drawGlassButton(gui, dcCopyX, dcCopyY, dcCopyW, dcCopyH, "Copy Code", null,
            hoverCopy || dcFocus == 1, false, false, mouseX, mouseY, theme, style);
        if (dcFocus == 1) {
            drawFocusRing(gui, dcCopyX, dcCopyY, dcCopyW, dcCopyH, buttonRadii(dcCopyH, theme), theme, 1.0f);
        }
        UiDraw.drawGlassButton(gui, dcCancelX, dcCancelY, dcCancelW, dcCancelH,
            login.phase() == AccountSwitcherService.LoginPhase.ERROR ? "Close" : "Cancel",
            null, hoverCancel || dcFocus == 2, false, true, mouseX, mouseY, theme, style);
        if (dcFocus == 2) {
            drawFocusRing(gui, dcCancelX, dcCancelY, dcCancelW, dcCancelH, buttonRadii(dcCancelH, theme), theme, 1.0f);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        focusIndex = -1;
        dcFocus = -1;
        if (event.button() != 0 || service == null) {
            return super.mouseClicked(event, doubleClick);
        }
        double mx = event.x();
        double my = event.y();
        CpucClient client = CpucClient.getInstance();

        AccountSwitcherService.LoginSession login = service.getLoginSession();
        if (login.isActive() || login.phase() == AccountSwitcherService.LoginPhase.ERROR) {
            if (UiDraw.isInside(mx, my, dcOpenUrlX, dcOpenUrlY, dcOpenUrlW, dcOpenUrlH)) {
                playClick(client, 1.24f);
                String target = login.directVerificationUri() != null && !login.directVerificationUri().isBlank()
                    ? login.directVerificationUri()
                    : (login.verificationUri() != null && !login.verificationUri().isBlank()
                        ? login.verificationUri()
                        : "https://www.microsoft.com/link");
                service.openUriSafely(target);
                return true;
            }
            if (UiDraw.isInside(mx, my, dcCopyX, dcCopyY, dcCopyW, dcCopyH)) {
                playClick(client, 1.28f);
                if (login.userCode() != null && !login.userCode().isEmpty()) {
                    service.copyToClipboardOnRenderThread(login.userCode());
                }
                return true;
            }
            if (UiDraw.isInside(mx, my, dcCancelX, dcCancelY, dcCancelW, dcCancelH)) {
                playClick(client, 0.94f);
                service.cancelMicrosoftLogin();
                return true;
            }
            return true;
        }

        if (UiDraw.isInside(mx, my, closeX, closeY, closeS, closeS)) {
            playClick(client, 0.96f);
            onClose();
            return true;
        }

        // Row buttons
        if (UiDraw.isInside(mx, my, listX, listY, listW, listH)) {
            for (RowHit hit : rowHits) {
                if (UiDraw.isInside(mx, my, hit.switchX(), hit.switchY(), hit.switchW(), hit.switchH())) {
                    playClick(client, 1.25f);
                    service.switchToAccount(hit.record());
                    return true;
                }
                if (UiDraw.isInside(mx, my, hit.removeX(), hit.removeY(), hit.removeW(), hit.removeH())) {
                    playClick(client, 0.90f);
                    service.removeAccount(hit.record().id());
                    return true;
                }
                if (doubleClick && UiDraw.isInside(mx, my, hit.rowX(), hit.rowY(), hit.rowW(), hit.rowH())) {
                    playClick(client, 1.25f);
                    service.switchToAccount(hit.record());
                    return true;
                }
            }
        }

        if (offlineInputOpen) {
            if (UiDraw.isInside(mx, my, offAddX, offAddY, offAddW, offAddH)) {
                playClick(client, 1.25f);
                submitOfflineAccount();
                return true;
            }
            if (UiDraw.isInside(mx, my, offCancelX, offCancelY, offCancelW, offCancelH)) {
                playClick(client, 0.95f);
                offlineInputOpen = false;
                offlineUsernameBuffer = "";
                return true;
            }
            return true;
        }

        if (UiDraw.isInside(mx, my, msBtnX, msBtnY, msBtnW, msBtnH)) {
            playClick(client, 1.26f);
            service.startMicrosoftDeviceCodeLogin();
            return true;
        }
        if (UiDraw.isInside(mx, my, offBtnX, offBtnY, offBtnW, offBtnH)) {
            playClick(client, 1.20f);
            offlineInputOpen = true;
            offlineFocus = 0;
            offlineUsernameBuffer = "";
            caretBlinkTimer = 0.0f;
            return true;
        }

        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (UiDraw.isInside(mouseX, mouseY, listX, listY, listW, listH) && maxScroll > 0.0f) {
            scrollOffset = ColorMath.clamp(scrollOffset - (float) scrollY * 22.0f, 0.0f, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        CpucClient client = CpucClient.getInstance();

        boolean modalOverlay = service != null && (service.getLoginSession().isActive()
                || service.getLoginSession().phase() == AccountSwitcherService.LoginPhase.ERROR);

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (modalOverlay) {
                playClick(client, 0.94f);
                service.cancelMicrosoftLogin();
                dcFocus = -1;
                return true;
            }
            if (offlineInputOpen) {
                playClick(client, 0.95f);
                offlineInputOpen = false;
                offlineUsernameBuffer = "";
                return true;
            }
            onClose();
            return true;
        }

        // Keyboard navigation inside Device-Code login overlay
        if (modalOverlay) {
            AccountSwitcherService.LoginSession login = service.getLoginSession();
            if (key == GLFW.GLFW_KEY_TAB || key == GLFW.GLFW_KEY_RIGHT || key == GLFW.GLFW_KEY_DOWN) {
                if (key == GLFW.GLFW_KEY_TAB && event.hasShiftDown()) {
                    dcFocus = dcFocus <= 0 ? 2 : dcFocus - 1;
                } else {
                    dcFocus = (dcFocus + 1) % 3;
                }
                playClick(client, 1.12f);
                return true;
            }
            if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_UP) {
                dcFocus = dcFocus <= 0 ? 2 : dcFocus - 1;
                playClick(client, 1.12f);
                return true;
            }
            if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) && dcFocus >= 0) {
                if (dcFocus == 0) {
                    playClick(client, 1.24f);
                    String target = login.directVerificationUri() != null && !login.directVerificationUri().isBlank()
                        ? login.directVerificationUri()
                        : (login.verificationUri() != null && !login.verificationUri().isBlank()
                            ? login.verificationUri()
                            : "https://www.microsoft.com/link");
                    service.openUriSafely(target);
                } else if (dcFocus == 1) {
                    playClick(client, 1.28f);
                    if (login.userCode() != null && !login.userCode().isEmpty()) {
                        service.copyToClipboardOnRenderThread(login.userCode());
                    }
                } else {
                    playClick(client, 0.94f);
                    service.cancelMicrosoftLogin();
                    dcFocus = -1;
                }
                return true;
            }
            return true;
        }

        // Keyboard navigation & typing inside inline Offline Account input bar
        if (offlineInputOpen) {
            if (key == GLFW.GLFW_KEY_TAB) {
                if (event.hasShiftDown()) {
                    offlineFocus = offlineFocus <= 0 ? 2 : offlineFocus - 1;
                } else {
                    offlineFocus = (offlineFocus + 1) % 3;
                }
                playClick(client, 1.12f);
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER
                    || (key == GLFW.GLFW_KEY_SPACE && offlineFocus != 0)) {
                if (offlineFocus == 2) {
                    playClick(client, 0.95f);
                    offlineInputOpen = false;
                    offlineUsernameBuffer = "";
                } else {
                    playClick(client, 1.25f);
                    submitOfflineAccount();
                }
                return true;
            }
            if (key == GLFW.GLFW_KEY_BACKSPACE && offlineFocus == 0 && !offlineUsernameBuffer.isEmpty()) {
                offlineUsernameBuffer = offlineUsernameBuffer.substring(0, offlineUsernameBuffer.length() - 1);
                return true;
            }
            return true;
        }

        // Main view navigation: saved accounts (0..N-1), +Microsoft Login (N), +Offline Account (N+1), Close (N+2)
        List<AccountRecord> accounts = service != null ? service.getAccounts() : List.of();
        int count = accounts.size();
        int totalFocusable = count + 3;

        if (key == GLFW.GLFW_KEY_TAB) {
            if (event.hasShiftDown()) {
                focusIndex = focusIndex <= 0 ? totalFocusable - 1 : focusIndex - 1;
            } else {
                focusIndex = (focusIndex + 1) % totalFocusable;
            }
            ensureFocusedAccountVisible(count);
            playClick(client, 1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_RIGHT) {
            focusIndex = (focusIndex + 1) % totalFocusable;
            ensureFocusedAccountVisible(count);
            playClick(client, 1.12f);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_LEFT) {
            focusIndex = focusIndex <= 0 ? totalFocusable - 1 : focusIndex - 1;
            ensureFocusedAccountVisible(count);
            playClick(client, 1.12f);
            return true;
        }

        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) && focusIndex >= 0) {
            if (focusIndex < count && service != null) {
                playClick(client, 1.25f);
                service.switchToAccount(accounts.get(focusIndex));
            } else if (focusIndex == count && service != null) {
                playClick(client, 1.26f);
                dcFocus = -1;
                service.startMicrosoftDeviceCodeLogin();
            } else if (focusIndex == count + 1) {
                playClick(client, 1.20f);
                offlineInputOpen = true;
                offlineFocus = 0;
                offlineUsernameBuffer = "";
                caretBlinkTimer = 0.0f;
            } else if (focusIndex == count + 2) {
                playClick(client, 0.96f);
                onClose();
            }
            return true;
        }

        if ((key == GLFW.GLFW_KEY_DELETE || key == GLFW.GLFW_KEY_BACKSPACE)
                && focusIndex >= 0 && focusIndex < count && service != null) {
            playClick(client, 0.90f);
            service.removeAccount(accounts.get(focusIndex).id());
            int nextTotal = Math.max(3, service.getAccounts().size() + 3);
            focusIndex = Math.min(focusIndex, nextTotal - 1);
            return true;
        }

        return super.keyPressed(event);
    }

    private void ensureFocusedAccountVisible(int accountCount) {
        if (focusIndex < 0 || focusIndex >= accountCount || listH <= 1.0f) {
            return;
        }
        float rowTop = focusIndex * (ROW_HEIGHT + ROW_GAP);
        float margin = 6.0f;
        if (rowTop - margin < scrollOffset) {
            scrollOffset = ColorMath.clamp(rowTop - margin, 0.0f, maxScroll);
        } else if (rowTop + ROW_HEIGHT + margin > scrollOffset + listH) {
            scrollOffset = ColorMath.clamp(rowTop + ROW_HEIGHT + margin - listH, 0.0f, maxScroll);
        }
    }

    private static CornerRadii buttonRadii(float h, Theme theme) {
        return CornerRadii.uniform(Math.min(theme.cornerRadius() * 0.85f, h * 0.45f));
    }

    private static void drawFocusRing(
            GuiGraphicsExtractor gui,
            float x, float y, float w, float h,
            CornerRadii radii,
            Theme theme,
            float alpha
    ) {
        float a = ColorMath.clamp(alpha, 0.0f, 1.0f);
        if (a <= 0.02f) {
            return;
        }
        CornerRadii outer = new CornerRadii(
                radii.topLeft() + 1.5f,
                radii.topRight() + 1.5f,
                radii.bottomRight() + 1.5f,
                radii.bottomLeft() + 1.5f
        );
        GlassRenderer.drawRoundedRect(
                gui, x - 1.5f, y - 1.5f, w + 3.0f, h + 3.0f, outer,
                0, ColorMath.withAlphaF(theme.accentPrimary(), 0.28f * a), 2.2f
        );
        GlassRenderer.drawRoundedRect(
                gui, x, y, w, h, radii,
                ColorMath.withAlphaF(theme.accentPrimary(), 0.11f * a),
                ColorMath.withAlphaF(theme.accentPrimary(), 0.96f * a),
                1.4f
        );
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (offlineInputOpen && offlineFocus == 0) {
            int cp = event.codepoint();
            if (offlineUsernameBuffer.length() < 16
                    && ((cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z')
                        || (cp >= '0' && cp <= '9') || cp == '_')) {
                offlineUsernameBuffer += (char) cp;
            }
            return true;
        }
        return super.charTyped(event);
    }

    private void submitOfflineAccount() {
        if (service == null) {
            return;
        }
        AccountRecord created = service.addOfflineAccount(offlineUsernameBuffer);
        if (created != null) {
            offlineInputOpen = false;
            offlineUsernameBuffer = "";
        }
    }

    private Identifier resolvePlayerSkinTexture(UUID uuid) {
        if (this.minecraft != null && this.minecraft.playerSkinRenderCache() != null && uuid != null) {
            try {
                var info = this.minecraft.playerSkinRenderCache().getOrDefault(ResolvableProfile.createUnresolved(uuid));
                if (info != null && info.playerSkin() != null && info.playerSkin().body() != null) {
                    return info.playerSkin().body().texturePath();
                }
            } catch (Throwable ignored) {
                // Fall back to deterministic default skin
            }
        }
        return DefaultPlayerSkin.get(uuid != null ? uuid : new UUID(0L, 0L)).body().texturePath();
    }

    private static void playClick(CpucClient client, float pitch) {
        if (client != null) {
            client.playTactileClick(pitch);
        }
    }
}

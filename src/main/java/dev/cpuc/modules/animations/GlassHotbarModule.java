package dev.cpuc.modules.animations;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.theme.ColorMath;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.engine.anim.SpringFloat;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassRenderer;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.text.CpucFonts;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3x2fStack;

/**
 * Optical-glass bottom hotbar replacement with velocity-stretched damped-spring
 * slot selector, crystalline accent notch, smooth offhand glass pod, and crisp
 * JetBrains Mono bound-key slot badges.
 */
public final class GlassHotbarModule extends Module {
    public static final String ID = "glass_hotbar";

    private static final int SLOT_COUNT = 9;
    private static final float SLOT_SIZE = 20.0f;
    private static final float BAR_PAD_X = 4.0f;
    private static final float BAR_PAD_Y = 3.0f;
    private static final float OFFHAND_GAP = 6.0f;

    private final BoolSetting showBoundKeys;
    private final BoolSetting velocityStretch;
    private final BoolSetting accentNotch;
    private final BoolSetting alwaysShowOffhand;
    private final NumberSetting bottomMargin;
    private final NumberSetting selectorStiffness;

    private final SpringFloat selectorSpring = SpringFloat.of(0.0f, 360.0f, 34.0f);
    private final SpringFloat offhandPresence = SpringFloat.create(SpringFloat.Preset.SMOOTH, 0.0f);
    private final SpringFloat notchGlow = SpringFloat.create(SpringFloat.Preset.SNAPPY, 0.0f);
    private boolean selectorInitialized = false;
    private int lastSelectedSlot = -1;

    public GlassHotbarModule() {
        super(
            ID,
            "Glass Hotbar",
            "Frosted liquid-glass hotbar with velocity-stretched spring selector, crystalline accent notch, and bound-key labels.",
            Category.ANIMATIONS,
            true
        );

        this.showBoundKeys = boolSetting(
            "show_bound_keys",
            "Show Bound Keys",
            "Display each slot's actual bound keybind in JetBrains Mono at the top-left corner.",
            true
        );
        this.velocityStretch = boolSetting(
            "velocity_stretch",
            "Velocity Stretch",
            "Elongate the spring slot selector slightly during rapid scroll or hotkey swaps.",
            true
        );
        this.accentNotch = boolSetting(
            "accent_notch",
            "Accent Notch",
            "Render a luminous crystalline accent notch beneath the active slot.",
            true
        );
        this.alwaysShowOffhand = boolSetting(
            "always_show_offhand",
            "Always Show Offhand",
            "Keep the frosted offhand glass pod visible even when your offhand slot is empty.",
            false
        );
        this.bottomMargin = numberSetting(
            "bottom_margin",
            "Bottom Margin",
            "Vertical lift above the bottom edge of the screen.",
            4.0, 0.0, 24.0, 1.0, "px"
        );
        this.selectorStiffness = numberSetting(
            "selector_stiffness",
            "Spring Stiffness",
            "Responsiveness of the damped-spring slot selector.",
            360.0, 140.0, 600.0, 20.0, ""
        );
    }

    public boolean shouldReplaceVanilla() {
        CpucClient cpuc = CpucClient.getInstance();
        Minecraft mc = Minecraft.getInstance();
        if (cpuc == null || mc == null || mc.player == null) {
            return false;
        }
        if ((mc.gui != null && mc.gui.hud != null && mc.gui.hud.isHidden()) || mc.player.isSpectator()) {
            return false;
        }
        return isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    public void renderHotbar(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        CpucClient cpuc = CpucClient.getInstance();
        Minecraft mc = Minecraft.getInstance();
        if (cpuc == null || mc == null || mc.player == null) {
            return;
        }

        Player player = mc.player;
        Inventory inv = player.getInventory();
        int selectedSlot = Math.max(0, Math.min(SLOT_COUNT - 1, inv.getSelectedSlot()));
        float dt = cpuc.frameDeltaSeconds();
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(true);

        // Configure spring stiffness & critical-ish damping
        float k = selectorStiffness.getFloat();
        float c = (float) (2.0 * Math.sqrt(k) * 0.88);
        selectorSpring.setParams(k, c);

        if (!selectorInitialized) {
            selectorSpring.snapTo(selectedSlot);
            lastSelectedSlot = selectedSlot;
            selectorInitialized = true;
        } else {
            if (selectedSlot != lastSelectedSlot) {
                lastSelectedSlot = selectedSlot;
                notchGlow.setValueImmediate(1.0f);
                notchGlow.setTarget(0.0f);
            }
            selectorSpring.setTarget(selectedSlot);
        }

        float animatedSlot = selectorSpring.update(dt);
        float selectorVel = selectorSpring.getVelocity();
        float swapPulse = notchGlow.update(dt);

        ItemStack offhandStack = player.getOffhandItem();
        boolean showOffhand = alwaysShowOffhand.get() || !offhandStack.isEmpty();
        offhandPresence.setTarget(showOffhand ? 1.0f : 0.0f);
        float offhandAlpha = ColorMath.clamp(offhandPresence.update(dt), 0.0f, 1.0f);

        Theme theme = cpuc.themeManager().getRenderedTheme();
        GlassStyle style = CpucClient.toGlassStyle(theme);
        int screenW = graphics.guiWidth();
        int screenH = graphics.guiHeight();

        float barW = SLOT_COUNT * SLOT_SIZE + BAR_PAD_X * 2.0f;
        float barH = SLOT_SIZE + BAR_PAD_Y * 2.0f;
        float barX = (screenW - barW) * 0.5f;
        float barY = screenH - barH - bottomMargin.getFloat();
        float barRadius = Math.min(theme.cornerRadius(), 10.0f);

        // 1. Main frosted glass hotbar pill
        GlassRenderer.drawGlassPanel(
            graphics,
            barX,
            barY,
            barW,
            barH,
            CornerRadii.uniform(barRadius),
            style,
            0.55f,
            0.14f + swapPulse * 0.16f
        );

        // Subtle inner slot dividers
        int dividerCol = GlassRenderer.withAlpha(0xFFFFFFFF, 0.07f);
        for (int i = 1; i < SLOT_COUNT; i++) {
            float dx = barX + BAR_PAD_X + i * SLOT_SIZE;
            GlassRenderer.drawRoundedRect(graphics, dx - 0.35f, barY + 5.0f, 0.7f, barH - 10.0f, 0.35f, dividerCol);
        }

        // 2. Velocity-stretched damped-spring active slot selector
        float baseSelX = barX + BAR_PAD_X + animatedSlot * SLOT_SIZE + 1.0f;
        float baseSelW = SLOT_SIZE - 2.0f;
        float selY = barY + BAR_PAD_Y + 0.5f;
        float selH = SLOT_SIZE - 1.0f;

        float stretchPx = 0.0f;
        if (velocityStretch.get()) {
            // Elongate along the trailing side during high-velocity slot transitions
            stretchPx = Math.min(18.0f, Math.abs(selectorVel) * 0.45f);
        }

        float selX = baseSelX;
        float selW = baseSelW + stretchPx;
        if (selectorVel > 0.05f) {
            // Moving right: trail extends to the left
            selX = baseSelX - stretchPx;
        }
        // Clamp selector cleanly within hotbar inner track
        float trackMinX = barX + BAR_PAD_X + 0.5f;
        float trackMaxX = barX + barW - BAR_PAD_X - 0.5f;
        if (selX < trackMinX) {
            selW -= (trackMinX - selX);
            selX = trackMinX;
        }
        if (selX + selW > trackMaxX) {
            selW = Math.max(baseSelW * 0.7f, trackMaxX - selX);
        }

        int selFill = GlassRenderer.withAlpha(theme.accentPrimary(), 0.22f + swapPulse * 0.08f);
        int selBorder = GlassRenderer.withAlpha(theme.accentPrimary(), 0.82f);
        float selRadius = Math.max(3.5f, barRadius - 3.0f);
        GlassRenderer.drawRoundedRect(
            graphics,
            selX,
            selY,
            selW,
            selH,
            CornerRadii.uniform(selRadius),
            selFill,
            selBorder,
            1.15f
        );

        // 3. Sharp crystalline accent notch under the active slot
        if (accentNotch.get()) {
            float notchCenterX = barX + BAR_PAD_X + (animatedSlot + 0.5f) * SLOT_SIZE;
            float notchW = 10.5f + Math.min(6.0f, stretchPx * 0.35f);
            float notchH = 2.0f;
            float notchY = barY + barH - 2.3f;
            GlassRenderer.drawRoundedGradient(
                graphics,
                notchCenterX - notchW * 0.5f,
                notchY,
                notchW,
                notchH,
                CornerRadii.pill(notchH),
                theme.accentPrimary(),
                theme.accentSecondary()
            );
            GlassRenderer.drawDiamondAccent(
                graphics,
                notchCenterX,
                notchY + notchH * 0.5f,
                3.4f + swapPulse * 1.1f,
                0xFFF8FAFC
            );
        }

        // 4. Render 9 hotbar ItemStacks + decorations + bound-key badges
        int itemSeed = 1;
        boolean renderKeys = showBoundKeys.get();
        KeyMapping[] hotbarKeys = mc.options.keyHotbarSlots;
        for (int i = 0; i < SLOT_COUNT; i++) {
            float slotX = barX + BAR_PAD_X + i * SLOT_SIZE;
            float slotY = barY + BAR_PAD_Y;
            ItemStack stack = inv.getItem(i);

            if (!stack.isEmpty()) {
                renderSlotItem(graphics, mc, player, stack, slotX + 2.0f, slotY + 2.0f, partialTick, itemSeed++);
            }

            if (renderKeys && hotbarKeys != null && i < hotbarKeys.length) {
                String keyLabel = resolveHotbarKeyLabel(hotbarKeys[i], i);
                boolean isActive = (i == selectedSlot);
                int labelColor = isActive
                    ? GlassRenderer.withAlpha(theme.accentPrimary(), 0.96f)
                    : GlassRenderer.withAlpha(theme.textSecondary(), 0.72f);
                CpucFonts.drawScaled(
                    graphics,
                    CpucFonts.Face.MONO,
                    keyLabel,
                    slotX + 2.0f,
                    slotY + 1.2f,
                    0.55f,
                    labelColor,
                    true
                );
            }
        }

        // 5. Smooth offhand glass pod (opposite of main hand)
        if (offhandAlpha > 0.02f) {
            HumanoidArm mainArm = mc.options.mainHand().get();
            float podW = SLOT_SIZE + BAR_PAD_X * 1.5f;
            float podH = barH;
            float slideShift = (1.0f - offhandAlpha) * 8.0f;
            float podX = (mainArm == HumanoidArm.RIGHT)
                ? (barX - OFFHAND_GAP - podW + slideShift)
                : (barX + barW + OFFHAND_GAP - slideShift);
            float podY = barY;

            GlassStyle podStyle = new GlassStyle(
                style.accentPrimary(),
                style.accentSecondary(),
                style.accentTertiary(),
                style.glassBaseColor(),
                style.glassOpacity() * offhandAlpha,
                style.blurStrength() * offhandAlpha,
                style.grainIntensity(),
                style.cornerRadius(),
                style.borderOpacity() * offhandAlpha,
                style.shadowOpacity() * offhandAlpha,
                style.cardShaderIntensity()
            );

            GlassRenderer.drawGlassPanel(
                graphics,
                podX,
                podY,
                podW,
                podH,
                CornerRadii.uniform(barRadius),
                podStyle,
                0.48f,
                offhandStack.isEmpty() ? 0.0f : 0.16f * offhandAlpha
            );

            if (!offhandStack.isEmpty()) {
                float itemX = podX + (podW - 16.0f) * 0.5f;
                float itemY = podY + (podH - 16.0f) * 0.5f;
                renderSlotItem(graphics, mc, player, offhandStack, itemX, itemY, partialTick, itemSeed++);
            }

            if (accentNotch.get()) {
                float dotColor = offhandStack.isEmpty() ? 0.25f : 0.75f;
                GlassRenderer.drawDiamondAccent(
                    graphics,
                    podX + podW * 0.5f,
                    podY + podH - 1.6f,
                    2.6f,
                    GlassRenderer.withAlpha(theme.accentSecondary(), dotColor * offhandAlpha)
                );
            }
        }

        // 6. Optional Hotbar Attack Indicator (matches vanilla AttackIndicatorStatus.HOTBAR)
        if (mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR) {
            float strength = player.getAttackStrengthScale(0.0f);
            if (strength < 1.0f) {
                HumanoidArm mainArm = mc.options.mainHand().get();
                float indW = 4.0f;
                float indH = 16.0f;
                float indX = (mainArm == HumanoidArm.RIGHT)
                    ? (barX + barW + 6.0f)
                    : (barX - 6.0f - indW);
                float indY = barY + (barH - indH) * 0.5f;

                GlassRenderer.drawRoundedRect(
                    graphics,
                    indX,
                    indY,
                    indW,
                    indH,
                    CornerRadii.pill(indW),
                    GlassRenderer.withAlpha(theme.glassBaseColor(), 0.78f),
                    GlassRenderer.withAlpha(0xFFFFFFFF, 0.16f),
                    0.75f
                );

                float fillH = Math.max(2.0f, indH * ColorMath.clamp(strength, 0.0f, 1.0f));
                GlassRenderer.drawRoundedGradient(
                    graphics,
                    indX,
                    indY + (indH - fillH),
                    indW,
                    fillH,
                    CornerRadii.pill(indW),
                    theme.accentPrimary(),
                    theme.accentSecondary(),
                    true
                );
            }
        }
    }

    private static void renderSlotItem(
        GuiGraphicsExtractor graphics,
        Minecraft mc,
        Player player,
        ItemStack stack,
        float x,
        float y,
        float partialTick,
        int seed
    ) {
        int ix = Math.round(x);
        int iy = Math.round(y);
        float pop = stack.getPopTime() - partialTick;
        if (pop > 0.0f) {
            float squeeze = 1.0f + pop / 5.0f;
            Matrix3x2fStack pose = graphics.pose();
            pose.pushMatrix();
            pose.translate(x + 8.0f, y + 12.0f);
            pose.scale(1.0f / squeeze, (squeeze + 1.0f) * 0.5f);
            pose.translate(-(x + 8.0f), -(y + 12.0f));
            graphics.item(player, stack, ix, iy, seed);
            pose.popMatrix();
        } else {
            graphics.item(player, stack, ix, iy, seed);
        }
        graphics.itemDecorations(mc.font, stack, ix, iy);
    }

    private static String resolveHotbarKeyLabel(KeyMapping mapping, int slotIndex) {
        if (mapping == null || mapping.isUnbound()) {
            return String.valueOf(slotIndex + 1);
        }
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        if (key == null || key.equals(InputConstants.UNKNOWN)) {
            return String.valueOf(slotIndex + 1);
        }
        if (key.getType() == InputConstants.Type.SCANCODE) {
            String fallback = mapping.getTranslatedKeyMessage().getString();
            return compactLabel(fallback, slotIndex);
        }
        String label = KeybindManager.getKeyDisplayName(key.getValue());
        return compactLabel(label, slotIndex);
    }

    private static String compactLabel(String raw, int slotIndex) {
        if (raw == null || raw.isBlank()) {
            return String.valueOf(slotIndex + 1);
        }
        String trimmed = raw.trim().toUpperCase();
        if (trimmed.length() <= 3) {
            return trimmed;
        }
        return switch (trimmed) {
            case "LSHIFT" -> "LS";
            case "RSHIFT" -> "RS";
            case "LCTRL" -> "LC";
            case "RCTRL" -> "RC";
            case "LALT" -> "LA";
            case "RALT" -> "RA";
            case "SPACE" -> "SP";
            case "CAPS" -> "CP";
            default -> trimmed.substring(0, 3);
        };
    }

    public BoolSetting showBoundKeys() {
        return showBoundKeys;
    }

    public BoolSetting velocityStretch() {
        return velocityStretch;
    }

    public BoolSetting accentNotch() {
        return accentNotch;
    }

    public BoolSetting alwaysShowOffhand() {
        return alwaysShowOffhand;
    }

    public NumberSetting bottomMargin() {
        return bottomMargin;
    }

    public NumberSetting selectorStiffness() {
        return selectorStiffness;
    }
}

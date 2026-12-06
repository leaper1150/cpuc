package dev.cpuc.modules.training;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cpuc.CpucClient;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemePresets;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassStyle;
import java.util.Locale;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.joml.Matrix3x2fStack;

/**
 * Shared Prismatic Precision rendering, sound cue, and key-label utilities
 * for CPUC's Crystal PvP Training Suite widgets.
 */
final class TrainingRenderSupport {
    static final int COLOR_EMERALD = 0xFF34D399;
    static final int COLOR_AMBER = 0xFFF59E0B;
    static final int COLOR_CRIMSON = 0xFFF43F5E;
    static final int COLOR_GOLD = 0xFFFBBF24;
    static final int COLOR_SLATE = 0xFF94A3B8;
    static final int COLOR_CYAN = 0xFF38BDF8;
    static final int COLOR_VIOLET = 0xFFA78BFA;

    private TrainingRenderSupport() {
    }

    static Theme theme() {
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.themeManager() != null) {
            return client.themeManager().getRenderedTheme();
        }
        return ThemePresets.AURORA;
    }

    static GlassStyle glassStyle() {
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.themeManager() != null) {
            return client.currentGlassStyle();
        }
        return GlassStyle.PRISM_DEFAULT;
    }

    static CornerRadii cornerRadii(HudModule module) {
        CpucClient client = CpucClient.getInstance();
        if (client != null && client.themeManager() != null) {
            return client.cornerRadii(module);
        }
        return CornerRadii.merged(
            GlassStyle.PRISM_DEFAULT.cornerRadius(),
            module.isDockedTop(),
            module.isDockedRight(),
            module.isDockedBottom(),
            module.isDockedLeft()
        );
    }

    static float frameDelta() {
        CpucClient client = CpucClient.getInstance();
        return client != null ? client.frameDeltaSeconds() : (1.0f / 60.0f);
    }

    static float elapsedSeconds() {
        CpucClient client = CpucClient.getInstance();
        return client != null ? client.elapsedSeconds() : (System.nanoTime() / 1_000_000_000.0f);
    }

    static boolean isModuleEffectivelyEnabled(HudModule module) {
        CpucClient client = CpucClient.getInstance();
        boolean safeMode = client != null && client.moduleManager().isCompetitiveSafeMode();
        return module.isEffectivelyEnabled(safeMode);
    }

    static void updateSize(HudModule module, float width, float height) {
        float w = Math.max(1.0f, width);
        float h = Math.max(1.0f, height);
        if (Math.abs(module.getWidth() - w) > 0.5f || Math.abs(module.getHeight() - h) > 0.5f) {
            module.setSize(w, h);
            CpucClient client = CpucClient.getInstance();
            if (client != null) {
                client.markHudLayoutDirty();
            }
        }
    }

    static void beginTransform(GuiGraphicsExtractor graphics, HudModule module) {
        float sx = module.resolveScreenX(graphics.guiWidth());
        float sy = module.resolveScreenY(graphics.guiHeight());
        float scale = module.getScale();
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(sx, sy);
        if (Math.abs(scale - 1.0f) > 0.0005f) {
            pose.scale(scale, scale);
        }
    }

    static void endTransform(GuiGraphicsExtractor graphics) {
        graphics.pose().popMatrix();
    }

    enum CueSound {
        PB_CHIME,
        ANCHOR_PB_CHIME,
        DRILL_ALERT,
        DRILL_SUCCESS,
        STEP_CLICK,
        CYCLE_COMPLETE,
        MISTAKE_BASS
    }

    static void playCue(CueSound cue, float pitchOverride) {
        if (cue == null) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getSoundManager() == null) {
                return;
            }
            SimpleSoundInstance instance = switch (cue) {
                case PB_CHIME -> SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), pitchOverride > 0 ? pitchOverride : 1.55f, 0.42f);
                case ANCHOR_PB_CHIME -> SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), pitchOverride > 0 ? pitchOverride : 1.65f, 0.42f);
                case DRILL_ALERT -> SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), pitchOverride > 0 ? pitchOverride : 1.95f, 0.65f);
                case DRILL_SUCCESS -> SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, pitchOverride > 0 ? pitchOverride : 1.35f, 0.45f);
                case STEP_CLICK -> SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitchOverride > 0 ? pitchOverride : 1.15f, 0.30f);
                case CYCLE_COMPLETE -> SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), pitchOverride > 0 ? pitchOverride : 1.55f, 0.45f);
                case MISTAKE_BASS -> SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), pitchOverride > 0 ? pitchOverride : 0.65f, 0.55f);
            };
            mc.getSoundManager().play(instance);
        } catch (Throwable ignored) {
            // Safe in headless test environments
        }
    }

    static void playCue(CueSound cue) {
        playCue(cue, -1.0f);
    }

    static void sendClientChat(Component message) {
        if (message == null) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gui != null && mc.gui.hud != null && mc.gui.hud.getChat() != null) {
                mc.gui.hud.getChat().addClientSystemMessage(message);
            }
        } catch (Throwable ignored) {
            // Safe in headless test environments
        }
    }

    /**
     * Resolves a compact uppercase keycap label for a Minecraft hotbar slot {@code 0..8}
     * from {@code mc.options.keyHotbarSlots}, falling back to {@code "1".."9"}.
     */
    static String hotbarKeyLabel(int slot) {
        int clamped = Math.max(0, Math.min(8, slot));
        String fallback = Integer.toString(clamped + 1);
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.options != null && mc.options.keyHotbarSlots != null
                && clamped < mc.options.keyHotbarSlots.length) {
                return keyMappingShortLabel(mc.options.keyHotbarSlots[clamped], fallback);
            }
        } catch (Throwable ignored) {
            // Headless fallback
        }
        return fallback;
    }

    /**
     * Resolves the compact uppercase keycap label for Minecraft's swap-offhand binding, falling back to {@code "F"}.
     */
    static String offhandKeyLabel() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.options != null && mc.options.keySwapOffhand != null) {
                return keyMappingShortLabel(mc.options.keySwapOffhand, "F");
            }
        } catch (Throwable ignored) {
            // Headless fallback
        }
        return "F";
    }

    /**
     * Extracts the GLFW key or mouse code bound to a vanilla {@link KeyMapping}, or {@code -1} if unbound/unavailable.
     */
    static int keyMappingGlfwCode(KeyMapping mapping) {
        if (mapping == null || mapping.isUnbound()) {
            return -1;
        }
        try {
            InputConstants.Key key = InputConstants.getKey(mapping.saveString());
            if (key == null || key.equals(InputConstants.UNKNOWN)) {
                return -1;
            }
            return key.getValue();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    static boolean isKeyMappingMouse(KeyMapping mapping) {
        if (mapping == null || mapping.isUnbound()) {
            return false;
        }
        try {
            InputConstants.Key key = InputConstants.getKey(mapping.saveString());
            return key != null && key.getType() == InputConstants.Type.MOUSE;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String keyMappingShortLabel(KeyMapping mapping, String fallback) {
        if (mapping == null || mapping.isUnbound()) {
            return fallback;
        }
        int code = keyMappingGlfwCode(mapping);
        if (code >= 0) {
            String label = KeybindManager.getKeyDisplayName(code);
            if (label != null && !label.isBlank() && !"NONE".equals(label)) {
                return label;
            }
        }
        try {
            String translated = mapping.getTranslatedKeyMessage().getString();
            if (translated != null && !translated.isBlank()) {
                String clean = translated.trim().toUpperCase(Locale.ROOT);
                return clean.length() > 6 ? clean.substring(0, 6) : clean;
            }
        } catch (Throwable ignored) {
            // Fallback below
        }
        return fallback;
    }

    static String formatDurationMmSs(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        int mins = clamped / 60;
        int secs = clamped % 60;
        return String.format(Locale.ROOT, "%d:%02d", mins, secs);
    }
}

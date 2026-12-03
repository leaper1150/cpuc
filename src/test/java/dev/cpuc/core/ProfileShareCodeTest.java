package dev.cpuc.core;

import static org.junit.jupiter.api.Assertions.*;

import dev.cpuc.core.config.ProfileManager;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.ColorSetting;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.ModeSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.module.StringSetting;
import dev.cpuc.core.theme.ThemeManager;
import dev.cpuc.core.theme.ThemePresets;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.zip.GZIPOutputStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.glfw.GLFW;

class ProfileShareCodeTest {

    enum TestStyle { COMPACT, EXPANDED, MINIMAL }

    static final class SampleHudModule extends HudModule {
        final BoolSetting showBackground = boolSetting("show_bg", "Show Background", "Render glass card", true);
        final NumberSetting fontSize = numberSetting("font_size", "Font Size", "Text scale", 12.0, 8.0, 24.0, 0.5, "px");
        final ModeSetting<TestStyle> style = modeSetting("style", "Style", "Widget layout", TestStyle.COMPACT);
        final ColorSetting accent = colorSetting("accent", "Accent", "Custom accent", 0xFF3CF2C8, true);
        final StringSetting label = stringSetting("label", "Label", "Custom header", "TOTEMS", 32, "Label");

        SampleHudModule() {
            super("totem_hud", "Totem Counter", "Tracks totem counts", true, 0.0f, 0.0f, 8.0f, 8.0f, 96.0f, 28.0f);
        }

        @Override
        public void renderHud(GuiGraphicsExtractor graphics, float delta, boolean previewMode) {
            // Headless unit test stub
        }
    }

    static final class SensitiveCombatModule extends Module {
        SensitiveCombatModule() {
            super("crystal_opt", "Crystal Optimizer", "Server-sensitive combat tool", Category.COMBAT, false, true, "Blocked on competitive servers", -1, BindMode.TOGGLE);
        }
    }

    private record Harness(
        ModuleManager modules,
        ThemeManager themes,
        KeybindManager keybinds,
        ProfileManager profiles,
        SampleHudModule hud,
        SensitiveCombatModule sensitive
    ) {
        static Harness create(Path dir) {
            ModuleManager mm = new ModuleManager();
            SampleHudModule hud = mm.register(new SampleHudModule());
            SensitiveCombatModule sensitive = mm.register(new SensitiveCombatModule());
            ThemeManager tm = new ThemeManager();
            KeybindManager km = new KeybindManager(mm);
            ProfileManager pm = new ProfileManager(dir, mm, tm, km);
            return new Harness(mm, tm, km, pm, hud, sensitive);
        }
    }

    @Test
    void fullProfileAndShareCodeRoundTripPreservesAllSettings(@TempDir Path tempDir) throws IOException {
        Harness src = Harness.create(tempDir.resolve("src"));

        // Customize state, theme, global keybind, HUD layout, and every setting type
        src.profiles().setCompetitiveSafeMode(true);
        src.profiles().setCustomTitleScreen(false);
        src.profiles().setTactileUiSounds(false);
        src.profiles().setBorderlessFullscreen(true);
        src.profiles().saveState();

        src.themes().applyPreset(ThemePresets.CYBER_ROSE);
        src.themes().setCornerRadius(13.5f);
        src.themes().setGlassOpacity(0.71f);

        src.keybinds().requireGlobalSetting(KeybindManager.BIND_ZOOM).set(GLFW.GLFW_KEY_Z);
        src.keybinds().requireGlobalSetting(KeybindManager.BIND_ZOOM).setBindMode(BindMode.TOGGLE);

        src.hud().setEnabled(false);
        src.hud().getKeybind().set(GLFW.GLFW_KEY_T);
        src.hud().getKeybind().setBindMode(BindMode.HOLD);
        src.hud().setAnchorX(1.0f);
        src.hud().setAnchorY(0.5f);
        src.hud().setOffsetX(-14.0f);
        src.hud().setOffsetY(22.0f);
        src.hud().setScale(1.45f);
        src.hud().showBackground.set(false);
        src.hud().fontSize.set(16.5);
        src.hud().style.set(TestStyle.MINIMAL);
        src.hud().accent.set(0xCCFF4D8D);
        src.hud().accent.setSyncWithThemeAccent(false);
        src.hud().label.set("POPS");

        src.sensitive().setEnabled(true);
        // Competitive safe mode suppresses serverSensitive modules
        assertFalse(src.modules().isEffectivelyEnabled(src.sensitive()));

        src.profiles().saveProfile("cpvp-main");
        assertTrue(src.profiles().profileExists("cpvp-main"));
        assertTrue(src.profiles().listProfiles().contains("cpvp-main"));

        // Export CPUC1 share code
        String shareCode = src.profiles().exportShareCode("cpvp-main");
        assertTrue(shareCode.startsWith(ProfileManager.SHARE_CODE_PREFIX));
        assertFalse(shareCode.contains("+"), "Must use Base64Url encoding");
        assertFalse(shareCode.contains("/"), "Must use Base64Url encoding");

        // Import into a brand-new ProfileManager instance
        Harness dst = Harness.create(tempDir.resolve("dst"));
        dst.profiles().importShareCode(shareCode, "imported-cpvp");

        assertEquals("imported-cpvp", dst.profiles().getActiveProfileName());
        assertTrue(dst.profiles().profileExists("imported-cpvp"));

        assertEquals(src.themes().getTargetTheme(), dst.themes().getTargetTheme());
        assertEquals(GLFW.GLFW_KEY_Z, dst.keybinds().requireGlobalSetting(KeybindManager.BIND_ZOOM).getKeyCode());
        assertEquals(BindMode.TOGGLE, dst.keybinds().requireGlobalSetting(KeybindManager.BIND_ZOOM).getBindMode());

        assertFalse(dst.hud().isEnabled());
        assertEquals(GLFW.GLFW_KEY_T, dst.hud().getKeybind().getKeyCode());
        assertEquals(BindMode.HOLD, dst.hud().getKeybind().getBindMode());
        assertEquals(1.0f, dst.hud().getAnchorX(), 1e-5f);
        assertEquals(0.5f, dst.hud().getAnchorY(), 1e-5f);
        assertEquals(-14.0f, dst.hud().getOffsetX(), 1e-5f);
        assertEquals(22.0f, dst.hud().getOffsetY(), 1e-5f);
        assertEquals(1.45f, dst.hud().getScale(), 1e-5f);

        assertFalse(dst.hud().showBackground.isEnabled());
        assertEquals(16.5, dst.hud().fontSize.getDouble(), 1e-6);
        assertEquals(TestStyle.MINIMAL, dst.hud().style.get());
        assertEquals(0xCCFF4D8D, dst.hud().accent.getArgb());
        assertFalse(dst.hud().accent.isSyncWithThemeAccent());
        assertEquals("POPS", dst.hud().label.get());
        assertTrue(dst.sensitive().isEnabled());

        // Verify state.json reload on src directory
        Harness reloadedState = Harness.create(tempDir.resolve("src"));
        reloadedState.profiles().loadState();
        assertTrue(reloadedState.profiles().isCompetitiveSafeMode());
        assertFalse(reloadedState.profiles().isCustomTitleScreen());
        assertFalse(reloadedState.profiles().isTactileUiSounds());
        assertTrue(reloadedState.profiles().isBorderlessFullscreen());
        assertTrue(reloadedState.modules().isCompetitiveSafeMode());
    }

    @Test
    void rejectsMalformedTruncatedAndZipBombShareCodes(@TempDir Path tempDir) throws IOException {
        Harness h = Harness.create(tempDir);

        // Missing or wrong prefix
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode("", "x"));
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode("CPUC2:abc", "x"));
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode("CPUC1:", "x"));

        // Invalid Base64Url
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode("CPUC1:!!!not-base64!!!", "x"));

        // Corrupt / truncated GZIP payload
        String valid = h.profiles().exportLiveShareCode("default");
        String truncated = valid.substring(0, Math.min(valid.length() - 6, 20));
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode(truncated, "x"));

        // Valid GZIP but invalid JSON structure (missing schemaVersion)
        String badJsonCode = buildRawCode("{\"hello\":\"world\"}");
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode(badJsonCode, "x"));

        // Valid GZIP with unsupported schemaVersion
        String futureVersionCode = buildRawCode("{\"schemaVersion\":99,\"theme\":{}}");
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode(futureVersionCode, "x"));

        // Zip-bomb test: highly compressible payload > 256 KB decompressed (~300 KB of spaces inside JSON)
        String bombJson = "{\"schemaVersion\":1,\"theme\":{},\"pad\":\"" + "A".repeat(300 * 1024) + "\"}";
        String bombCode = buildRawCode(bombJson);
        IllegalArgumentException bombEx = assertThrows(
            IllegalArgumentException.class,
            () -> h.profiles().importShareCode(bombCode, "bomb")
        );
        assertTrue(bombEx.getMessage().contains("256 KB"), "Expected clear 256 KB limit message, got: " + bombEx.getMessage());

        // Path traversal profile name rejected
        assertThrows(IllegalArgumentException.class, () -> h.profiles().importShareCode(valid, "../escape"));
        assertThrows(IllegalArgumentException.class, () -> h.profiles().saveProfile("dir/nested"));
    }

    private static String buildRawCode(String rawUtf8) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(rawUtf8.getBytes(StandardCharsets.UTF_8));
        }
        return ProfileManager.SHARE_CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }
}

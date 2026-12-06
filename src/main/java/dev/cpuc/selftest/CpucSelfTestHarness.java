package dev.cpuc.selftest;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.cpuc.CpucClient;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.theme.ThemePresets;
import dev.cpuc.engine.render.BlurManager;
import dev.cpuc.modules.system.account.AccountSwitcherScreen;
import dev.cpuc.modules.system.account.AccountSwitcherService;
import dev.cpuc.ui.screen.ClickGuiScreen;
import dev.cpuc.ui.screen.CpucMultiplayerScreen;
import dev.cpuc.ui.screen.CpucSingleplayerScreen;
import dev.cpuc.ui.screen.CpucTitleScreen;
import dev.cpuc.ui.screen.HudEditorScreen;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;

/**
 * Autonomous visual & runtime self-test harness. Completely inert during normal gameplay;
 * activates ONLY when launched with {@code -Dcpuc.selftest=true}.
 * Captures native Minecraft framebuffer PNGs of CPUC's screens, logs frame/blur telemetry,
 * and exits cleanly so the QA agent can audit both logs and rendered screenshots.
 */
public final class CpucSelfTestHarness {
    private enum Stage {
        WAIT_TITLE,
        CAPTURE_TITLE,
        OPEN_CLICKGUI,
        CAPTURE_CLICKGUI,
        OPEN_THEME_PICKER,
        CAPTURE_THEME_PICKER,
        OPEN_HUD_EDITOR,
        CAPTURE_HUD_EDITOR,
        OPEN_ACCOUNT_SWITCHER,
        CAPTURE_ACCOUNT_SWITCHER,
        OPEN_SERVER_LIST,
        CAPTURE_SERVER_LIST,
        OPEN_SINGLEPLAYER,
        CAPTURE_SINGLEPLAYER,
        OPEN_KEYBINDS_KEYBOARD,
        CAPTURE_KEYBINDS_KEYBOARD,
        OPEN_TRAINING_LAB,
        CAPTURE_TRAINING_LAB,
        FINISH,
        DONE
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private Stage stage = Stage.WAIT_TITLE;
    private int ticksInStage = 0;
    private boolean capturePending = false;
    private final List<String> capturedFiles = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private final Path outputDir;

    private CpucSelfTestHarness(Path outputDir) {
        this.outputDir = outputDir;
    }

    public static void installIfEnabled() {
        String prop = System.getProperty("cpuc.selftest");
        if (prop == null || prop.equalsIgnoreCase("false") || prop.isBlank()) {
            return;
        }
        Path outDir = Path.of("..", "build", "selftest").toAbsolutePath().normalize();
        try {
            Files.createDirectories(outDir);
        } catch (Exception e) {
            CpucClient.LOGGER.error("[CPUC SelfTest] Failed to create output directory {}", outDir, e);
            return;
        }
        CpucClient.LOGGER.info("[CPUC SelfTest] Armed! Screenshots & report will be written to {}", outDir);
        CpucSelfTestHarness harness = new CpucSelfTestHarness(outDir);
        ClientTickEvents.END_CLIENT_TICK.register(harness::onTick);
    }

    private void onTick(Minecraft mc) {
        if (stage == Stage.DONE || capturePending) {
            return;
        }
        ticksInStage++;
        try {
            switch (stage) {
                case WAIT_TITLE -> {
                    if (mc.gui.overlay() != null) {
                        ticksInStage = 0;
                        return;
                    }
                    Screen current = mc.gui.screen();
                    if (current instanceof CpucTitleScreen && ticksInStage >= 25) {
                        transition(Stage.CAPTURE_TITLE);
                    } else if (ticksInStage >= 80) {
                        if (!(current instanceof CpucTitleScreen)) {
                            mc.gui.setScreen(new CpucTitleScreen());
                        }
                        transition(Stage.CAPTURE_TITLE);
                    }
                }
                case CAPTURE_TITLE -> {
                    grabScreenshot(mc, "01_title_screen.png", Stage.OPEN_CLICKGUI);
                }
                case OPEN_CLICKGUI -> {
                    if (ticksInStage == 1) {
                        mc.gui.setScreen(new ClickGuiScreen(new CpucTitleScreen()));
                    } else if (ticksInStage >= 22) {
                        transition(Stage.CAPTURE_CLICKGUI);
                    }
                }
                case CAPTURE_CLICKGUI -> {
                    grabScreenshot(mc, "02_clickgui_aurora.png", Stage.OPEN_THEME_PICKER);
                }
                case OPEN_THEME_PICKER -> {
                    if (ticksInStage == 1) {
                        Screen s = mc.gui.screen();
                        if (s instanceof ClickGuiScreen clickGui) {
                            clickGui.setThemePickerVisible(true);
                        }
                        CpucClient.getInstance().themeManager().applyPreset(ThemePresets.AMETHYST.id());
                    } else if (ticksInStage >= 28) {
                        transition(Stage.CAPTURE_THEME_PICKER);
                    }
                }
                case CAPTURE_THEME_PICKER -> {
                    grabScreenshot(mc, "03_theme_picker_amethyst.png", Stage.OPEN_HUD_EDITOR);
                }
                case OPEN_HUD_EDITOR -> {
                    if (ticksInStage == 1) {
                        CpucClient.getInstance().themeManager().applyPreset(ThemePresets.AURORA.id());
                        CpucClient.getInstance().themeManager().snapToTarget();
                        mc.gui.setScreen(new HudEditorScreen(new CpucTitleScreen()));
                    } else if (ticksInStage >= 20) {
                        transition(Stage.CAPTURE_HUD_EDITOR);
                    }
                }
                case CAPTURE_HUD_EDITOR -> {
                    grabScreenshot(mc, "04_hud_editor.png", Stage.OPEN_ACCOUNT_SWITCHER);
                }
                case OPEN_ACCOUNT_SWITCHER -> {
                    if (ticksInStage == 1) {
                        mc.gui.setScreen(new AccountSwitcherScreen(new CpucTitleScreen(), AccountSwitcherService.getInstance()));
                    } else if (ticksInStage >= 20) {
                        transition(Stage.CAPTURE_ACCOUNT_SWITCHER);
                    }
                }
                case CAPTURE_ACCOUNT_SWITCHER -> {
                    grabScreenshot(mc, "05_account_switcher.png", Stage.OPEN_SERVER_LIST);
                }
                case OPEN_SERVER_LIST -> {
                    if (ticksInStage == 1) {
                        mc.gui.setScreen(new CpucMultiplayerScreen(new CpucTitleScreen()));
                    } else if (ticksInStage >= 30) {
                        transition(Stage.CAPTURE_SERVER_LIST);
                    }
                }
                case CAPTURE_SERVER_LIST -> {
                    grabScreenshot(mc, "06_server_list.png", Stage.OPEN_SINGLEPLAYER);
                }
                case OPEN_SINGLEPLAYER -> {
                    if (ticksInStage == 1) {
                        mc.gui.setScreen(new CpucSingleplayerScreen(new CpucTitleScreen()));
                    } else if (ticksInStage >= 25) {
                        transition(Stage.CAPTURE_SINGLEPLAYER);
                    }
                }
                case CAPTURE_SINGLEPLAYER -> {
                    grabScreenshot(mc, "07_singleplayer.png", Stage.OPEN_KEYBINDS_KEYBOARD);
                }
                case OPEN_KEYBINDS_KEYBOARD -> {
                    if (ticksInStage == 1) {
                        ClickGuiScreen gui = new ClickGuiScreen(new CpucTitleScreen());
                        gui.selectKeybindsTab();
                        mc.gui.setScreen(gui);
                    } else if (ticksInStage >= 24) {
                        transition(Stage.CAPTURE_KEYBINDS_KEYBOARD);
                    }
                }
                case CAPTURE_KEYBINDS_KEYBOARD -> {
                    grabScreenshot(mc, "08_keybinds_keyboard.png", Stage.OPEN_TRAINING_LAB);
                }
                case OPEN_TRAINING_LAB -> {
                    if (ticksInStage == 1) {
                        ClickGuiScreen gui = new ClickGuiScreen(new CpucTitleScreen());
                        gui.selectCategory(Category.TRAINING);
                        mc.gui.setScreen(gui);
                    } else if (ticksInStage >= 24) {
                        transition(Stage.CAPTURE_TRAINING_LAB);
                    }
                }
                case CAPTURE_TRAINING_LAB -> {
                    grabScreenshot(mc, "09_training_lab.png", Stage.FINISH);
                }
                case FINISH -> {
                    writeReport(mc);
                    transition(Stage.DONE);
                    CpucClient.LOGGER.info("[CPUC SelfTest] Complete! Shutting down cleanly.");
                    mc.stop();
                }
                case DONE -> {
                }
            }
        } catch (Throwable t) {
            CpucClient.LOGGER.error("[CPUC SelfTest] Stage {} threw exception", stage, t);
            errors.add(stage + ": " + t.getClass().getSimpleName() + ": " + t.getMessage());
            writeReport(mc);
            stage = Stage.DONE;
            mc.stop();
        }
    }

    private void transition(Stage next) {
        this.stage = next;
        this.ticksInStage = 0;
    }

    private void grabScreenshot(Minecraft mc, String fileName, Stage nextStage) {
        capturePending = true;
        File dirFile = outputDir.toFile();
        Screenshot.grab(dirFile, fileName, mc.gameRenderer.mainRenderTarget(), 1, component -> {
            Path actual = outputDir.resolve("screenshots").resolve(fileName);
            Path target = outputDir.resolve(fileName);
            try {
                if (Files.exists(actual)) {
                    Files.move(actual, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception e) {
                errors.add("Move screenshot " + fileName + ": " + e.getMessage());
            }
            capturedFiles.add(target.toString());
            CpucClient.LOGGER.info("[CPUC SelfTest] Captured {}", target);
            mc.execute(() -> {
                capturePending = false;
                transition(nextStage);
            });
        });
    }

    private void writeReport(Minecraft mc) {
        try {
            JsonObject root = new JsonObject();
            root.addProperty("status", errors.isEmpty() ? "PASS" : "FAIL");
            root.addProperty("version", CpucClient.VERSION);
            root.addProperty("moduleCount", CpucClient.getInstance().moduleManager().getAll().size());
            root.addProperty("hudModuleCount", CpucClient.getInstance().moduleManager().getHudModules().size());
            root.addProperty("themePresetCount", ThemePresets.all().size());
            root.addProperty("blurReady", BlurManager.getInstance().isBlurReady());
            root.addProperty("lastBlurTimeMs", BlurManager.getInstance().getLastBlurTimeMs());
            root.addProperty("windowWidth", mc.getWindow() != null ? mc.getWindow().getWidth() : 0);
            root.addProperty("windowHeight", mc.getWindow() != null ? mc.getWindow().getHeight() : 0);

            JsonArray shots = new JsonArray();
            for (String f : capturedFiles) {
                shots.add(f);
            }
            root.add("screenshots", shots);

            JsonArray errs = new JsonArray();
            for (String e : errors) {
                errs.add(e);
            }
            root.add("errors", errs);

            Files.writeString(
                outputDir.resolve("selftest-report.json"),
                GSON.toJson(root),
                StandardCharsets.UTF_8
            );
        } catch (Exception e) {
            CpucClient.LOGGER.error("[CPUC SelfTest] Failed to write selftest-report.json", e);
        }
    }
}

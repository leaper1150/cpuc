package dev.cpuc;

import dev.cpuc.core.config.ProfileManager;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.EventBus;
import dev.cpuc.core.event.HudExtractEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.input.MultiActionBinding;
import dev.cpuc.core.module.HudModule;
import dev.cpuc.core.module.HudSnapEngine;
import dev.cpuc.core.module.ModuleManager;
import dev.cpuc.core.theme.Theme;
import dev.cpuc.core.theme.ThemeManager;
import dev.cpuc.core.window.BorderlessWindowManager;
import dev.cpuc.engine.asset.AssetOverrideManager;
import dev.cpuc.engine.render.BlurManager;
import dev.cpuc.engine.render.CornerRadii;
import dev.cpuc.engine.render.GlassStyle;
import dev.cpuc.engine.render.SdfRenderPipelines;
import dev.cpuc.modules.animations.M1AnimCameraModules;
import dev.cpuc.modules.hud.M1HudModules;
import dev.cpuc.modules.hud.ext.M2HudModules;
import dev.cpuc.modules.qol.M2QolModules;
import dev.cpuc.modules.system.M3SystemModules;
import dev.cpuc.modules.training.PracticeArenaManager;
import dev.cpuc.modules.training.QuickAnchorModule;
import dev.cpuc.modules.training.QuickTotemModule;
import dev.cpuc.modules.training.TrainingModules;
import dev.cpuc.modules.visuals.M1VisualsClarityModules;
import dev.cpuc.modules.visuals.ext.M2VisualsModules;
import dev.cpuc.selftest.CpucSelfTestHarness;
import dev.cpuc.ui.screen.ClickGuiScreen;
import dev.cpuc.ui.screen.HudEditorScreen;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class CpucClient implements ClientModInitializer {
    public static final String MOD_ID = "cpuc";
    public static final String CLIENT_NAME = "CPUC";
    public static final String CLIENT_SUBTITLE = "Crystal PvP Utility Client";
    public static final String VERSION = "0.4.0-alpha+26.2";
    public static final Logger LOGGER = LoggerFactory.getLogger(CLIENT_NAME);

    private static CpucClient instance;

    private EventBus eventBus;
    private ThemeManager themeManager;
    private ModuleManager moduleManager;
    private KeybindManager keybindManager;
    private ProfileManager profileManager;
    private BorderlessWindowManager windowManager;

    private long tickCounter = 0L;
    private long lastFrameNanos = System.nanoTime();
    private float frameDeltaSeconds = 1.0f / 60.0f;
    private float elapsedSeconds = 0.0f;
    private static final long SAME_FRAME_THRESHOLD_NS = 2_000_000L; // 2ms dedup so HUD + Screen share 1 dt/frame
    private int lastDockScreenW = -1;
    private int lastDockScreenH = -1;
    private boolean dockLayoutDirty = true;

    @Override
    public void onInitializeClient() {
        instance = this;
        LOGGER.info("[{}] Initializing {} v{} for Minecraft 26.2", CLIENT_NAME, CLIENT_SUBTITLE, VERSION);

        // Register native Blaze3D GLSL 330 SDF & Kawase pipelines prior to ShaderManager precompile
        SdfRenderPipelines.init();

        Path configDir = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);

        this.eventBus = new EventBus();
        this.themeManager = new ThemeManager();
        this.moduleManager = new ModuleManager();
        this.keybindManager = new KeybindManager(this.moduleManager);
        this.profileManager = new ProfileManager(configDir, this.moduleManager, this.themeManager, this.keybindManager);
        this.windowManager = new BorderlessWindowManager();

        // Register all module suites (Milestones 1, 2, and 3)
        registerModules(configDir);

        // Load saved client state & active profile
        try {
            this.profileManager.loadAll();
        } catch (Exception e) {
            LOGGER.warn("[{}] Failed to load saved profiles; using defaults", CLIENT_NAME, e);
        }
        this.moduleManager.setCompetitiveSafeMode(this.profileManager.isCompetitiveSafeMode());

        // Ensure hot-swappable asset override directory exists
        AssetOverrideManager.getInstance().getAssetsDirectory();

        // Register global keybind triggers & Fabric lifecycle hooks
        registerGlobalKeyActions();
        registerLifecycleHooks();
        registerHudLayer();
        CpucSelfTestHarness.installIfEnabled();
    }

    private void registerModules(Path configDir) {
        M1HudModules.registerAll(this.moduleManager, this.eventBus);
        M1VisualsClarityModules.registerAll(this.moduleManager, this.eventBus);
        M1AnimCameraModules.registerAll(this.moduleManager, this.eventBus, this.keybindManager);
        M2HudModules.registerAll(this.moduleManager, this.eventBus, this.keybindManager);
        M2VisualsModules.registerAll(this.moduleManager, this.eventBus);
        M2QolModules.registerAll(this.moduleManager, this.eventBus, this.keybindManager);
        M3SystemModules.registerAll(this.moduleManager, this.eventBus, configDir);
        TrainingModules.registerAll(this.moduleManager, this.eventBus, this.keybindManager, configDir);
        LOGGER.info("[{}] Registered {} modules ({} HUD widgets)",
            CLIENT_NAME,
            this.moduleManager.getAll().size(),
            this.moduleManager.getHudModules().size());
    }

    private void registerGlobalKeyActions() {
        this.keybindManager.onGlobalTrigger(KeybindManager.BIND_CLICKGUI, () -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.gui == null) {
                return;
            }
            if (mc.gui.screen() instanceof ClickGuiScreen) {
                mc.gui.screen().onClose();
            } else if (mc.gui.screen() == null) {
                playTactileClick(1.15f);
                mc.gui.setScreen(new ClickGuiScreen(null));
            }
        });

        this.keybindManager.onGlobalTrigger(KeybindManager.BIND_HUD_EDITOR, () -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.gui == null) {
                return;
            }
            if (mc.gui.screen() instanceof HudEditorScreen) {
                mc.gui.screen().onClose();
            } else if (mc.gui.screen() == null) {
                playTactileClick(1.20f);
                mc.gui.setScreen(new HudEditorScreen(null));
            }
        });

        this.keybindManager.setExternalActionHandler(step -> {
            if (step == null || step.type() == null || step.targetId() == null) {
                return;
            }
            switch (step.type()) {
                case SWITCH_THEME -> {
                    themeManager.applyPreset(step.targetId());
                    playTactileClick(1.25f);
                }
                case SWITCH_PROFILE -> {
                    try {
                        profileManager.loadProfile(step.targetId());
                        markHudLayoutDirty();
                        playTactileClick(1.18f);
                    } catch (Exception e) {
                        LOGGER.warn("[{}] Multi-action profile switch failed for {}", CLIENT_NAME, step.targetId(), e);
                    }
                }
                case START_DRILL -> {
                    String target = step.targetId().toUpperCase(java.util.Locale.ROOT);
                    Minecraft mc = Minecraft.getInstance();
                    if ("QUICK_ANCHOR".equals(target) || "ANCHOR_SPAM".equals(target)) {
                        moduleManager.getByClass(QuickAnchorModule.class).ifPresent(m -> {
                            m.toggle();
                            if (m.isEnabled()) {
                                PracticeArenaManager.getInstance().applyArenaMode(PracticeArenaManager.ArenaMode.QUICK_ANCHOR, mc);
                            }
                        });
                    } else if ("DOUBLE_HAND".equals(target)) {
                        moduleManager.getByClass(QuickTotemModule.class).ifPresent(m -> {
                            if (m.isPracticeRunning() && m.getPracticeMode() == QuickTotemModule.PracticeMode.DOUBLE_HAND) {
                                m.stopPractice();
                            } else {
                                m.startPractice(QuickTotemModule.PracticeMode.DOUBLE_HAND);
                            }
                        });
                    } else if ("ESCALATING_TOTEM".equals(target)) {
                        moduleManager.getByClass(QuickTotemModule.class).ifPresent(m -> {
                            if (m.isPracticeRunning() && m.getPracticeMode() == QuickTotemModule.PracticeMode.ESCALATING) {
                                m.stopPractice();
                            } else {
                                m.startPractice(QuickTotemModule.PracticeMode.ESCALATING);
                            }
                        });
                    } else {
                        moduleManager.getByClass(QuickTotemModule.class).ifPresent(m -> {
                            if (m.isPracticeRunning() && m.getPracticeMode() == QuickTotemModule.PracticeMode.OFFHAND_RETOTEM) {
                                m.stopPractice();
                            } else {
                                m.startPractice(QuickTotemModule.PracticeMode.OFFHAND_RETOTEM);
                            }
                        });
                    }
                    playTactileClick(1.28f);
                }
                default -> {
                }
            }
        });
    }

    private void registerLifecycleHooks() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            tickCounter++;
            eventBus.post(new ClientTickEvent(tickCounter, client.level != null && client.player != null));
        });

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            if (profileManager.getState().isBorderlessFullscreen() && client.getWindow() != null) {
                windowManager.setBorderlessEnabled(client.getWindow().handle(), true);
            }
            if (client.getWindow() != null) {
                windowManager.applyRawMouseMotion(client.getWindow().handle(), true);
            }
            applyFirstBootPvpOptionDefaults(client);
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            try {
                profileManager.saveState();
                profileManager.saveProfile(profileManager.getActiveProfileName());
            } catch (Exception e) {
                LOGGER.warn("[{}] Failed to save profile on shutdown", CLIENT_NAME, e);
            }
            BlurManager.getInstance().close();
            AssetOverrideManager.getInstance().reloadAssets();
        });
    }

    /**
     * Applies clean competitive PvP defaults once on first boot:
     * Damage Tilt 0%, FOV Effects 20%, View Bobbing OFF.
     * Persists a one-time flag so any future user overrides in Video/Accessibility settings are respected.
     */
    public void applyFirstBootPvpOptionDefaults(Minecraft client) {
        if (client == null || client.options == null || profileManager == null) {
            return;
        }
        if (profileManager.getState().isPvpOptionsApplied()) {
            return;
        }
        try {
            client.options.damageTiltStrength().set(0.0);
            client.options.fovEffectScale().set(0.20);
            client.options.bobView().set(false);
            client.options.save();
            profileManager.getState().setPvpOptionsApplied(true);
            profileManager.saveState();
            LOGGER.info("[{}] Applied clean first-boot PvP defaults (Damage Tilt 0%, FOV Effects 20%, View Bobbing OFF)", CLIENT_NAME);
        } catch (Throwable t) {
            LOGGER.warn("[{}] Failed to apply first-boot PvP option defaults", CLIENT_NAME, t);
        }
    }

    private void registerHudLayer() {
        HudElementRegistry.addLast(
            Identifier.fromNamespaceAndPath(MOD_ID, "hud_widgets"),
            (graphics, deltaTracker) -> renderHudWidgets(graphics, deltaTracker.getGameTimeDeltaPartialTick(true))
        );
    }

    private void renderHudWidgets(GuiGraphicsExtractor graphics, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        advanceFrameClock();
        BlurManager.getInstance().beginFrame();

        // Capture shared 1-pass Kawase blur backdrop once if any enabled HUD needs frost
        Theme theme = themeManager.getRenderedTheme();
        boolean blurActive = theme.blurStrength() > 0.01f;
        BlurManager.getInstance().setEnabled(blurActive);
        if (blurActive && hasAnyEnabledHud()) {
            BlurManager.getInstance().captureBackdrop(theme.blurStrength());
        }

        int screenW = graphics.guiWidth();
        int screenH = graphics.guiHeight();
        if (dockLayoutDirty || screenW != lastDockScreenW || screenH != lastDockScreenH) {
            refreshHudDockStates(screenW, screenH);
        }

        boolean safeMode = moduleManager.isCompetitiveSafeMode();
        for (HudModule hud : moduleManager.getHudModules()) {
            if (!hud.isEffectivelyEnabled(safeMode)) {
                continue;
            }
            hud.renderHud(graphics, partialTick, false);
        }

        eventBus.post(new HudExtractEvent(graphics, partialTick, screenW, screenH));
    }

    public void advanceFrameClock() {
        long now = System.nanoTime();
        long elapsedNs = now - lastFrameNanos;
        // Guard: when HUD and Screen (ClickGUI / HUD Editor) both render in the same frame,
        // reuse the frame's already-computed dt instead of resetting dt to 0.0005s!
        if (elapsedNs < SAME_FRAME_THRESHOLD_NS) {
            return;
        }
        float dt = elapsedNs / 1_000_000_000.0f;
        lastFrameNanos = now;
        frameDeltaSeconds = Math.max(0.001f, Math.min(dt, 0.05f));
        elapsedSeconds += frameDeltaSeconds;
        themeManager.tick(frameDeltaSeconds);
    }

    public boolean hasAnyEnabledHud() {
        boolean safeMode = moduleManager.isCompetitiveSafeMode();
        for (HudModule hud : moduleManager.getHudModules()) {
            if (hud.isEffectivelyEnabled(safeMode)) {
                return true;
            }
        }
        return false;
    }

    public void markHudLayoutDirty() {
        this.dockLayoutDirty = true;
    }

    public void refreshHudDockStates(int screenW, int screenH) {
        List<HudModule> active = moduleManager.getHudModules().stream()
            .filter(h -> h.isEffectivelyEnabled(moduleManager.isCompetitiveSafeMode()))
            .toList();
        HudSnapEngine.applyMergedDockStates(active, screenW, screenH, 2.0f);
        this.lastDockScreenW = screenW;
        this.lastDockScreenH = screenH;
        this.dockLayoutDirty = false;
    }

    public static CpucClient getInstance() {
        return instance;
    }

    public EventBus eventBus() {
        return eventBus;
    }

    public ThemeManager themeManager() {
        return themeManager;
    }

    public ModuleManager moduleManager() {
        return moduleManager;
    }

    public KeybindManager keybindManager() {
        return keybindManager;
    }

    public ProfileManager profileManager() {
        return profileManager;
    }

    public BorderlessWindowManager windowManager() {
        return windowManager;
    }

    public float frameDeltaSeconds() {
        return frameDeltaSeconds;
    }

    public float elapsedSeconds() {
        return elapsedSeconds;
    }

    public GlassStyle currentGlassStyle() {
        return toGlassStyle(themeManager.getRenderedTheme());
    }

    public static GlassStyle toGlassStyle(Theme theme) {
        return new GlassStyle(
            theme.accentPrimary(),
            theme.accentSecondary(),
            theme.accentTertiary(),
            theme.glassBaseColor(),
            theme.glassOpacity(),
            theme.blurStrength(),
            theme.grainIntensity(),
            theme.cornerRadius(),
            theme.borderOpacity(),
            theme.shadowOpacity(),
            theme.cardShaderIntensity()
        );
    }

    public CornerRadii cornerRadii(HudModule hud) {
        float base = themeManager.getRenderedTheme().cornerRadius();
        return CornerRadii.merged(
            base,
            hud.isDockedTop(),
            hud.isDockedRight(),
            hud.isDockedBottom(),
            hud.isDockedLeft()
        );
    }

    public void playTactileClick(float pitch) {
        if (!profileManager.getState().isTactileUiSounds()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.28f));
        }
    }

    public void playTactileClick() {
        playTactileClick(1.22f);
    }

    public void saveActiveProfileQuietly() {
        try {
            profileManager.saveState();
            profileManager.saveProfile(profileManager.getActiveProfileName());
        } catch (Exception e) {
            LOGGER.warn("[{}] Failed to persist active profile", CLIENT_NAME, e);
        }
    }
}

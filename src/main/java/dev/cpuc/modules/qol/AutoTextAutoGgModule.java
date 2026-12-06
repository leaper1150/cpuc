package dev.cpuc.modules.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.core.event.ChatReceiveEvent;
import dev.cpuc.core.event.ClientTickEvent;
import dev.cpuc.core.event.KeyInputEvent;
import dev.cpuc.core.input.KeybindManager;
import dev.cpuc.core.module.BindMode;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.KeybindSetting;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.NumberSetting;
import dev.cpuc.core.module.StringSetting;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Quick-command chat macros (4 configurable slots with keybinds) and sportsmanship AutoGG.
 * Enforces a strict 1.5s minimum send interval rate-limit and a 10s per-match AutoGG debounce.
 */
public final class AutoTextAutoGgModule extends Module {
    public static final String ID = "autotext_autogg";

    public static final long MIN_SEND_INTERVAL_MS = 1_500L;
    public static final long AUTOGG_DEBOUNCE_MS = 10_000L;

    public static final List<String> MATCH_END_TRIGGERS = List.of(
        "match report",
        "victory!",
        "you won",
        "winner:",
        "game over",
        "1st killer",
        "reward summary",
        "match ended",
        "match complete",
        "duel ended",
        "won the match",
        "won the duel",
        "won the game",
        "elo changes"
    );

    private static final Pattern LEGACY_COLOR_CODES = Pattern.compile("§[0-9a-fk-orA-FK-OR]");

    private final StringSetting macro1Cmd;
    private final KeybindSetting macro1Key;
    private final StringSetting macro2Cmd;
    private final KeybindSetting macro2Key;
    private final StringSetting macro3Cmd;
    private final KeybindSetting macro3Key;
    private final StringSetting macro4Cmd;
    private final KeybindSetting macro4Key;

    private final BoolSetting autoGgEnabled;
    private final StringSetting ggMessage;
    private final NumberSetting delayMs;

    private long lastSendMs = 0L;
    private long lastAutoGgTriggerMs = 0L;
    private long scheduledGgSendAtMs = -1L;

    public AutoTextAutoGgModule() {
        super(
            ID,
            "AutoText & AutoGG",
            "4 quick-command chat macros with 1.5s rate-limit guard, plus automatic end-of-match GG with 10s debounce.",
            Category.CHAT_QOL,
            false
        );

        this.macro1Cmd = stringSetting("macro1_cmd", "Macro 1 Command", "Chat text or /command sent when Macro 1 key is pressed.", "/hub", 256, "/hub");
        this.macro1Key = register(new KeybindSetting("macro1_key", "Macro 1 Keybind", "Keybind to trigger Macro 1.", KeybindSetting.UNBOUND, BindMode.TOGGLE));

        this.macro2Cmd = stringSetting("macro2_cmd", "Macro 2 Command", "Chat text or /command sent when Macro 2 key is pressed.", "/requeue", 256, "/requeue");
        this.macro2Key = register(new KeybindSetting("macro2_key", "Macro 2 Keybind", "Keybind to trigger Macro 2.", KeybindSetting.UNBOUND, BindMode.TOGGLE));

        this.macro3Cmd = stringSetting("macro3_cmd", "Macro 3 Command", "Chat text or /command sent when Macro 3 key is pressed.", "", 256, "/command or message");
        this.macro3Key = register(new KeybindSetting("macro3_key", "Macro 3 Keybind", "Keybind to trigger Macro 3.", KeybindSetting.UNBOUND, BindMode.TOGGLE));

        this.macro4Cmd = stringSetting("macro4_cmd", "Macro 4 Command", "Chat text or /command sent when Macro 4 key is pressed.", "", 256, "/command or message");
        this.macro4Key = register(new KeybindSetting("macro4_key", "Macro 4 Keybind", "Keybind to trigger Macro 4.", KeybindSetting.UNBOUND, BindMode.TOGGLE));

        this.autoGgEnabled = boolSetting("autogg_enabled", "AutoGG", "Automatically send a GG message when a match ends.", true);
        this.ggMessage = stringSetting("gg_message", "GG Message", "Message sent by AutoGG at match end.", "gg", 64, "gg");
        this.delayMs = numberSetting("delay_ms", "AutoGG Delay", "Delay before sending the GG message after a match ends.", 350.0, 0.0, 3000.0, 50.0, "ms");
    }

    @Override
    public void onDisable() {
        scheduledGgSendAtMs = -1L;
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    public void onKeyInput(KeyInputEvent event) {
        if (!isModuleActive() || event.isScreenOpen() || event.getAction() != KeybindManager.ACTION_PRESS) {
            return;
        }
        int key = event.getKeyCode();
        if (key == KeybindSetting.UNBOUND) {
            return;
        }

        if (tryRunMacro(key, macro1Key, macro1Cmd)) return;
        if (tryRunMacro(key, macro2Key, macro2Cmd)) return;
        if (tryRunMacro(key, macro3Key, macro3Cmd)) return;
        tryRunMacro(key, macro4Key, macro4Cmd);
    }

    private boolean tryRunMacro(int pressedKey, KeybindSetting bind, StringSetting commandSetting) {
        if (!bind.isBound() || bind.getKeyCode() != pressedKey) {
            return false;
        }
        String text = commandSetting.get();
        if (text == null || text.isBlank()) {
            return false;
        }
        sendRateLimited(text.trim(), System.currentTimeMillis());
        return true;
    }

    public void onChatReceive(ChatReceiveEvent event) {
        if (!isModuleActive() || !autoGgEnabled.get() || event.isOverlay() || event.isCancelled()) {
            return;
        }
        String text = event.getRawText();
        if (!matchesAutoGgTrigger(text)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAutoGgTriggerMs < AUTOGG_DEBOUNCE_MS) {
            return;
        }
        lastAutoGgTriggerMs = now;
        scheduledGgSendAtMs = now + Math.max(0L, Math.round(delayMs.getDouble()));
    }

    public void onClientTick(ClientTickEvent event) {
        if (!event.inWorld() || !isModuleActive()) {
            scheduledGgSendAtMs = -1L;
            return;
        }
        if (scheduledGgSendAtMs > 0L) {
            long now = System.currentTimeMillis();
            if (now >= scheduledGgSendAtMs) {
                scheduledGgSendAtMs = -1L;
                String msg = ggMessage.get();
                if (msg != null && !msg.isBlank()) {
                    sendRateLimited(msg.trim(), now);
                }
            }
        }
    }

    /**
     * Pure-Java check matching standard match-end server announcements.
     */
    public static boolean matchesAutoGgTrigger(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return false;
        }
        String clean = LEGACY_COLOR_CODES.matcher(rawMessage).replaceAll("").trim().toLowerCase(Locale.ROOT);
        // Ignore normal player chat lines (e.g. "PlayerName: winner: lol" or "<Player> gg")
        if (clean.startsWith("<") && clean.contains(">")) {
            return false;
        }
        int colon = clean.indexOf(':');
        if (colon > 0 && colon < 24) {
            String before = clean.substring(0, colon).trim();
            boolean isServerBanner = before.contains("winner") || before.contains("match")
                || before.contains("elo") || before.contains("►") || before.contains("»");
            if (!isServerBanner && !before.contains(" ")) {
                return false;
            }
        }
        for (String trigger : MATCH_END_TRIGGERS) {
            if (clean.contains(trigger)) {
                return true;
            }
        }
        return false;
    }

    public boolean canSendNow(long nowMs) {
        return nowMs - lastSendMs >= MIN_SEND_INTERVAL_MS;
    }

    private boolean sendRateLimited(String text, long nowMs) {
        if (text == null || text.isBlank() || !canSendNow(nowMs)) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return false;
        }
        LocalPlayer player = mc.player;
        if (player.connection == null) {
            return false;
        }

        lastSendMs = nowMs;
        if (text.startsWith("/")) {
            String cmd = text.substring(1).trim();
            if (!cmd.isEmpty()) {
                player.connection.sendCommand(cmd);
                return true;
            }
            return false;
        } else {
            player.connection.sendChat(text);
            return true;
        }
    }

    public StringSetting macro1Cmd() { return macro1Cmd; }
    public KeybindSetting macro1Key() { return macro1Key; }
    public StringSetting macro2Cmd() { return macro2Cmd; }
    public KeybindSetting macro2Key() { return macro2Key; }
    public StringSetting macro3Cmd() { return macro3Cmd; }
    public KeybindSetting macro3Key() { return macro3Key; }
    public StringSetting macro4Cmd() { return macro4Cmd; }
    public KeybindSetting macro4Key() { return macro4Key; }
    public BoolSetting autoGgEnabled() { return autoGgEnabled; }
    public StringSetting ggMessage() { return ggMessage; }
    public NumberSetting delayMs() { return delayMs; }
}

package dev.cpuc.modules.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import dev.cpuc.core.module.StringSetting;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * Client-side username masking for streamers and content creators.
 * Rewrites the local player's username to a configurable alias across chat messages,
 * scoreboard sidebar entries, and the player tab list while preserving all text styles.
 */
public final class NameProtectModule extends Module {
    public static final String ID = "name_protect";

    private final StringSetting customAlias;
    private final BoolSetting maskChat;
    private final BoolSetting maskScoreboard;
    private final BoolSetting maskTabList;

    private String cachedRealName = null;
    private Pattern cachedPattern = null;

    public NameProtectModule() {
        super(
            ID,
            "Name Protect",
            "Mask your real username client-side across chat, scoreboard, and tab list for streaming & recording.",
            Category.CHAT_QOL,
            false
        );

        this.customAlias = stringSetting(
            "custom_alias",
            "Custom Alias",
            "Replacement display name shown locally instead of your Minecraft username.",
            "CPUCPlayer",
            32,
            "CPUCPlayer"
        );
        this.maskChat = boolSetting(
            "mask_chat",
            "Mask Chat",
            "Replace your username in incoming chat messages.",
            true
        );
        this.maskScoreboard = boolSetting(
            "mask_scoreboard",
            "Mask Scoreboard",
            "Replace your username in scoreboard sidebar titles and rows.",
            true
        );
        this.maskTabList = boolSetting(
            "mask_tab_list",
            "Mask Tab List",
            "Replace your username in player tab list rows, headers, and footers.",
            true
        );
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    public Component maskChatComponent(Component component) {
        if (!isModuleActive() || !maskChat.get()) {
            return component;
        }
        return maskComponent(component);
    }

    public Component maskScoreboardComponent(Component component) {
        if (!isModuleActive() || !maskScoreboard.get()) {
            return component;
        }
        return maskComponent(component);
    }

    public Component maskTabComponent(Component component) {
        if (!isModuleActive() || !maskTabList.get()) {
            return component;
        }
        return maskComponent(component);
    }

    public String getEffectiveAlias() {
        String alias = customAlias.get();
        return (alias == null || alias.isBlank()) ? "CPUCPlayer" : alias.trim();
    }

    public String resolveLocalUsername() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return null;
        }
        if (mc.player != null && mc.player.getGameProfile() != null) {
            String profileName = mc.player.getGameProfile().name();
            if (profileName != null && !profileName.isBlank()) {
                return profileName;
            }
        }
        if (mc.getUser() != null) {
            String userName = mc.getUser().getName();
            if (userName != null && !userName.isBlank()) {
                return userName;
            }
        }
        return null;
    }

    /**
     * Rewrites occurrences of the local player's username inside {@code input} while preserving
     * per-span {@link Style} (colors, fonts, hover/click actions, formatting).
     */
    public Component maskComponent(Component input) {
        if (input == null) {
            return null;
        }
        String realName = resolveLocalUsername();
        String alias = getEffectiveAlias();
        if (realName == null || realName.isEmpty() || realName.equalsIgnoreCase(alias)) {
            return input;
        }
        String plain = input.getString();
        if (!containsIgnoreCase(plain, realName)) {
            return input;
        }

        Pattern pattern = patternFor(realName);
        String quotedAlias = Matcher.quoteReplacement(alias);
        MutableComponent rebuilt = Component.empty();
        input.visit((style, text) -> {
            if (text != null && !text.isEmpty()) {
                String replaced = containsIgnoreCase(text, realName)
                    ? pattern.matcher(text).replaceAll(quotedAlias)
                    : text;
                rebuilt.append(Component.literal(replaced).withStyle(style));
            }
            return Optional.empty();
        }, Style.EMPTY);
        return rebuilt;
    }

    /**
     * Pure-Java helper replacing all case-insensitive occurrences of {@code realName} with {@code alias}.
     */
    public static String maskText(String input, String realName, String alias) {
        if (input == null || input.isEmpty() || realName == null || realName.isEmpty()) {
            return input;
        }
        String safeAlias = (alias == null || alias.isBlank()) ? "CPUCPlayer" : alias;
        if (!containsIgnoreCase(input, realName)) {
            return input;
        }
        Pattern p = Pattern.compile(Pattern.quote(realName), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return p.matcher(input).replaceAll(Matcher.quoteReplacement(safeAlias));
    }

    private Pattern patternFor(String realName) {
        if (cachedPattern == null || !realName.equals(cachedRealName)) {
            cachedRealName = realName;
            cachedPattern = Pattern.compile(Pattern.quote(realName), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
        return cachedPattern;
    }

    private static boolean containsIgnoreCase(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty() || haystack.length() < needle.length()) {
            return false;
        }
        return haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    public StringSetting customAlias() {
        return customAlias;
    }

    public BoolSetting maskChat() {
        return maskChat;
    }

    public BoolSetting maskScoreboard() {
        return maskScoreboard;
    }

    public BoolSetting maskTabList() {
        return maskTabList;
    }
}

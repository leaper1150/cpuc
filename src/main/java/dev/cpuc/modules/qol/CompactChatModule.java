package dev.cpuc.modules.qol;

import dev.cpuc.CpucClient;
import dev.cpuc.core.module.BoolSetting;
import dev.cpuc.core.module.Category;
import dev.cpuc.core.module.Module;
import java.time.LocalTime;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * Clean, high-utility chat enhancements:
 * <ul>
 *   <li>Consecutive duplicate message collapsing ({@code <msg> [x3]})</li>
 *   <li>Compact {@code [HH:mm]} timestamps</li>
 *   <li>Keep chat history across disconnects &amp; server switches</li>
 *   <li>Click-to-copy hover tooltip &amp; clipboard click event on chat messages</li>
 *   <li>Live in-chat search filter bar inside {@code ChatScreen}</li>
 * </ul>
 */
public final class CompactChatModule extends Module {
    public static final String ID = "compact_chat";

    private final BoolSetting collapseDuplicates;
    private final BoolSetting showTimestamps;
    private final BoolSetting keepChatOnDisconnect;
    private final BoolSetting clickToCopy;
    private final BoolSetting chatSearch;

    private final CompactChatDeduplicator deduplicator = new CompactChatDeduplicator();
    private String activeSearchQuery = "";

    public CompactChatModule() {
        super(
            ID,
            "Compact Chat",
            "Collapse consecutive duplicate messages into [xN], add [HH:mm] timestamps, keep chat on disconnect, click-to-copy, and search chat.",
            Category.CHAT_QOL,
            true
        );

        this.collapseDuplicates = boolSetting(
            "collapse_duplicates",
            "Collapse Duplicates",
            "Merge consecutive identical chat messages into a single line with an [xN] counter.",
            true
        );
        this.showTimestamps = boolSetting(
            "show_timestamps",
            "Show Timestamps",
            "Prepend a subtle [HH:mm] timestamp to incoming chat messages.",
            true
        );
        this.keepChatOnDisconnect = boolSetting(
            "keep_chat_on_disconnect",
            "Keep Chat on Disconnect",
            "Preserve chat history when switching servers or disconnecting (F3+D still clears manually).",
            true
        );
        this.clickToCopy = boolSetting(
            "click_to_copy",
            "Click to Copy",
            "Attach a hover tooltip and click-to-copy clipboard action to chat lines without overriding existing links.",
            true
        );
        this.chatSearch = boolSetting(
            "chat_search",
            "Chat Search Bar",
            "Show a sleek frosted-glass live search filter bar when chat is open.",
            true
        );
    }

    public boolean isModuleActive() {
        CpucClient cpuc = CpucClient.getInstance();
        return cpuc != null && isEffectivelyEnabled(cpuc.moduleManager().isCompetitiveSafeMode());
    }

    public boolean shouldPreserveOnDisconnect(boolean clearSentHistory) {
        return isModuleActive() && keepChatOnDisconnect.get() && clearSentHistory;
    }

    public boolean isChatSearchEnabled() {
        return isModuleActive() && chatSearch.get();
    }

    public void resetDeduplicator() {
        deduplicator.reset();
    }

    public String getActiveSearchQuery() {
        return activeSearchQuery;
    }

    public void setActiveSearchQuery(String query) {
        this.activeSearchQuery = query == null ? "" : query;
    }

    /**
     * Processed incoming message payload returned to {@code CompactChatMixin}.
     */
    public record DecoratedChatResult(Component message, boolean replacePrevious) {
    }

    /**
     * Applies consecutive deduplication, optional {@code [HH:mm]} timestamp prefix,
     * and optional click-to-copy action to an incoming chat {@link Component}.
     */
    public DecoratedChatResult decorateIncoming(Component incoming) {
        if (incoming == null) {
            return new DecoratedChatResult(Component.empty(), false);
        }
        if (!isModuleActive()) {
            deduplicator.reset();
            return new DecoratedChatResult(incoming, false);
        }

        String rawPlain = incoming.getString();
        boolean replacePrev = false;
        int duplicateCount = 1;

        if (collapseDuplicates.get()) {
            CompactChatDeduplicator.DedupeResult res = deduplicator.process(rawPlain);
            replacePrev = res.duplicate();
            duplicateCount = res.count();
        } else {
            deduplicator.reset();
        }

        MutableComponent result = Component.empty();

        // 1. Optional [HH:mm] timestamp prefix
        if (showTimestamps.get()) {
            String ts = CompactChatDeduplicator.formatTimestamp(LocalTime.now());
            result.append(Component.literal(ts).withStyle(ChatFormatting.DARK_GRAY));
        }

        // 2. Original message body (with click-to-copy fallback if no existing click event)
        MutableComponent body = incoming.copy();
        if (clickToCopy.get()) {
            String copyText = CompactChatDeduplicator.normalizeKey(rawPlain);
            if (!copyText.isEmpty()) {
                Style existing = body.getStyle();
                Style updated = existing;
                if (existing.getClickEvent() == null) {
                    updated = updated.withClickEvent(new ClickEvent.CopyToClipboard(copyText));
                }
                if (existing.getHoverEvent() == null) {
                    updated = updated.withHoverEvent(new HoverEvent.ShowText(
                        Component.literal("Click to copy message").withStyle(ChatFormatting.AQUA)
                    ));
                }
                if (updated != existing) {
                    body.setStyle(updated);
                }
            }
        }
        result.append(body);

        // 3. Consecutive duplicate badge [xN]
        if (duplicateCount > 1) {
            result.append(
                Component.literal(CompactChatDeduplicator.formatCountSuffix(duplicateCount))
                    .withStyle(ChatFormatting.GRAY)
            );
        }

        return new DecoratedChatResult(result, replacePrev);
    }

    public CompactChatDeduplicator deduplicator() {
        return deduplicator;
    }

    public BoolSetting collapseDuplicates() {
        return collapseDuplicates;
    }

    public BoolSetting showTimestamps() {
        return showTimestamps;
    }

    public BoolSetting keepChatOnDisconnect() {
        return keepChatOnDisconnect;
    }

    public BoolSetting clickToCopy() {
        return clickToCopy;
    }

    public BoolSetting chatSearch() {
        return chatSearch;
    }
}

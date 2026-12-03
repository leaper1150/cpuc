package dev.cpuc.core.event;

import net.minecraft.network.chat.Component;

/**
 * Dispatched when a chat or overlay message is received on the client.
 * Listeners may cancel delivery or replace the rendered {@link Component}.
 */
public final class ChatReceiveEvent extends CancellableEvent {
    private Component message;
    private final String rawText;
    private final boolean overlay;
    private final long timestampMs;

    public ChatReceiveEvent(Component message, String rawText, boolean overlay, long timestampMs) {
        this.message = message;
        this.rawText = rawText == null ? (message != null ? message.getString() : "") : rawText;
        this.overlay = overlay;
        this.timestampMs = timestampMs;
    }

    public Component getMessage() {
        return message;
    }

    public void setMessage(Component message) {
        this.message = message;
    }

    public String getRawText() {
        return rawText;
    }

    public boolean isOverlay() {
        return overlay;
    }

    public long getTimestampMs() {
        return timestampMs;
    }
}

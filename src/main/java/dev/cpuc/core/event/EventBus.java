package dev.cpuc.core.event;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * High-throughput, zero-reflection-at-dispatch typed EventBus.
 * Listener arrays are sorted by priority (higher runs first) only on subscribe/unsubscribe,
 * keeping {@link #post(Object)} allocation-free on hot render/tick loops.
 */
public final class EventBus {
    private static final Subscription<?>[] EMPTY = new Subscription<?>[0];
    private static final Comparator<Subscription<?>> PRIORITY_ORDER =
        Comparator.<Subscription<?>>comparingInt(Subscription::priority).reversed();

    private final Map<Class<?>, Subscription<?>[]> listenersByType = new ConcurrentHashMap<>();

    public <T> Subscription<T> subscribe(Class<T> eventType, Consumer<T> listener) {
        return subscribe(eventType, 0, listener);
    }

    public <T> Subscription<T> subscribe(Class<T> eventType, int priority, Consumer<T> listener) {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(listener, "listener");
        Subscription<T> sub = new Subscription<>(this, eventType, priority, listener);
        listenersByType.compute(eventType, (type, existing) -> {
            Subscription<?>[] current = existing == null ? EMPTY : existing;
            Subscription<?>[] updated = Arrays.copyOf(current, current.length + 1);
            updated[current.length] = sub;
            Arrays.sort(updated, PRIORITY_ORDER);
            return updated;
        });
        return sub;
    }

    public void unsubscribe(Subscription<?> subscription) {
        if (subscription == null) {
            return;
        }
        listenersByType.computeIfPresent(subscription.eventType(), (type, existing) -> {
            int idx = -1;
            for (int i = 0; i < existing.length; i++) {
                if (existing[i] == subscription) {
                    idx = i;
                    break;
                }
            }
            if (idx == -1) {
                return existing;
            }
            if (existing.length == 1) {
                return null;
            }
            Subscription<?>[] updated = new Subscription<?>[existing.length - 1];
            System.arraycopy(existing, 0, updated, 0, idx);
            System.arraycopy(existing, idx + 1, updated, idx, existing.length - idx - 1);
            return updated;
        });
    }

    public <T> void unsubscribe(Class<T> eventType, Consumer<T> listener) {
        if (eventType == null || listener == null) {
            return;
        }
        listenersByType.computeIfPresent(eventType, (type, existing) -> {
            int count = 0;
            for (Subscription<?> sub : existing) {
                if (sub.listener() == listener) {
                    count++;
                }
            }
            if (count == 0) {
                return existing;
            }
            if (count == existing.length) {
                return null;
            }
            Subscription<?>[] updated = new Subscription<?>[existing.length - count];
            int out = 0;
            for (Subscription<?> sub : existing) {
                if (sub.listener() != listener) {
                    updated[out++] = sub;
                }
            }
            return updated;
        });
    }

    @SuppressWarnings("unchecked")
    public <T> T post(T event) {
        Objects.requireNonNull(event, "event");
        Subscription<?>[] subs = listenersByType.get(event.getClass());
        if (subs == null || subs.length == 0) {
            return event;
        }
        for (int i = 0; i < subs.length; i++) {
            ((Consumer<T>) subs[i].listener()).accept(event);
        }
        return event;
    }

    public int listenerCount(Class<?> eventType) {
        Subscription<?>[] subs = listenersByType.get(eventType);
        return subs == null ? 0 : subs.length;
    }

    public void clear() {
        listenersByType.clear();
    }

    public static final class Subscription<T> implements AutoCloseable {
        private final EventBus bus;
        private final Class<T> eventType;
        private final int priority;
        private final Consumer<T> listener;

        private Subscription(EventBus bus, Class<T> eventType, int priority, Consumer<T> listener) {
            this.bus = bus;
            this.eventType = eventType;
            this.priority = priority;
            this.listener = listener;
        }

        public Class<T> eventType() {
            return eventType;
        }

        public int priority() {
            return priority;
        }

        public Consumer<T> listener() {
            return listener;
        }

        @Override
        public void close() {
            bus.unsubscribe(this);
        }
    }
}

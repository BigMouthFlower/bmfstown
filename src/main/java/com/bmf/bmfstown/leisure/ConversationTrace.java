package com.bmf.bmfstown.leisure;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Optional server-side observer for isolated profiling; no logging, allocation or RNG when unused. */
public final class ConversationTrace {
    private ConversationTrace() {}

    public record Observation(long tick, long day, String venue, UUID place, String stage,
                              String reason, UUID speaker, UUID listener, String topic, double chance, double draw) {}

    private static final AtomicReference<Consumer<Observation>> OBSERVER = new AtomicReference<>();

    public static AutoCloseable observe(Consumer<Observation> sink) {
        java.util.Objects.requireNonNull(sink);
        if (!OBSERVER.compareAndSet(null, sink)) throw new IllegalStateException("Conversation trace already in use");
        return () -> OBSERVER.compareAndSet(sink, null);
    }

    static boolean enabled() { return OBSERVER.get() != null; }

    static void emit(Observation row) {
        var sink = OBSERVER.get();
        if (sink == null) return;
        try {
            sink.accept(row);
        } catch (RuntimeException failure) {
            OBSERVER.compareAndSet(sink, null);
            com.bmf.bmfstown.BmfTown.LOGGER.warn("Conversation trace observer disabled", failure);
        }
    }
}

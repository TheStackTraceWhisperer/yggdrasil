package com.yggdrasil.document.model.presence;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Optional non-persisted attribution metadata attached exclusively to live WebSocket broadcasts
 * to drive actor-tinted cell flashes and {@code batch_mutate} choreography (SPEC-UI-VIS-001).
 */
public record BroadcastMeta(
        String clientId,
        String user,
        String source,
        @Nullable String batchId,
        @Nullable Integer batchSize
) {
    public BroadcastMeta {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(user, "user");
        Objects.requireNonNull(source, "source");
    }

    public static BroadcastMeta single(PresenceActor actor) {
        return new BroadcastMeta(actor.clientId(), actor.displayName(), actor.source(), null, null);
    }

    public static BroadcastMeta batch(PresenceActor actor, String batchId, int batchSize) {
        return new BroadcastMeta(actor.clientId(), actor.displayName(), actor.source(), batchId, batchSize);
    }
}

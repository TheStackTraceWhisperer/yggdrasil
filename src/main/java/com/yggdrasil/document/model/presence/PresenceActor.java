package com.yggdrasil.document.model.presence;

import java.util.Objects;

/**
 * Identity and attribution tuple shared by live presence cursors, broadcast-only op metadata,
 * and persisted {@code doc_ops.actor} audit records.
 */
public record PresenceActor(
        String clientId,
        String displayName,
        String auditActor,
        String source
) {
    public PresenceActor {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(auditActor, "auditActor");
        Objects.requireNonNull(source, "source");
    }

    public static PresenceActor forMcp(String clientId, String displayName, String auditActor) {
        return new PresenceActor(clientId, displayName, auditActor, "mcp");
    }

    public static PresenceActor forWs(String sessionId, String displayName) {
        return new PresenceActor(sessionId, displayName, "ws:" + sessionId, "ws");
    }

    /**
     * Maps legacy string actor labels (used by internal callers and existing unit tests)
     * into a {@link PresenceActor}. Only {@code mcp:} actors emit synthetic MCP cursors.
     */
    public static PresenceActor fromLegacyActor(String actor) {
        String normalized = actor.trim();
        if (normalized.startsWith("mcp:")) {
            String display = normalized.substring(4).trim();
            if (display.isEmpty()) {
                display = "unknown";
            }
            return new PresenceActor(normalized, display, normalized, "mcp");
        }
        String source = normalized.startsWith("ws:") ? "ws" : "web";
        return new PresenceActor(normalized, normalized, normalized, source);
    }

    public boolean isMcp() {
        return "mcp".equals(source);
    }
}

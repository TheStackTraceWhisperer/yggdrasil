package com.yggdrasil.websocket.presence;

import com.yggdrasil.document.model.presence.AliasTextRules;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks sanitized human display labels per active WebSocket session ID so relayed
 * {@code CURSOR} frames and broadcast-only op {@code meta} stay aligned (SPEC-UI-VIS-001).
 */
@Component
public class WsSessionPresenceRegistry {
    private final ConcurrentHashMap<String, String> displayNames = new ConcurrentHashMap<>();

    public String recordCursorUser(String sessionId, @Nullable String rawUser) {
        String sanitized = sanitize(rawUser, defaultLabel(sessionId));
        displayNames.put(sessionId, sanitized);
        return sanitized;
    }

    public String displayNameFor(String sessionId) {
        return displayNames.getOrDefault(sessionId, defaultLabel(sessionId));
    }

    public void remove(String sessionId) {
        displayNames.remove(sessionId);
    }

    private static String sanitize(@Nullable String raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String cleaned = AliasTextRules.stripDisallowedAndTruncate(raw, AliasTextRules.MAX_ALIAS_LENGTH);
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    private static String defaultLabel(String sessionId) {
        int len = sessionId.length();
        String suffix = len <= 4 ? sessionId : sessionId.substring(len - 4);
        return "User-" + suffix;
    }
}

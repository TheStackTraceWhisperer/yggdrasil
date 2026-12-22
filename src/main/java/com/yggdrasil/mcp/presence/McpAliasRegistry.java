package com.yggdrasil.mcp.presence;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded, TTL-evicted in-memory registry mapping MCP session IDs to ephemeral display aliases
 * (SPEC-UI-VIS-001 D7, EC-VIS-17, EC-VIS-18). Never persisted to SQLite.
 */
@Component
public class McpAliasRegistry {
    public static final int DEFAULT_MAX_ENTRIES = 1000;
    public static final Duration DEFAULT_TTL = Duration.ofHours(24);

    private record AliasEntry(String alias, Instant lastSeen) {}

    private final Clock clock;
    private final int maxEntries;
    private final Duration ttl;
    private final LinkedHashMap<String, AliasEntry> entries = new LinkedHashMap<>(16, 0.75f, true);

    @Autowired
    public McpAliasRegistry() {
        this(Clock.systemUTC(), DEFAULT_MAX_ENTRIES, DEFAULT_TTL);
    }

    public McpAliasRegistry(Clock clock, int maxEntries, Duration ttl) {
        this.clock = clock;
        this.maxEntries = Math.max(1, maxEntries);
        this.ttl = ttl;
    }

    public synchronized @Nullable String setAlias(String sessionId, @Nullable String rawAlias) {
        evictExpired(clock.instant());
        String normalized = AliasValidator.validateAndNormalize(rawAlias);
        if (normalized == null) {
            entries.remove(sessionId);
            return null;
        }
        entries.put(sessionId, new AliasEntry(normalized, clock.instant()));
        evictOverflow();
        return normalized;
    }

    public synchronized @Nullable String getAlias(@Nullable String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        Instant now = clock.instant();
        AliasEntry existing = entries.get(sessionId);
        if (existing == null) {
            return null;
        }
        if (isExpired(existing, now)) {
            entries.remove(sessionId);
            return null;
        }
        entries.put(sessionId, new AliasEntry(existing.alias(), now));
        return existing.alias();
    }

    public synchronized int size() {
        evictExpired(clock.instant());
        return entries.size();
    }

    private boolean isExpired(AliasEntry entry, Instant now) {
        return Duration.between(entry.lastSeen(), now).compareTo(ttl) >= 0;
    }

    private void evictExpired(Instant now) {
        Iterator<Map.Entry<String, AliasEntry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            if (isExpired(it.next().getValue(), now)) {
                it.remove();
            }
        }
    }

    private void evictOverflow() {
        Iterator<Map.Entry<String, AliasEntry>> it = entries.entrySet().iterator();
        while (entries.size() > maxEntries && it.hasNext()) {
            it.next();
            it.remove();
        }
    }
}

package com.yggdrasil.mcp.presence;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class McpAliasRegistryTest {

    @Test
    void isolatesSessionsExpiresIdleEntriesAndEvictsLruAtCapacity() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-21T00:00:00Z"));
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };

        McpAliasRegistry registry = new McpAliasRegistry(clock, 2, Duration.ofHours(24));
        assertThat(registry.setAlias("s1", "agent-a")).isEqualTo("agent-a");
        assertThat(registry.setAlias("s2", "agent-b")).isEqualTo("agent-b");
        assertThat(registry.size()).isEqualTo(2);

        // Touch s1 so s2 becomes least-recently-used
        assertThat(registry.getAlias("s1")).isEqualTo("agent-a");
        assertThat(registry.setAlias("s3", "agent-c")).isEqualTo("agent-c");
        assertThat(registry.getAlias("s2")).isNull();
        assertThat(registry.getAlias("s1")).isEqualTo("agent-a");
        assertThat(registry.getAlias("s3")).isEqualTo("agent-c");

        // Clear s1 with null
        assertThat(registry.setAlias("s1", null)).isNull();
        assertThat(registry.getAlias("s1")).isNull();

        // Advance past 24h TTL -> s3 expires
        now.set(now.get().plus(Duration.ofHours(24)));
        assertThat(registry.getAlias("s3")).isNull();
        assertThat(registry.size()).isZero();
    }
}

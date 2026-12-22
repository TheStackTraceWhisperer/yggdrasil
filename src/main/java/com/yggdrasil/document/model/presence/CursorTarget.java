package com.yggdrasil.document.model.presence;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Location targeted by an ephemeral presence cursor within a document.
 */
public record CursorTarget(
        String sheetId,
        @Nullable String nodeId,
        @Nullable String col
) {
    public CursorTarget {
        Objects.requireNonNull(sheetId, "sheetId");
    }
}

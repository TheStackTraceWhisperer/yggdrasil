package com.yggdrasil.document.model.batch;

import java.util.HashSet;
import java.util.Set;

/**
 * Tracks IDs newly minted during a {@code batch_mutate} call to forbid intra-batch cross-references (EC-11).
 */
public final class BatchContext {
    private static final BatchContext EMPTY = new BatchContext(Set.of(), Set.of(), Set.of());

    private final Set<String> newSheetIds;
    private final Set<String> newNodeIds;
    private final Set<String> newColKeys;

    public BatchContext() {
        this(new HashSet<>(), new HashSet<>(), new HashSet<>());
    }

    private BatchContext(Set<String> newSheetIds, Set<String> newNodeIds, Set<String> newColKeys) {
        this.newSheetIds = newSheetIds;
        this.newNodeIds = newNodeIds;
        this.newColKeys = newColKeys;
    }

    public static BatchContext empty() {
        return EMPTY;
    }

    public Set<String> newSheetIds() {
        return newSheetIds;
    }

    public Set<String> newNodeIds() {
        return newNodeIds;
    }

    public Set<String> newColKeys() {
        return newColKeys;
    }
}

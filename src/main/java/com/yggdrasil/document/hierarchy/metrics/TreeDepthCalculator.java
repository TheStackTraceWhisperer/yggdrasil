package com.yggdrasil.document.hierarchy.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Computes root counts and node depths with cycle-safe memoization.
 */
public final class TreeDepthCalculator {
    private TreeDepthCalculator() {}

    public static Map<String, Integer> computeDepths(ArrayNode nodes, Map<String, @Nullable String> parentMap) {
        Map<String, Integer> depths = new HashMap<>();
        for (String id : parentMap.keySet()) {
            depths.put(id, computeSingleDepth(id, parentMap, depths, new HashSet<>()));
        }
        return depths;
    }

    public static int computeMaxDepth(ArrayNode nodes, Map<String, @Nullable String> parentMap) {
        if (nodes.isEmpty()) {
            return 0;
        }
        int max = 0;
        for (int depth : computeDepths(nodes, parentMap).values()) {
            if (depth > max) {
                max = depth;
            }
        }
        return max;
    }

    public static int countRootNodes(ArrayNode nodes, Map<String, @Nullable String> parentMap) {
        Set<String> ids = parentMap.keySet();
        int roots = 0;
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String parent = parentMap.get(nodeObj.path("id").asText(""));
                if (parent == null || !ids.contains(parent)) {
                    roots++;
                }
            }
        }
        return roots;
    }

    private static int computeSingleDepth(
            String id,
            Map<String, @Nullable String> parentMap,
            Map<String, Integer> memo,
            Set<String> visiting
    ) {
        Integer cached = memo.get(id);
        if (cached != null) {
            return cached;
        }
        if (!visiting.add(id)) {
            return 0;
        }
        String parent = parentMap.get(id);
        int depth = (parent == null || parent.isEmpty() || !parentMap.containsKey(parent))
                ? 0
                : 1 + computeSingleDepth(parent, parentMap, memo, visiting);
        visiting.remove(id);
        memo.put(id, depth);
        return depth;
    }
}

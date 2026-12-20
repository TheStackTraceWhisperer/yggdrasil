package com.yggdrasil.document.hierarchy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.hierarchy.metrics.TreeDepthCalculator;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure hierarchy traversal and cycle detection utilities for sheet node arrays.
 */
@Component
public class TreeHierarchyAnalyzer {

    public boolean wouldCreateCycle(ArrayNode nodes, String nodeId, @Nullable String newParentId) {
        if (newParentId == null || newParentId.isEmpty()) {
            return false;
        }
        if (nodeId.equals(newParentId)) {
            return true;
        }
        Map<String, @Nullable String> parentMap = buildParentMap(nodes);
        Set<String> visited = new HashSet<>();
        String current = newParentId;
        while (current != null && !current.isEmpty()) {
            if (nodeId.equals(current)) {
                return true;
            }
            if (!visited.add(current)) {
                return false;
            }
            current = parentMap.get(current);
        }
        return false;
    }

    public List<String> collectDescendants(ArrayNode nodes, String rootId) {
        Map<String, List<String>> childrenMap = buildChildrenMap(nodes);
        List<String> result = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(rootId);
        visited.add(rootId);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            result.add(current);
            for (String childId : childrenMap.getOrDefault(current, List.of())) {
                if (visited.add(childId)) {
                    queue.add(childId);
                }
            }
        }
        return result;
    }

    public List<String> findDirectChildren(ArrayNode nodes, String parentId) {
        List<String> children = new ArrayList<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj && parentId.equals(nullableParentId(nodeObj))) {
                children.add(nodeObj.path("id").asText(""));
            }
        }
        return children;
    }

    public Map<String, Integer> computeDepths(ArrayNode nodes) {
        return TreeDepthCalculator.computeDepths(nodes, buildParentMap(nodes));
    }

    public int countRootNodes(ArrayNode nodes) {
        return TreeDepthCalculator.countRootNodes(nodes, buildParentMap(nodes));
    }

    public int computeMaxDepth(ArrayNode nodes) {
        return TreeDepthCalculator.computeMaxDepth(nodes, buildParentMap(nodes));
    }

    public Map<String, @Nullable String> buildParentMap(ArrayNode nodes) {
        Map<String, @Nullable String> map = new HashMap<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String id = nodeObj.path("id").asText("");
                if (!id.isEmpty()) {
                    map.put(id, nullableParentId(nodeObj));
                }
            }
        }
        return map;
    }

    public Map<String, List<String>> buildChildrenMap(ArrayNode nodes) {
        Map<String, List<String>> map = new HashMap<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String id = nodeObj.path("id").asText("");
                String parent = nullableParentId(nodeObj);
                if (!id.isEmpty() && parent != null) {
                    map.computeIfAbsent(parent, k -> new ArrayList<>()).add(id);
                }
            }
        }
        return map;
    }

    public @Nullable String nullableParentId(ObjectNode nodeObj) {
        JsonNode p = nodeObj.get("parentId");
        String text = (p == null || p.isNull()) ? "" : p.asText("");
        return text.isEmpty() ? null : text;
    }
}

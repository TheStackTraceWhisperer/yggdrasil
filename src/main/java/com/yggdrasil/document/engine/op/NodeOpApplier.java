package com.yggdrasil.document.engine.op;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Applies node-level mutation ops against a document {@link ObjectNode}.
 */
public final class NodeOpApplier {
    private NodeOpApplier() {}

    public static boolean applySetCell(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        String col = msg.path("col").asText("");
        if (sheetId.isEmpty() || nodeId.isEmpty() || col.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> nodeOpt = engine.findNode(engine.ensureArray(sheetOpt.get(), "nodes"), nodeId);
        if (nodeOpt.isEmpty()) {
            return false;
        }
        nodeOpt.get().put(col, msg.path("value").asText(""));
        return true;
    }

    public static boolean applyInsertNode(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        if (sheetId.isEmpty() || !(msg.get("node") instanceof ObjectNode incoming)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode cleanNode = incoming.deepCopy();
        cleanNode.remove("expanded");
        String newId = cleanNode.path("id").asText("");
        ArrayNode nodes = engine.ensureArray(sheetOpt.get(), "nodes");
        if (newId.isEmpty() || engine.findNode(nodes, newId).isPresent()) {
            return false;
        }
        insertAtPosition(nodes, cleanNode, msg.path("afterNodeId"));
        return true;
    }

    public static boolean applySetParent(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        if (sheetId.isEmpty() || nodeId.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> nodeOpt = engine.findNode(engine.ensureArray(sheetOpt.get(), "nodes"), nodeId);
        if (nodeOpt.isEmpty()) {
            return false;
        }
        JsonNode parentField = msg.get("parentId");
        if (parentField == null || parentField.isNull()) {
            nodeOpt.get().putNull("parentId");
        } else {
            nodeOpt.get().put("parentId", parentField.asText());
        }
        return true;
    }

    public static boolean applySwapNodes(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String idA = msg.path("nodeIdA").asText("");
        String idB = msg.path("nodeIdB").asText("");
        if (sheetId.isEmpty() || idA.isEmpty() || idB.isEmpty() || idA.equals(idB)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ArrayNode nodes = engine.ensureArray(sheetOpt.get(), "nodes");
        int idxA = findNodeIndex(nodes, idA);
        int idxB = findNodeIndex(nodes, idB);
        if (idxA < 0 || idxB < 0) {
            return false;
        }
        JsonNode copyA = nodes.get(idxA).deepCopy();
        JsonNode copyB = nodes.get(idxB).deepCopy();
        nodes.set(idxA, copyB);
        nodes.set(idxB, copyA);
        return true;
    }

    public static boolean applyDeleteNodes(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        if (sheetId.isEmpty() || !(msg.get("nodeIds") instanceof ArrayNode idsArr) || idsArr.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        Set<String> toRemove = new HashSet<>();
        for (JsonNode idItem : idsArr) {
            toRemove.add(idItem.asText());
        }
        boolean removed = removeMatching(engine.ensureArray(sheetOpt.get(), "nodes"), toRemove);
        if (removed) {
            RowHeightOpApplier.pruneDeletedNodes(sheetOpt.get(), toRemove);
        }
        return removed;
    }

    private static void insertAtPosition(ArrayNode nodes, ObjectNode cleanNode, JsonNode afterField) {
        String afterId = afterField.asText("");
        if (afterId.isEmpty()) {
            nodes.add(cleanNode);
            return;
        }
        int idx = findNodeIndex(nodes, afterId);
        if (idx >= 0) {
            nodes.insert(idx + 1, cleanNode);
        } else {
            nodes.add(cleanNode);
        }
    }

    private static boolean removeMatching(ArrayNode nodes, Set<String> toRemove) {
        boolean removedAny = false;
        for (int i = nodes.size() - 1; i >= 0; i--) {
            if (toRemove.contains(nodes.get(i).path("id").asText())) {
                nodes.remove(i);
                removedAny = true;
            }
        }
        return removedAny;
    }

    private static int findNodeIndex(ArrayNode nodes, String nodeId) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodeId.equals(nodes.get(i).path("id").asText())) {
                return i;
            }
        }
        return -1;
    }
}

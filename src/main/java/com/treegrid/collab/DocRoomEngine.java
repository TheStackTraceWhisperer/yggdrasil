package com.treegrid.collab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

@Component
public class DocRoomEngine {

    public ObjectNode sanitizeFullState(JsonNode rawState, ObjectMapper mapper) {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode cleanSheets = root.putArray("sheets");
        if (rawState != null && rawState.path("sheets").isArray()) {
            for (JsonNode sheetNode : rawState.path("sheets")) {
                if (sheetNode instanceof ObjectNode sheetObj) {
                    cleanSheets.add(sanitizeSheet(sheetObj));
                }
            }
        }
        return root;
    }

    public boolean applyOperation(ObjectNode docRoot, JsonNode msg) {
        String op = msg.path("op").asText("");
        return switch (op) {
            case "SET_CELL" -> applySetCell(docRoot, msg);
            case "INSERT_NODE" -> applyInsertNode(docRoot, msg);
            case "SET_PARENT" -> applySetParent(docRoot, msg);
            case "SWAP_NODES" -> applySwapNodes(docRoot, msg);
            case "DELETE_NODES" -> applyDeleteNodes(docRoot, msg);
            case "SYNC_COLUMNS" -> applySyncColumns(docRoot, msg);
            case "SET_SCHEMA" -> applySetSchema(docRoot, msg);
            case "ADD_SHEET" -> applyAddSheet(docRoot, msg);
            case "RENAME_SHEET" -> applyRenameSheet(docRoot, msg);
            case "DELETE_SHEET" -> applyDeleteSheet(docRoot, msg);
            default -> false;
        };
    }

    private boolean applySetCell(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        String col = msg.path("col").asText("");
        String value = msg.path("value").asText("");
        if (sheetId.isEmpty() || nodeId.isEmpty() || col.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj && nodeId.equals(nodeObj.path("id").asText())) {
                nodeObj.put(col, value);
                return true;
            }
        }
        return false;
    }

    private boolean applyInsertNode(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        JsonNode rawNode = msg.get("node");
        if (sheetId.isEmpty() || !(rawNode instanceof ObjectNode incoming)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode cleanNode = incoming.deepCopy();
        cleanNode.remove("expanded");
        String newId = cleanNode.path("id").asText("");
        if (newId.isEmpty()) {
            return false;
        }

        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        for (JsonNode existing : nodes) {
            if (newId.equals(existing.path("id").asText())) {
                return false;
            }
        }

        JsonNode afterField = msg.get("afterNodeId");
        String afterId = (afterField == null || afterField.isNull()) ? null : afterField.asText(null);
        if (afterId == null || afterId.isEmpty()) {
            nodes.add(cleanNode);
            return true;
        }

        int idx = findNodeIndex(nodes, afterId);
        if (idx >= 0) {
            nodes.insert(idx + 1, cleanNode);
        } else {
            nodes.add(cleanNode);
        }
        return true;
    }

    private boolean applySetParent(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        if (sheetId.isEmpty() || nodeId.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        JsonNode parentField = msg.get("parentId");
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj && nodeId.equals(nodeObj.path("id").asText())) {
                if (parentField == null || parentField.isNull()) {
                    nodeObj.putNull("parentId");
                } else {
                    nodeObj.put("parentId", parentField.asText());
                }
                return true;
            }
        }
        return false;
    }

    private boolean applySwapNodes(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String idA = msg.path("nodeIdA").asText("");
        String idB = msg.path("nodeIdB").asText("");
        if (sheetId.isEmpty() || idA.isEmpty() || idB.isEmpty() || idA.equals(idB)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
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

    private boolean applyDeleteNodes(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        JsonNode idsNode = msg.get("nodeIds");
        if (sheetId.isEmpty() || !(idsNode instanceof ArrayNode idsArr) || idsArr.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        Set<String> toRemove = new HashSet<>();
        for (JsonNode idItem : idsArr) {
            toRemove.add(idItem.asText());
        }
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        boolean removedAny = false;
        for (int i = nodes.size() - 1; i >= 0; i--) {
            if (toRemove.contains(nodes.get(i).path("id").asText())) {
                nodes.remove(i);
                removedAny = true;
            }
        }
        return removedAny;
    }

    private boolean applySyncColumns(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode sheet = sheetOpt.get();
        if (msg.get("columns") instanceof ArrayNode colsArr) {
            sheet.set("columns", colsArr.deepCopy());
            ArrayNode nodes = ensureArray(sheet, "nodes");
            for (JsonNode col : colsArr) {
                String key = col.path("key").asText("");
                if (!key.isEmpty()) {
                    for (JsonNode n : nodes) {
                        if (n instanceof ObjectNode nodeObj && !nodeObj.has(key)) {
                            nodeObj.put(key, "");
                        }
                    }
                }
            }
        }
        if (msg.get("columnSchemas") instanceof ObjectNode schemasObj) {
            sheet.set("columnSchemas", schemasObj.deepCopy());
        }
        return true;
    }

    private boolean applySetSchema(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String colKey = msg.path("colKey").asText("");
        JsonNode schemaNode = msg.get("schema");
        if (sheetId.isEmpty() || colKey.isEmpty() || !(schemaNode instanceof ObjectNode)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode schemas = ensureObject(sheetOpt.get(), "columnSchemas");
        schemas.set(colKey, schemaNode.deepCopy());
        return true;
    }

    private boolean applyAddSheet(ObjectNode docRoot, JsonNode msg) {
        JsonNode rawSheet = msg.get("sheet");
        if (!(rawSheet instanceof ObjectNode sheetObj)) {
            return false;
        }
        String sheetId = sheetObj.path("id").asText("");
        if (sheetId.isEmpty() || findSheet(docRoot, sheetId).isPresent()) {
            return false;
        }
        ensureArray(docRoot, "sheets").add(sanitizeSheet(sheetObj));
        return true;
    }

    private boolean applyRenameSheet(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String name = msg.path("name").asText("").trim();
        if (sheetId.isEmpty() || name.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        sheetOpt.get().put("name", name);
        return true;
    }

    private boolean applyDeleteSheet(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        ArrayNode sheets = ensureArray(docRoot, "sheets");
        if (sheetId.isEmpty() || sheets.size() <= 1) {
            return false;
        }
        for (int i = 0; i < sheets.size(); i++) {
            if (sheetId.equals(sheets.get(i).path("id").asText())) {
                sheets.remove(i);
                return true;
            }
        }
        return false;
    }

    private ObjectNode sanitizeSheet(ObjectNode sheetObj) {
        ObjectNode copy = sheetObj.deepCopy();
        ArrayNode nodes = ensureArray(copy, "nodes");
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                nodeObj.remove("expanded");
            }
        }
        return copy;
    }

    private Optional<ObjectNode> findSheet(ObjectNode docRoot, String sheetId) {
        ArrayNode sheets = ensureArray(docRoot, "sheets");
        for (JsonNode s : sheets) {
            if (s instanceof ObjectNode sheetObj && sheetId.equals(sheetObj.path("id").asText())) {
                return Optional.of(sheetObj);
            }
        }
        return Optional.empty();
    }

    private int findNodeIndex(ArrayNode nodes, String nodeId) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodeId.equals(nodes.get(i).path("id").asText())) {
                return i;
            }
        }
        return -1;
    }

    private ArrayNode ensureArray(ObjectNode parent, String field) {
        JsonNode existing = parent.get(field);
        if (existing instanceof ArrayNode arr) {
            return arr;
        }
        return parent.putArray(field);
    }

    private ObjectNode ensureObject(ObjectNode parent, String field) {
        JsonNode existing = parent.get(field);
        if (existing instanceof ObjectNode obj) {
            return obj;
        }
        return parent.putObject(field);
    }
}
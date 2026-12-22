package com.yggdrasil.document.engine.op;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Applies merge-safe {@code REORDER_COLUMNS} operations with primary column {@code name} pinned at index 0 (EC-TVM-03).
 */
final class ColumnReorderOpApplier {
    private ColumnReorderOpApplier() {}

    static boolean apply(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        if (sheetId.isEmpty() || !(msg.get("orderedKeys") instanceof ArrayNode orderedKeys) || !isPrimaryFirst(orderedKeys)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode sheet = sheetOpt.get();
        Map<String, ObjectNode> byKey = indexColumnsByKey(sheet);
        sheet.set("columns", buildReorderedColumns(sheet, orderedKeys, byKey));
        return true;
    }

    private static boolean isPrimaryFirst(ArrayNode orderedKeys) {
        if (orderedKeys.isEmpty()) {
            return false;
        }
        JsonNode first = orderedKeys.get(0);
        return first != null && first.isTextual() && DocRoomEngine.PRIMARY_COLUMN_KEY.equals(first.asText(""));
    }

    private static ArrayNode buildReorderedColumns(ObjectNode sheet, ArrayNode orderedKeys, Map<String, ObjectNode> byKey) {
        ArrayNode reordered = sheet.arrayNode();
        Set<String> seen = new HashSet<>();
        for (JsonNode keyNode : orderedKeys) {
            addIfPresentAndNew(reordered, byKey, seen, keyNode);
        }
        for (Map.Entry<String, ObjectNode> entry : byKey.entrySet()) {
            if (seen.add(entry.getKey())) {
                reordered.add(entry.getValue().deepCopy());
            }
        }
        return reordered;
    }

    private static void addIfPresentAndNew(
            ArrayNode reordered,
            Map<String, ObjectNode> byKey,
            Set<String> seen,
            JsonNode keyNode
    ) {
        if (keyNode == null || !keyNode.isTextual()) {
            return;
        }
        String key = keyNode.asText("");
        ObjectNode existing = byKey.get(key);
        if (existing != null && seen.add(key)) {
            reordered.add(existing.deepCopy());
        }
    }

    private static Map<String, ObjectNode> indexColumnsByKey(ObjectNode sheet) {
        Map<String, ObjectNode> byKey = new LinkedHashMap<>();
        if (sheet.get("columns") instanceof ArrayNode colsArr) {
            for (JsonNode col : colsArr) {
                if (col instanceof ObjectNode colObj) {
                    String key = colObj.path("key").asText("");
                    if (!key.isEmpty()) {
                        byKey.putIfAbsent(key, colObj);
                    }
                }
            }
        }
        return byKey;
    }
}

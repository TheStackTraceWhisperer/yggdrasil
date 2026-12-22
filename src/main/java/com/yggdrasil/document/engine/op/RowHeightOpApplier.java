package com.yggdrasil.document.engine.op;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Applies and sanitizes sparse per-row height overrides stored on {@code sheet.rowHeights} (SPEC-TVM-001).
 */
public final class RowHeightOpApplier {
    public static final String FIELD_ROW_HEIGHTS = "rowHeights";

    private RowHeightOpApplier() {}

    public static boolean applySetRowHeight(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        if (sheetId.isEmpty() || nodeId.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode sheet = sheetOpt.get();
        if (engine.findNode(engine.ensureArray(sheet, "nodes"), nodeId).isEmpty()) {
            return false;
        }
        JsonNode heightNode = msg.get("heightPx");
        if (heightNode == null || heightNode.isNull()) {
            removeRowHeight(sheet, nodeId);
            return true;
        }
        if (heightNode.isIntegralNumber()) {
            engine.ensureObject(sheet, FIELD_ROW_HEIGHTS).put(nodeId, clampHeightNode(heightNode));
            return true;
        }
        return false;
    }

    public static boolean applyClearRowHeights(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        if (sheetId.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        sheetOpt.get().remove(FIELD_ROW_HEIGHTS);
        return true;
    }

    public static void pruneDeletedNodes(ObjectNode sheet, Set<String> deletedIds) {
        if (deletedIds.isEmpty() || !(sheet.get(FIELD_ROW_HEIGHTS) instanceof ObjectNode rh)) {
            return;
        }
        for (String id : deletedIds) {
            rh.remove(id);
        }
        if (rh.isEmpty()) {
            sheet.remove(FIELD_ROW_HEIGHTS);
        }
    }

    public static void sanitizeRowHeights(ObjectNode sheet) {
        JsonNode raw = sheet.get(FIELD_ROW_HEIGHTS);
        if (raw == null) {
            return;
        }
        if (!(raw instanceof ObjectNode rawMap)) {
            sheet.remove(FIELD_ROW_HEIGHTS);
            return;
        }
        Set<String> validNodeIds = collectNodeIds(sheet);
        ObjectNode clean = sheet.objectNode();
        Iterator<Map.Entry<String, JsonNode>> it = rawMap.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            JsonNode value = entry.getValue();
            if (validNodeIds.contains(entry.getKey()) && value != null && value.isIntegralNumber()) {
                clean.put(entry.getKey(), clampHeightNode(value));
            }
        }
        if (clean.isEmpty()) {
            sheet.remove(FIELD_ROW_HEIGHTS);
        } else {
            sheet.set(FIELD_ROW_HEIGHTS, clean);
        }
    }

    private static void removeRowHeight(ObjectNode sheet, String nodeId) {
        if (sheet.get(FIELD_ROW_HEIGHTS) instanceof ObjectNode rh) {
            rh.remove(nodeId);
            if (rh.isEmpty()) {
                sheet.remove(FIELD_ROW_HEIGHTS);
            }
        }
    }

    private static Set<String> collectNodeIds(ObjectNode sheet) {
        Set<String> ids = new HashSet<>();
        if (sheet.get("nodes") instanceof ArrayNode nodes) {
            for (JsonNode n : nodes) {
                String id = n.path("id").asText("");
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    private static int clampHeightNode(JsonNode heightNode) {
        if (!heightNode.canConvertToInt()) {
            return heightNode.bigIntegerValue().signum() < 0
                    ? LayoutBounds.MIN_ROW_HEIGHT_PX
                    : LayoutBounds.MAX_ROW_HEIGHT_PX;
        }
        return LayoutBounds.clampRowHeightPx(heightNode.intValue());
    }
}

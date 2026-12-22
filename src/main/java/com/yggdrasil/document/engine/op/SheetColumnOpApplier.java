package com.yggdrasil.document.engine.op;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;

import java.util.Optional;

/**
 * Applies sheet- and column-level mutation ops against a document {@link ObjectNode}.
 */
public final class SheetColumnOpApplier {
    private SheetColumnOpApplier() {}

    public static boolean applySyncColumns(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode sheet = sheetOpt.get();
        if (msg.get("columns") instanceof ArrayNode colsArr) {
            ArrayNode cleanCols = colsArr.deepCopy();
            DocRoomEngine.stripHiddenFromColumns(cleanCols);
            LayoutBounds.sanitizeColumnWidths(cleanCols);
            sheet.set("columns", cleanCols);
            backfillMissingColumnValues(engine.ensureArray(sheet, "nodes"), cleanCols);
        }
        if (msg.get("columnSchemas") instanceof ObjectNode schemasObj) {
            sheet.set("columnSchemas", schemasObj.deepCopy());
        }
        return true;
    }

    public static boolean applyReorderColumns(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        return ColumnReorderOpApplier.apply(engine, docRoot, msg);
    }

    public static boolean applySetSchema(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String colKey = msg.path("colKey").asText("");
        JsonNode schemaNode = msg.get("schema");
        if (sheetId.isEmpty() || colKey.isEmpty() || !(schemaNode instanceof ObjectNode)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        engine.ensureObject(sheetOpt.get(), "columnSchemas").set(colKey, schemaNode.deepCopy());
        return true;
    }

    public static boolean applyAddSheet(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        if (!(msg.get("sheet") instanceof ObjectNode sheetObj)) {
            return false;
        }
        String sheetId = sheetObj.path("id").asText("");
        if (sheetId.isEmpty() || engine.findSheet(docRoot, sheetId).isPresent()) {
            return false;
        }
        engine.ensureArray(docRoot, "sheets").add(engine.sanitizeSheet(sheetObj));
        return true;
    }

    public static boolean applyRenameSheet(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String name = msg.path("name").asText("").trim();
        if (sheetId.isEmpty() || name.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = engine.findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        sheetOpt.get().put("name", name);
        return true;
    }

    public static boolean applyDeleteSheet(DocRoomEngine engine, ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        ArrayNode sheets = engine.ensureArray(docRoot, "sheets");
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

    private static void backfillMissingColumnValues(ArrayNode nodes, ArrayNode columns) {
        for (JsonNode col : columns) {
            String key = col.path("key").asText("");
            if (key.isEmpty()) {
                continue;
            }
            for (JsonNode n : nodes) {
                if (n instanceof ObjectNode nodeObj && !nodeObj.has(key)) {
                    nodeObj.put(key, "");
                }
            }
        }
    }
}

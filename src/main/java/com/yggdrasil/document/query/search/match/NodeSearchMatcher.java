package com.yggdrasil.document.query.search.match;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Pure node-predicate matching and indexing helpers for {@code search_nodes}.
 */
public final class NodeSearchMatcher {
    private NodeSearchMatcher() {}

    public static Map<String, ObjectNode> indexNodes(ArrayNode nodes) {
        Map<String, ObjectNode> byId = new LinkedHashMap<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                byId.put(nodeObj.path("id").asText(""), nodeObj);
            }
        }
        return byId;
    }

    public static void validateFilterColumns(
            DocRoomEngine engine,
            String docId,
            String sheetId,
            ObjectNode sheet,
            @Nullable Map<String, @Nullable String> filters
    ) {
        if (filters == null) {
            return;
        }
        for (String colKey : filters.keySet()) {
            if (!engine.hasColumn(sheet, colKey)) {
                throw new DocServiceException(
                        ErrorCode.COLUMN_NOT_FOUND,
                        "Column '" + colKey + "' does not exist in sheet '" + sheetId + "'.",
                        Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey),
                        "Use a column key defined in the sheet's columns[] metadata."
                );
            }
        }
    }

    public static boolean matchesQuery(ObjectNode nodeObj, String queryLower) {
        var fields = nodeObj.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> e = fields.next();
            String k = e.getKey();
            if (!"id".equals(k) && !"parentId".equals(k) && !"expanded".equals(k)
                    && e.getValue().asText("").toLowerCase(Locale.ROOT).contains(queryLower)) {
                return true;
            }
        }
        return false;
    }

    public static boolean matchesFilters(ObjectNode nodeObj, Map<String, @Nullable String> filters) {
        for (Map.Entry<String, @Nullable String> entry : filters.entrySet()) {
            String expected = entry.getValue() == null ? "" : entry.getValue();
            JsonNode valNode = nodeObj.get(entry.getKey());
            String actual = (valNode == null || valNode.isNull()) ? "" : valNode.asText("");
            if (!expected.equals(actual)) {
                return false;
            }
        }
        return true;
    }
}

package com.yggdrasil.document.mutation.column;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.model.batch.BatchContext;
import com.yggdrasil.document.state.error.DocLookupSupport;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates strict exact-permutation column reordering requests for MCP {@code reorder_columns} (SPEC-TVM-001).
 */
public final class ColumnReorderValidator {
    private ColumnReorderValidator() {}

    public static ArrayNode validate(
            String docId,
            String sheetId,
            ObjectNode sheet,
            @Nullable List<? extends @Nullable String> orderedKeys,
            BatchContext ctx,
            ObjectMapper mapper
    ) {
        if (orderedKeys == null || orderedKeys.isEmpty()) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "orderedKeys must be a non-empty list of column keys.",
                    Map.of("docId", docId, "sheetId", sheetId),
                    "Provide an exact permutation of existing column keys with 'name' first."
            );
        }
        Set<String> existingKeys = collectExistingKeys(sheet);
        Set<String> seen = validateEntries(docId, sheetId, orderedKeys, existingKeys, ctx);
        ensureNoMissingKeys(docId, sheetId, existingKeys, seen);
        ensurePrimaryFirst(docId, sheetId, orderedKeys);

        ArrayNode arr = mapper.createArrayNode();
        for (String key : orderedKeys) {
            if (key != null) {
                arr.add(key);
            }
        }
        return arr;
    }

    private static Set<String> collectExistingKeys(ObjectNode sheet) {
        Set<String> keys = new LinkedHashSet<>();
        if (sheet.get("columns") instanceof ArrayNode cols) {
            for (JsonNode c : cols) {
                String key = c.path("key").asText("");
                if (!key.isEmpty()) {
                    keys.add(key);
                }
            }
        }
        return keys;
    }

    private static Set<String> validateEntries(
            String docId,
            String sheetId,
            List<? extends @Nullable String> orderedKeys,
            Set<String> existingKeys,
            BatchContext ctx
    ) {
        Set<String> seen = new LinkedHashSet<>();
        for (String key : orderedKeys) {
            if (key == null || key.isBlank()) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Column keys in orderedKeys cannot be null or blank.",
                        Map.of("docId", docId, "sheetId", sheetId),
                        "Provide only valid existing column keys."
                );
            }
            if (!seen.add(key)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Duplicate column key '" + key + "' in orderedKeys.",
                        Map.of("docId", docId, "sheetId", sheetId, "colKey", key),
                        "List each existing column key exactly once."
                );
            }
            boolean createdInBatch = ctx.newColKeys().contains(key);
            if (createdInBatch || !existingKeys.contains(key)) {
                throw DocLookupSupport.columnNotFound(docId, sheetId, key, createdInBatch);
            }
        }
        return seen;
    }

    private static void ensureNoMissingKeys(String docId, String sheetId, Set<String> existingKeys, Set<String> seen) {
        if (seen.size() == existingKeys.size()) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (String key : existingKeys) {
            if (!seen.contains(key)) {
                missing.add(key);
            }
        }
        throw new DocServiceException(
                ErrorCode.INVALID_ARGUMENT,
                "orderedKeys must be an exact permutation of existing columns; missing: " + missing + ".",
                Map.of("docId", docId, "sheetId", sheetId, "missingKeys", missing),
                "Include every existing column key exactly once with 'name' at index 0."
        );
    }

    private static void ensurePrimaryFirst(
            String docId,
            String sheetId,
            List<? extends @Nullable String> orderedKeys
    ) {
        String first = orderedKeys.getFirst();
        if (!DocRoomEngine.PRIMARY_COLUMN_KEY.equals(first)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Primary column '" + DocRoomEngine.PRIMARY_COLUMN_KEY + "' must remain pinned at index 0.",
                    Map.of("docId", docId, "sheetId", sheetId, "firstKey", first == null ? "" : first),
                    "Place 'name' at index 0 in orderedKeys."
            );
        }
    }
}

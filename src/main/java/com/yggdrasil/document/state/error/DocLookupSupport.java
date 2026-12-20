package com.yggdrasil.document.state.error;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * Shared guard, lookup-error factory, payload-size check, and UUID minting helpers.
 */
public final class DocLookupSupport {
    private DocLookupSupport() {}

    public static void checkExpectedRevision(String docId, long actualRevision, @Nullable Long expectedRevision) {
        if (expectedRevision != null && expectedRevision != actualRevision) {
            throw new DocServiceException(
                    ErrorCode.REVISION_CONFLICT,
                    "Document '" + docId + "' is at revision " + actualRevision + ", expected " + expectedRevision + ".",
                    Map.of("docId", docId, "expectedRevision", expectedRevision, "actualRevision", actualRevision),
                    true,
                    "Re-read the document/sheet to get the latest state and revision, then retry."
            );
        }
    }

    public static void ensureWithinLimit(String json, String docId, String label, int maxBytes) {
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > maxBytes) {
            throw new DocServiceException(
                    ErrorCode.PAYLOAD_TOO_LARGE,
                    "Serialized " + label + " (" + bytes + " bytes) exceeds WebSocket limit of " + maxBytes + " bytes.",
                    Map.of("docId", docId, "sizeBytes", bytes, "maxBytes", maxBytes),
                    "Reduce payload size or split large edits across smaller operations."
            );
        }
    }

    public static ObjectNode requireSheet(DocRoomEngine engine, ObjectNode docRoot, String docId, String sheetId) {
        return engine.findSheet(docRoot, sheetId).orElseThrow(() -> sheetNotFound(docId, sheetId, false));
    }

    public static DocServiceException sheetNotFound(String docId, String sheetId, boolean createdInBatch) {
        String hint = createdInBatch
                ? "Intra-batch references to sheets created earlier in the same batch are not supported; split into sequential calls."
                : "Call get_document_summary to list valid sheetIds.";
        return new DocServiceException(ErrorCode.SHEET_NOT_FOUND, "Sheet '" + sheetId + "' does not exist in document '" + docId + "'.", Map.of("docId", docId, "sheetId", sheetId), hint);
    }

    public static DocServiceException nodeNotFound(String docId, String sheetId, String nodeId, boolean createdInBatch) {
        String hint = createdInBatch
                ? "Intra-batch references to nodes created earlier in the same batch are not supported; split into sequential calls."
                : "Use get_sheet or search_nodes to locate valid nodeIds.";
        return new DocServiceException(ErrorCode.NODE_NOT_FOUND, "Node '" + nodeId + "' not found in sheet '" + sheetId + "'.", Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId), hint);
    }

    public static DocServiceException columnNotFound(String docId, String sheetId, String colKey, boolean createdInBatch) {
        String hint = createdInBatch
                ? "Intra-batch references to columns created earlier in the same batch are not supported; add the column in a prior call."
                : "Use get_document_summary to view valid column keys, or call add_column first.";
        return new DocServiceException(ErrorCode.COLUMN_NOT_FOUND, "Column '" + colKey + "' does not exist in sheet '" + sheetId + "'.", Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey), hint);
    }

    public static String mintUniqueId(DocRoomEngine engine, ArrayNode container, String entityLabel) {
        for (int attempt = 0; attempt < 16; attempt++) {
            String candidate = UUID.randomUUID().toString();
            if (engine.findNode(container, candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to mint unique " + entityLabel);
    }
}

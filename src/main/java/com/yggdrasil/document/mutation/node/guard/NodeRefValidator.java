package com.yggdrasil.document.mutation.node.guard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.model.batch.BatchContext;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.validation.SheetSchemaValidator;
import com.yggdrasil.document.validation.ValidationWarning;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reference, column-protection, and cell-schema validation guards for node mutations.
 */
public final class NodeRefValidator {
    private NodeRefValidator() {}

    public static ObjectNode requireExistingSheet(
            DocRoomCoordinator coordinator,
            ObjectNode working,
            String docId,
            String sheetId,
            BatchContext ctx
    ) {
        if (ctx.newSheetIds().contains(sheetId)) {
            throw coordinator.sheetNotFound(docId, sheetId, true);
        }
        return coordinator.requireSheet(working, docId, sheetId);
    }

    public static void validateCellColumn(
            DocRoomCoordinator coordinator,
            DocRoomEngine engine,
            String docId,
            String sheetId,
            ObjectNode sheet,
            @Nullable String col,
            BatchContext ctx
    ) {
        if (col == null || col.isBlank()) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Column key cannot be empty.");
        }
        if (DocRoomEngine.PROTECTED_CELL_KEYS.contains(col)) {
            throw new DocServiceException(
                    ErrorCode.PROTECTED_COLUMN,
                    "Cannot write protected structural key '" + col + "' via set_cell.",
                    Map.of("docId", docId, "sheetId", sheetId, "col", col),
                    "Use move_node to update parentId; id and expanded cannot be written via set_cell."
            );
        }
        if (ctx.newColKeys().contains(col) || !engine.hasColumn(sheet, col)) {
            throw coordinator.columnNotFound(docId, sheetId, col, ctx.newColKeys().contains(col));
        }
    }

    public static void ensureNodeExists(
            DocRoomCoordinator coordinator,
            DocRoomEngine engine,
            String docId,
            String sheetId,
            ArrayNode nodes,
            String nodeId,
            BatchContext ctx
    ) {
        if (ctx.newNodeIds().contains(nodeId) || engine.findNode(nodes, nodeId).isEmpty()) {
            throw coordinator.nodeNotFound(docId, sheetId, nodeId, ctx.newNodeIds().contains(nodeId));
        }
    }

    public static @Nullable String validateParentRef(
            DocRoomEngine engine,
            String docId,
            String sheetId,
            ArrayNode nodes,
            @Nullable String parentId,
            BatchContext ctx
    ) {
        String clean = (parentId == null || parentId.isEmpty()) ? null : parentId;
        if (clean != null && (ctx.newNodeIds().contains(clean) || engine.findNode(nodes, clean).isEmpty())) {
            throw new DocServiceException(
                    ErrorCode.PARENT_NOT_FOUND,
                    "Parent node '" + clean + "' not found in sheet '" + sheetId + "'.",
                    Map.of("docId", docId, "sheetId", sheetId, "parentId", clean),
                    ctx.newNodeIds().contains(clean)
                            ? "Intra-batch references to newly created nodes are not supported; insert parents in an earlier call."
                            : "Pass an existing parentId or null for a root node."
            );
        }
        return clean;
    }

    public static void checkCellSchema(
            SheetSchemaValidator validator,
            String docId,
            String sheetId,
            String nodeId,
            String colKey,
            String value,
            @Nullable JsonNode schema,
            boolean strictValidation,
            List<ValidationWarning> warnings
    ) {
        Optional<String> violation = validator.validateCellValue(value, schema);
        if (violation.isEmpty()) {
            return;
        }
        String reason = violation.get();
        if (strictValidation) {
            throw new DocServiceException(
                    ErrorCode.SCHEMA_VALIDATION_FAILED,
                    "Schema validation failed for column '" + colKey + "': " + reason,
                    Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId, "colKey", colKey, "value", value, "reason", reason),
                    "Provide a value matching the column schema, or set strictValidation=false."
            );
        }
        warnings.add(new ValidationWarning(sheetId, nodeId, colKey, value, reason));
    }

    public static void putNullableString(ObjectNode obj, String field, @Nullable String value) {
        if (value == null) {
            obj.putNull(field);
        } else {
            obj.put(field, value);
        }
    }
}

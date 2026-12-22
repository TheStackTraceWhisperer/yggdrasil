package com.yggdrasil.document.mutation.column;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.engine.op.LayoutBounds;
import com.yggdrasil.document.model.batch.BatchContext;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.model.result.MutationOutcome;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.template.DocTemplateFactory;
import com.yggdrasil.document.validation.SheetSchemaValidator;
import com.yggdrasil.document.validation.ValidationWarning;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Column metadata and schema validation mutations (US-13, US-14).
 */
@Service
public class ColumnMutationOps {
    private final DocRoomCoordinator coordinator;
    private final DocRoomEngine engine;
    private final DocTemplateFactory templates;
    private final SheetSchemaValidator validator;
    private final ObjectMapper mapper;

    public ColumnMutationOps(
            DocRoomCoordinator coordinator,
            DocRoomEngine engine,
            DocTemplateFactory templates,
            SheetSchemaValidator validator,
            ObjectMapper mapper
    ) {
        this.coordinator = coordinator;
        this.engine = engine;
        this.templates = templates;
        this.validator = validator;
        this.mapper = mapper;
    }

    public ServiceResult addColumn(
            String docId,
            String sheetId,
            String label,
            @Nullable String width,
            @Nullable JsonNode rawSchema,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "add_column", expectedRevision, actor,
                doc -> applyAddColumn(doc, docId, sheetId, label, width, rawSchema, BatchContext.empty()));
    }

    public ServiceResult updateColumn(
            String docId,
            String sheetId,
            String colKey,
            @Nullable String label,
            @Nullable String width,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "update_column", expectedRevision, actor,
                doc -> applyUpdateColumn(doc, docId, sheetId, colKey, label, width, BatchContext.empty()));
    }

    public ServiceResult removeColumn(
            String docId,
            String sheetId,
            String colKey,
            boolean purgeCellData,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "remove_column", expectedRevision, actor,
                doc -> applyRemoveColumn(doc, docId, sheetId, colKey, purgeCellData, BatchContext.empty()));
    }

    public ServiceResult setColumnSchema(
            String docId,
            String sheetId,
            String colKey,
            @Nullable JsonNode rawSchema,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "set_column_schema", expectedRevision, actor,
                doc -> applySetColumnSchema(doc, docId, sheetId, colKey, rawSchema, BatchContext.empty()));
    }

    public ServiceResult reorderColumns(
            String docId,
            String sheetId,
            @Nullable List<String> orderedKeys,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "reorder_columns", expectedRevision, actor,
                doc -> applyReorderColumns(doc, docId, sheetId, orderedKeys, BatchContext.empty()));
    }

    public MutationOutcome applyAddColumn(
            ObjectNode working,
            String docId,
            String sheetId,
            @Nullable String label,
            @Nullable String width,
            @Nullable JsonNode rawSchema,
            BatchContext ctx
    ) {
        ObjectNode sheet = requireExistingSheet(working, docId, sheetId, ctx);
        String cleanLabel = requireNonBlank(label, "Column label cannot be blank.");
        String cleanWidth = (width == null || width.isBlank())
                ? LayoutBounds.DEFAULT_COL_WIDTH
                : LayoutBounds.validateMcpColumnWidth(width);
        ObjectNode schemaObj = (rawSchema != null && !rawSchema.isNull() && !rawSchema.isMissingNode())
                ? validator.validateAndNormalizeSchema(rawSchema, mapper)
                : templates.defaultSchema(mapper, "freeform", List.of());

        String colKey = mintUniqueColumnKey(sheet);
        ArrayNode newCols = engine.ensureArray(sheet, "columns").deepCopy();
        newCols.addObject().put("key", colKey).put("label", cleanLabel).put("width", cleanWidth);
        ObjectNode newSchemas = engine.ensureObject(sheet, "columnSchemas").deepCopy();
        newSchemas.set(colKey, schemaObj);

        ObjectNode opMsg = buildSyncColumnsOp(sheetId, newCols, newSchemas);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("colKey", colKey);
        result.put("label", cleanLabel);
        result.put("width", cleanWidth);
        result.put("schema", schemaObj);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyUpdateColumn(
            ObjectNode working,
            String docId,
            String sheetId,
            String colKey,
            @Nullable String label,
            @Nullable String width,
            BatchContext ctx
    ) {
        ObjectNode sheet = requireExistingSheet(working, docId, sheetId, ctx);
        ensureColumnExists(docId, sheetId, sheet, colKey, ctx);
        if (label == null && width == null) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "update_column requires at least one of 'label' or 'width'.",
                    Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey),
                    "Provide label and/or width to update."
            );
        }
        String cleanLabel = label == null ? null : requireNonBlank(label, "Column label cannot be blank.");
        String cleanWidth = width == null ? null : LayoutBounds.validateMcpColumnWidth(width);

        ArrayNode newCols = engine.ensureArray(sheet, "columns").deepCopy();
        ObjectNode updatedCol = updateColumnEntry(newCols, colKey, cleanLabel, cleanWidth);
        ObjectNode opMsg = buildSyncColumnsOp(sheetId, newCols, engine.ensureObject(sheet, "columnSchemas").deepCopy());
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("colKey", colKey);
        result.put("column", updatedCol);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyRemoveColumn(
            ObjectNode working,
            String docId,
            String sheetId,
            String colKey,
            boolean purgeCellData,
            BatchContext ctx
    ) {
        ObjectNode sheet = requireExistingSheet(working, docId, sheetId, ctx);
        if (DocRoomEngine.PRIMARY_COLUMN_KEY.equals(colKey)) {
            throw new DocServiceException(
                    ErrorCode.PROTECTED_COLUMN,
                    "Cannot remove the primary 'name' column.",
                    Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey),
                    "You may rename or resize the 'name' column with update_column, but it cannot be removed."
            );
        }
        ensureColumnExists(docId, sheetId, sheet, colKey, ctx);

        ArrayNode newCols = copyColumnsExcluding(sheet, colKey);
        ObjectNode newSchemas = engine.ensureObject(sheet, "columnSchemas").deepCopy();
        newSchemas.remove(colKey);

        ObjectNode opMsg = buildSyncColumnsOp(sheetId, newCols, newSchemas);
        engine.applyOperation(working, opMsg);
        if (purgeCellData) {
            for (JsonNode n : engine.ensureArray(sheet, "nodes")) {
                if (n instanceof ObjectNode nodeObj) {
                    nodeObj.remove(colKey);
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("removedColKey", colKey);
        result.put("purgeCellData", purgeCellData);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applySetColumnSchema(
            ObjectNode working,
            String docId,
            String sheetId,
            String colKey,
            @Nullable JsonNode rawSchema,
            BatchContext ctx
    ) {
        ObjectNode sheet = requireExistingSheet(working, docId, sheetId, ctx);
        ensureColumnExists(docId, sheetId, sheet, colKey, ctx);
        ObjectNode normalizedSchema = validator.validateAndNormalizeSchema(rawSchema, mapper);

        ObjectNode opMsg = mapper.createObjectNode().put("op", "SET_SCHEMA").put("sheetId", sheetId).put("colKey", colKey);
        opMsg.set("schema", normalizedSchema.deepCopy());
        engine.applyOperation(working, opMsg);

        List<ValidationWarning> warnings = validator.validateSheetColumn(sheetId, sheet, colKey, normalizedSchema);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("colKey", colKey);
        result.put("schema", normalizedSchema);
        return new MutationOutcome(result, warnings, List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyReorderColumns(
            ObjectNode working,
            String docId,
            String sheetId,
            @Nullable List<String> orderedKeys,
            BatchContext ctx
    ) {
        ObjectNode sheet = requireExistingSheet(working, docId, sheetId, ctx);
        ArrayNode cleanKeys = ColumnReorderValidator.validate(docId, sheetId, sheet, orderedKeys, ctx, mapper);

        ObjectNode opMsg = mapper.createObjectNode().put("op", "REORDER_COLUMNS").put("sheetId", sheetId);
        opMsg.set("orderedKeys", cleanKeys);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("orderedKeys", cleanKeys.deepCopy());
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    private ObjectNode requireExistingSheet(ObjectNode working, String docId, String sheetId, BatchContext ctx) {
        if (ctx.newSheetIds().contains(sheetId)) {
            throw coordinator.sheetNotFound(docId, sheetId, true);
        }
        return coordinator.requireSheet(working, docId, sheetId);
    }

    private void ensureColumnExists(String docId, String sheetId, ObjectNode sheet, String colKey, BatchContext ctx) {
        if (ctx.newColKeys().contains(colKey) || !engine.hasColumn(sheet, colKey)) {
            throw coordinator.columnNotFound(docId, sheetId, colKey, ctx.newColKeys().contains(colKey));
        }
    }

    private ObjectNode updateColumnEntry(ArrayNode cols, String colKey, @Nullable String cleanLabel, @Nullable String cleanWidth) {
        for (JsonNode c : cols) {
            if (c instanceof ObjectNode colObj && colKey.equals(colObj.path("key").asText())) {
                if (cleanLabel != null) {
                    colObj.put("label", cleanLabel);
                }
                if (cleanWidth != null) {
                    colObj.put("width", cleanWidth);
                }
                colObj.remove("hidden");
                return colObj.deepCopy();
            }
        }
        throw new IllegalStateException("Column disappeared unexpectedly: " + colKey);
    }

    private ArrayNode copyColumnsExcluding(ObjectNode sheet, String excludedKey) {
        ArrayNode newCols = mapper.createArrayNode();
        for (JsonNode c : engine.ensureArray(sheet, "columns")) {
            if (c instanceof ObjectNode colObj && !excludedKey.equals(colObj.path("key").asText())) {
                ObjectNode clean = colObj.deepCopy();
                clean.remove("hidden");
                newCols.add(clean);
            }
        }
        return newCols;
    }

    private ObjectNode buildSyncColumnsOp(String sheetId, ArrayNode columns, ObjectNode schemas) {
        ObjectNode opMsg = mapper.createObjectNode().put("op", "SYNC_COLUMNS").put("sheetId", sheetId);
        opMsg.set("columns", columns);
        opMsg.set("columnSchemas", schemas);
        return opMsg;
    }

    private String mintUniqueColumnKey(ObjectNode sheet) {
        for (int attempt = 0; attempt < 32; attempt++) {
            String candidate = "col_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            if (!engine.hasColumn(sheet, candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to mint unique column key");
    }

    private String requireNonBlank(@Nullable String raw, String errorMessage) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, errorMessage);
        }
        return trimmed;
    }
}

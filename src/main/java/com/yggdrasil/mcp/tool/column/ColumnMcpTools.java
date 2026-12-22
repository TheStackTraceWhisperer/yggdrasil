package com.yggdrasil.mcp.tool.column;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yggdrasil.document.mutation.column.ColumnMutationOps;
import com.yggdrasil.error.exception.DocServiceException;
import com.yggdrasil.mcp.envelope.McpEnvelopeHelper;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.jspecify.annotations.Nullable;
import org.springaicommunity.mcp.annotation.McpTool;
import org.springaicommunity.mcp.annotation.McpTool.McpAnnotations;
import org.springaicommunity.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Column metadata and validation schema MCP tools (US-13, US-14).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class ColumnMcpTools {
    private final ColumnMutationOps columnOps;
    private final McpEnvelopeHelper envelope;
    private final ObjectMapper mapper;

    public ColumnMcpTools(ColumnMutationOps columnOps, McpEnvelopeHelper envelope, ObjectMapper mapper) {
        this.columnOps = columnOps;
        this.envelope = envelope;
        this.mapper = mapper;
    }

    @McpTool(
            name = "add_column",
            description = "Append a new column with a server-minted col_<8-hex> key and optional schema. Column visibility (hidden) is browser-local and not managed via MCP.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult addColumn(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Column display label.") String label,
            @McpToolParam(required = false, description = "CSS width string: integer pixels 60px-800px or 1%-100% (default '150px').") @Nullable String width,
            @McpToolParam(required = false, description = "Optional column schema object ({ type, minNum, maxNum, integerOnly, enumOptions, minDate, maxDate }).") @Nullable Map<String, Object> schema,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            JsonNode schemaNode = schema == null ? null : mapper.valueToTree(schema);
            return envelope.ok(columnOps.addColumn(docId, sheetId, label, width, schemaNode, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "update_column",
            description = "Update shared column metadata (label and/or width). Column visibility (hidden) is browser-local and not managed via MCP.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult updateColumn(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Column key to update.") String colKey,
            @McpToolParam(required = false, description = "New column display label.") @Nullable String label,
            @McpToolParam(required = false, description = "New CSS width string: integer pixels 60px-800px or 1%-100%.") @Nullable String width,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(columnOps.updateColumn(docId, sheetId, colKey, label, width, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "remove_column",
            description = "Remove a non-primary column definition and its schema. The primary 'name' column is protected. Cell values are retained unless purgeCellData=true.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult removeColumn(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Column key to remove (cannot be 'name').") String colKey,
            @McpToolParam(required = false, description = "If true, also strip the column key from all node objects (default false).") @Nullable Boolean purgeCellData,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(columnOps.removeColumn(docId, sheetId, colKey, Boolean.TRUE.equals(purgeCellData), expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "set_column_schema",
            description = "Configure typed validation rules (freeform, number, enum, date, boolean) for a column. Returns existing violating cells in validationWarnings[].",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult setColumnSchema(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Column key to configure.") String colKey,
            @McpToolParam(required = true, description = "Schema object ({ type, minNum, maxNum, integerOnly, enumOptions, minDate, maxDate }).") @Nullable Map<String, Object> schema,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            JsonNode schemaNode = schema == null ? null : mapper.valueToTree(schema);
            return envelope.ok(columnOps.setColumnSchema(docId, sheetId, colKey, schemaNode, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "reorder_columns",
            description = "Reorder columns on a sheet using an exact permutation of existing column keys with 'name' strictly pinned at index 0.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult reorderColumns(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Exact permutation of existing column keys with 'name' at index 0.") List<String> orderedKeys,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(columnOps.reorderColumns(docId, sheetId, orderedKeys, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }
}

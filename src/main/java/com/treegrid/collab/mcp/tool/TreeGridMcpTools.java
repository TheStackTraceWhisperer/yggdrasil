package com.treegrid.collab.mcp.tool;

import com.treegrid.collab.document.service.DocService;
import com.treegrid.collab.error.code.ErrorCode;
import com.treegrid.collab.error.exception.DocServiceException;
import com.treegrid.collab.mcp.envelope.McpEnvelopeHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springaicommunity.mcp.annotation.McpTool;
import org.springaicommunity.mcp.annotation.McpTool.McpAnnotations;
import org.springaicommunity.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exposes all 19 canonical Tree-Grid MCP tools defined by SPEC-MCP-001 (02-user-stories-and-acceptance-criteria.md).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class TreeGridMcpTools {
    private final DocService docService;
    private final McpEnvelopeHelper envelope;
    private final ObjectMapper mapper;

    public TreeGridMcpTools(DocService docService, McpEnvelopeHelper envelope, ObjectMapper mapper) {
        this.docService = docService;
        this.envelope = envelope;
        this.mapper = mapper;
    }

    // -------------------------------------------------------------------------
    // Read & Query Tools (US-01 .. US-04, US-16)
    // -------------------------------------------------------------------------

    @McpTool(
            name = "list_documents",
            description = "List all persisted Tree-Grid documents sorted by updatedAt descending.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listDocuments(
            @McpToolParam(required = false, description = "Maximum documents to return (default 50, max 200).") Integer limit,
            @McpToolParam(required = false, description = "Zero-based pagination offset (default 0).") Integer offset
    ) {
        try {
            int resolvedLimit = limit == null ? 50 : limit;
            int resolvedOffset = offset == null ? 0 : offset;
            return envelope.ok(null, null, docService.listDocuments(resolvedLimit, resolvedOffset), List.of());
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "get_document_summary",
            description = "Return compact document metadata (sheets, columns, columnSchemas, node counts, maxDepth) without node rows.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getDocumentSummary(
            @McpToolParam(required = true, description = "Document identifier.") String docId
    ) {
        try {
            return envelope.ok(docService.getDocumentSummary(docId));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "get_sheet",
            description = "Read a sheet as a nested tree or paginated flat row list with optional projection, root subtree, and depth cap.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getSheet(
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = false, description = "Output format: 'tree' (default) or 'flat'.") String format,
            @McpToolParam(required = false, description = "Optional root node ID to restrict to a subtree.") String rootNodeId,
            @McpToolParam(required = false, description = "Optional zero-indexed max depth cap from root(s).") Integer maxDepth,
            @McpToolParam(required = false, description = "Optional list of column keys to include (id, parentId, and name in tree mode are always preserved).") List<String> columns,
            @McpToolParam(required = false, description = "Maximum nodes to return (default 200, max 1000).") Integer limit,
            @McpToolParam(required = false, description = "Zero-based pagination offset for flat format (default 0).") Integer offset
    ) {
        try {
            int resolvedLimit = limit == null ? 200 : limit;
            int resolvedOffset = offset == null ? 0 : offset;
            return envelope.ok(docService.getSheet(docId, sheetId, format, rootNodeId, maxDepth, columns, resolvedLimit, resolvedOffset));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "search_nodes",
            description = "Search and filter nodes server-side by substring text, exact column values, parent subtree, or schema violations.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult searchNodes(
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = false, description = "Case-insensitive substring search across cell values.") String query,
            @McpToolParam(required = false, description = "Exact column-key to expected-value filters (empty string matches blank/missing).") Map<String, String> filters,
            @McpToolParam(required = false, description = "Optional ancestor node ID to restrict search to its descendants.") String parentId,
            @McpToolParam(required = false, description = "Include ancestor rows with matched=false for tree context (default true).") Boolean includeAncestors,
            @McpToolParam(required = false, description = "Return only nodes violating columnSchemas with violations[] (default false).") Boolean onlyInvalid,
            @McpToolParam(required = false, description = "Maximum matched nodes to return (default 100, max 500).") Integer limit
    ) {
        try {
            boolean incAnc = includeAncestors == null || includeAncestors;
            boolean invalidOnly = Boolean.TRUE.equals(onlyInvalid);
            int resolvedLimit = limit == null ? 100 : limit;
            return envelope.ok(docService.searchNodes(docId, sheetId, query, filters, parentId, incAnc, invalidOnly, resolvedLimit));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "get_op_history",
            description = "Inspect recent persisted operations for a document (newest-first) with actor and source attribution.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getOpHistory(
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = false, description = "Maximum history entries to return (default 20, max 200).") Integer limit,
            @McpToolParam(required = false, description = "Return operations with seq strictly less than beforeSeq.") Long beforeSeq,
            @McpToolParam(required = false, description = "Optional source filter: 'ws' or 'mcp'.") String source
    ) {
        try {
            int resolvedLimit = limit == null ? 20 : limit;
            return envelope.ok(docService.getOpHistory(docId, resolvedLimit, beforeSeq, source));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    // -------------------------------------------------------------------------
    // Document & Sheet Lifecycle Tools (US-06, US-07)
    // -------------------------------------------------------------------------

    @McpTool(
            name = "create_document",
            description = "Create a new Tree-Grid document server-side without requiring a browser session.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult createDocument(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "New document identifier (1-128 chars, alphanumeric/._-).") String docId,
            @McpToolParam(required = false, description = "Initial sheet tab name (default 'Sheet 1').") String initialSheetName,
            @McpToolParam(required = false, description = "Include default columns and enum schemas (default true).") Boolean includeDefaultColumns,
            @McpToolParam(required = false, description = "If true, return existing document summary instead of DOC_ALREADY_EXISTS (default false).") Boolean ifNotExists
    ) {
        try {
            boolean defCols = includeDefaultColumns == null || includeDefaultColumns;
            boolean idemp = Boolean.TRUE.equals(ifNotExists);
            return envelope.ok(docService.createDocument(docId, initialSheetName, defCols, idemp, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "add_sheet",
            description = "Add a new sheet tab with a server-minted UUIDv4 sheetId. Optionally copy columns and schemas from templateSheetId.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult addSheet(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "New sheet name (trimmed, 1-100 chars).") String name,
            @McpToolParam(required = false, description = "Optional existing sheetId whose columns and schemas are copied.") String templateSheetId,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            return envelope.ok(docService.addSheet(docId, name, templateSheetId, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "rename_sheet",
            description = "Rename an existing sheet tab.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult renameSheet(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "New sheet name (trimmed, 1-100 chars).") String name,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            return envelope.ok(docService.renameSheet(docId, sheetId, name, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "delete_sheet",
            description = "Delete a sheet tab. Rejects deleting the last remaining sheet with LAST_SHEET_PROTECTED.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult deleteSheet(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier to delete.") String sheetId,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            return envelope.ok(docService.deleteSheet(docId, sheetId, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    // -------------------------------------------------------------------------
    // Hierarchy & Cell Mutation Tools (US-08 .. US-12)
    // -------------------------------------------------------------------------

    @McpTool(
            name = "set_cell",
            description = "Update a single cell value with schema awareness. Non-strict mode emits validationWarnings[]; strictValidation=true rejects violations.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult setCell(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Target node identifier.") String nodeId,
            @McpToolParam(required = true, description = "Column key defined in sheet columns[].") String col,
            @McpToolParam(required = true, description = "Scalar value (string, number, boolean, or null which clears the cell).") Object value,
            @McpToolParam(required = false, description = "Reject schema violations instead of emitting warnings (default false).") Boolean strictValidation,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            boolean strict = Boolean.TRUE.equals(strictValidation);
            return envelope.ok(docService.setCell(docId, sheetId, nodeId, col, value, strict, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "insert_node",
            description = "Insert a new root or child node with a server-minted UUIDv4 id and optional initial cell values.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult insertNode(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Display name for the primary 'name' column.") String name,
            @McpToolParam(required = false, description = "Parent node ID, or null/omitted for a root node.") String parentId,
            @McpToolParam(required = false, description = "Optional existing node ID to insert immediately after.") String afterNodeId,
            @McpToolParam(required = false, description = "Optional map of column key to scalar value.") Map<String, Object> cells,
            @McpToolParam(required = false, description = "Reject schema violations instead of emitting warnings (default false).") Boolean strictValidation,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            boolean strict = Boolean.TRUE.equals(strictValidation);
            return envelope.ok(docService.insertNode(docId, sheetId, name, parentId, afterNodeId, cells, strict, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "move_node",
            description = "Reparent a node under another node (or null to make it a root node) with cycle detection.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult moveNode(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Node identifier to move.") String nodeId,
            @McpToolParam(required = false, description = "New parent node ID, or null to move to root.") String parentId,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            return envelope.ok(docService.moveNode(docId, sheetId, nodeId, parentId, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "swap_nodes",
            description = "Swap the flat array positions of two distinct nodes. Visible sibling order changes only when they share a parent.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult swapNodes(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "First node identifier.") String nodeIdA,
            @McpToolParam(required = true, description = "Second node identifier (must differ from nodeIdA).") String nodeIdB,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            return envelope.ok(docService.swapNodes(docId, sheetId, nodeIdA, nodeIdB, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "delete_node",
            description = "Delete a node. Defaults to cascade=true to remove all descendants cleanly in one atomic op.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult deleteNode(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Node identifier to delete.") String nodeId,
            @McpToolParam(required = false, description = "Cascade delete descendants (default true).") Boolean cascade,
            @McpToolParam(required = false, description = "When cascade=false and children exist: 'reject' (default) or 'reparent'.") String orphanPolicy,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            boolean doCascade = cascade == null || cascade;
            return envelope.ok(docService.deleteNode(docId, sheetId, nodeId, doCascade, orphanPolicy, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "batch_mutate",
            description = "Execute multiple mutations atomically in one SQLite transaction. All created IDs are server-minted; intra-batch cross-references to newly created IDs are not supported.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult batchMutate(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Array of { tool, args } objects (max 200). Nested batch_mutate is rejected.") List<Map<String, Object>> operations,
            @McpToolParam(required = false, description = "Reject schema violations across the batch instead of emitting opIndex-tagged warnings (default false).") Boolean strictValidation,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            boolean strict = Boolean.TRUE.equals(strictValidation);
            List<DocService.BatchOpInput> inputs = parseBatchOperations(operations);
            return envelope.ok(docService.batchMutate(docId, inputs, strict, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    // -------------------------------------------------------------------------
    // Column & Schema Management Tools (US-13, US-14)
    // -------------------------------------------------------------------------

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
            @McpToolParam(required = false, description = "CSS width string (default '150px').") String width,
            @McpToolParam(required = false, description = "Optional column schema object ({ type, minNum, maxNum, integerOnly, enumOptions, minDate, maxDate }).") Map<String, Object> schema,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            JsonNode schemaNode = schema == null ? null : mapper.valueToTree(schema);
            return envelope.ok(docService.addColumn(docId, sheetId, label, width, schemaNode, expectedRevision, envelope.extractActor(exchange)));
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
            @McpToolParam(required = false, description = "New column display label.") String label,
            @McpToolParam(required = false, description = "New CSS width string.") String width,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            return envelope.ok(docService.updateColumn(docId, sheetId, colKey, label, width, expectedRevision, envelope.extractActor(exchange)));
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
            @McpToolParam(required = false, description = "If true, also strip the column key from all node objects (default false).") Boolean purgeCellData,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            boolean purge = Boolean.TRUE.equals(purgeCellData);
            return envelope.ok(docService.removeColumn(docId, sheetId, colKey, purge, expectedRevision, envelope.extractActor(exchange)));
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
            @McpToolParam(required = true, description = "Schema object ({ type, minNum, maxNum, integerOnly, enumOptions, minDate, maxDate }).") Map<String, Object> schema,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") Long expectedRevision
    ) {
        try {
            JsonNode schemaNode = schema == null ? null : mapper.valueToTree(schema);
            return envelope.ok(docService.setColumnSchema(docId, sheetId, colKey, schemaNode, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @SuppressWarnings("unchecked")
    private List<DocService.BatchOpInput> parseBatchOperations(List<Map<String, Object>> operations) {
        if (operations == null) {
            return null;
        }
        List<DocService.BatchOpInput> parsed = new ArrayList<>(operations.size());
        for (int i = 0; i < operations.size(); i++) {
            Map<String, Object> raw = operations.get(i);
            if (raw == null) {
                throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Batch operation at index " + i + " cannot be null.");
            }
            Object toolObj = raw.get("tool");
            String tool = toolObj == null ? null : String.valueOf(toolObj);
            Object argsObj = raw.get("args");
            Map<String, Object> args;
            if (argsObj == null) {
                args = Map.of();
            } else if (argsObj instanceof Map<?, ?> m) {
                args = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    args.put(String.valueOf(e.getKey()), e.getValue());
                }
            } else {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Batch operation at index " + i + " has non-object 'args'.",
                        Map.of("index", i),
                        "Provide args as a JSON object."
                );
            }
            parsed.add(new DocService.BatchOpInput(tool, args));
        }
        return parsed;
    }
}

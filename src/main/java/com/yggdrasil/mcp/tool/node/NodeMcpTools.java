package com.yggdrasil.mcp.tool.node;

import com.yggdrasil.document.mutation.batch.BatchMutationService;
import com.yggdrasil.document.mutation.node.NodeMutationOps;
import com.yggdrasil.document.mutation.node.RowHeightMutationOps;
import com.yggdrasil.error.exception.DocServiceException;
import com.yggdrasil.mcp.envelope.McpEnvelopeHelper;
import com.yggdrasil.mcp.tool.batch.BatchOpParser;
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
 * Node, cell, and atomic batch mutation MCP tools (US-08..US-12).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class NodeMcpTools {
    private final NodeMutationOps nodeOps;
    private final RowHeightMutationOps rowHeightOps;
    private final BatchMutationService batchService;
    private final McpEnvelopeHelper envelope;

    public NodeMcpTools(
            NodeMutationOps nodeOps,
            RowHeightMutationOps rowHeightOps,
            BatchMutationService batchService,
            McpEnvelopeHelper envelope
    ) {
        this.nodeOps = nodeOps;
        this.rowHeightOps = rowHeightOps;
        this.batchService = batchService;
        this.envelope = envelope;
    }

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
            @McpToolParam(required = true, description = "Scalar value (string, number, boolean, or null which clears the cell).") @Nullable Object value,
            @McpToolParam(required = false, description = "Reject schema violations instead of emitting warnings (default false).") @Nullable Boolean strictValidation,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(nodeOps.setCell(docId, sheetId, nodeId, col, value,
                    Boolean.TRUE.equals(strictValidation), expectedRevision, envelope.resolveActor(exchange)));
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
            @McpToolParam(required = false, description = "Parent node ID, or null/omitted for a root node.") @Nullable String parentId,
            @McpToolParam(required = false, description = "Optional existing node ID to insert immediately after.") @Nullable String afterNodeId,
            @McpToolParam(required = false, description = "Optional map of column key to scalar value.") @Nullable Map<String, @Nullable Object> cells,
            @McpToolParam(required = false, description = "Reject schema violations instead of emitting warnings (default false).") @Nullable Boolean strictValidation,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(nodeOps.insertNode(docId, sheetId, name, parentId, afterNodeId, cells,
                    Boolean.TRUE.equals(strictValidation), expectedRevision, envelope.resolveActor(exchange)));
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
            @McpToolParam(required = false, description = "New parent node ID, or null to move to root.") @Nullable String parentId,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(nodeOps.moveNode(docId, sheetId, nodeId, parentId, expectedRevision, envelope.resolveActor(exchange)));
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
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(nodeOps.swapNodes(docId, sheetId, nodeIdA, nodeIdB, expectedRevision, envelope.resolveActor(exchange)));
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
            @McpToolParam(required = false, description = "Cascade delete descendants (default true).") @Nullable Boolean cascade,
            @McpToolParam(required = false, description = "When cascade=false and children exist: 'reject' (default) or 'reparent'.") @Nullable String orphanPolicy,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(nodeOps.deleteNode(docId, sheetId, nodeId, cascade == null || cascade,
                    orphanPolicy, expectedRevision, envelope.resolveActor(exchange)));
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
            @McpToolParam(required = false, description = "Reject schema violations across the batch instead of emitting opIndex-tagged warnings (default false).") @Nullable Boolean strictValidation,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(batchService.batchMutate(docId, BatchOpParser.parse(operations),
                    Boolean.TRUE.equals(strictValidation), expectedRevision, envelope.resolveActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    @McpTool(
            name = "set_row_height",
            description = "Set or clear a shared per-row height override in sheet.rowHeights (integer 24..400 pixels, or null to clear).",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult setRowHeight(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = true, description = "Target node identifier.") String nodeId,
            @McpToolParam(required = true, description = "Integer pixel height in [24, 400], or null to clear the shared override.") @Nullable Object heightPx,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(rowHeightOps.setRowHeight(docId, sheetId, nodeId, heightPx, expectedRevision, envelope.resolveActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }
}

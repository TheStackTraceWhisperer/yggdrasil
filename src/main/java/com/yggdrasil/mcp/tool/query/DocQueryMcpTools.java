package com.yggdrasil.mcp.tool.query;

import com.yggdrasil.document.model.presence.CursorTarget;
import com.yggdrasil.document.presence.PresenceEmitter;
import com.yggdrasil.document.query.DocQueryService;
import com.yggdrasil.document.query.search.NodeSearchService;
import com.yggdrasil.document.query.sheet.SheetTreeProjector;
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
 * Read-only MCP tools for document discovery, summaries, projection, search, and op history (US-01..US-04, US-16).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class DocQueryMcpTools {
    private final DocQueryService queryService;
    private final SheetTreeProjector sheetProjector;
    private final NodeSearchService searchService;
    private final McpEnvelopeHelper envelope;
    private final PresenceEmitter presenceEmitter;

    public DocQueryMcpTools(
            DocQueryService queryService,
            SheetTreeProjector sheetProjector,
            NodeSearchService searchService,
            McpEnvelopeHelper envelope,
            PresenceEmitter presenceEmitter
    ) {
        this.queryService = queryService;
        this.sheetProjector = sheetProjector;
        this.searchService = searchService;
        this.envelope = envelope;
        this.presenceEmitter = presenceEmitter;
    }

    @McpTool(
            name = "list_documents",
            description = "List all persisted Yggdrasil documents sorted by updatedAt descending.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listDocuments(
            @McpToolParam(required = false, description = "Maximum documents to return (default 50, max 200).") @Nullable Integer limit,
            @McpToolParam(required = false, description = "Zero-based pagination offset (default 0).") @Nullable Integer offset
    ) {
        try {
            return envelope.ok(null, null, queryService.listDocuments(limit == null ? 50 : limit, offset == null ? 0 : offset), List.of());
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
            return envelope.ok(queryService.getDocumentSummary(docId));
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
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = false, description = "Output format: 'tree' (default) or 'flat'.") @Nullable String format,
            @McpToolParam(required = false, description = "Optional root node ID to restrict to a subtree.") @Nullable String rootNodeId,
            @McpToolParam(required = false, description = "Optional zero-indexed max depth cap from root(s).") @Nullable Integer maxDepth,
            @McpToolParam(required = false, description = "Optional list of column keys to include (id, parentId, and name in tree mode are always preserved).") @Nullable List<String> columns,
            @McpToolParam(required = false, description = "Maximum nodes to return (default 200, max 1000).") @Nullable Integer limit,
            @McpToolParam(required = false, description = "Zero-based pagination offset for flat format (default 0).") @Nullable Integer offset
    ) {
        try {
            var res = sheetProjector.getSheet(
                    docId, sheetId, format, rootNodeId, maxDepth, columns,
                    limit == null ? 200 : limit, offset == null ? 0 : offset
            );
            emitViewing(exchange, docId, sheetId, rootNodeId);
            return envelope.ok(res);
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
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = true, description = "Sheet identifier.") String sheetId,
            @McpToolParam(required = false, description = "Case-insensitive substring search across cell values.") @Nullable String query,
            @McpToolParam(required = false, description = "Exact column-key to expected-value filters (empty string matches blank/missing).") @Nullable Map<String, @Nullable String> filters,
            @McpToolParam(required = false, description = "Optional ancestor node ID to restrict search to its descendants.") @Nullable String parentId,
            @McpToolParam(required = false, description = "Include ancestor rows with matched=false for tree context (default true).") @Nullable Boolean includeAncestors,
            @McpToolParam(required = false, description = "Return only nodes violating columnSchemas with violations[] (default false).") @Nullable Boolean onlyInvalid,
            @McpToolParam(required = false, description = "Maximum matched nodes to return (default 100, max 500).") @Nullable Integer limit
    ) {
        try {
            var res = searchService.searchNodes(
                    docId, sheetId, query, filters, parentId,
                    includeAncestors == null || includeAncestors,
                    Boolean.TRUE.equals(onlyInvalid),
                    limit == null ? 100 : limit
            );
            emitViewing(exchange, docId, sheetId, parentId);
            return envelope.ok(res);
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }

    private void emitViewing(McpSyncServerExchange exchange, String docId, String sheetId, @Nullable String scopeNodeId) {
        String targetNodeId = (scopeNodeId != null && !scopeNodeId.isBlank()) ? scopeNodeId.trim() : null;
        String targetCol = targetNodeId != null ? "name" : null;
        presenceEmitter.emitMcpReadCursor(docId, envelope.resolveActor(exchange), new CursorTarget(sheetId, targetNodeId, targetCol));
    }

    @McpTool(
            name = "get_op_history",
            description = "Inspect recent persisted operations for a document (newest-first) with actor and source attribution.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getOpHistory(
            @McpToolParam(required = true, description = "Document identifier.") String docId,
            @McpToolParam(required = false, description = "Maximum history entries to return (default 20, max 200).") @Nullable Integer limit,
            @McpToolParam(required = false, description = "Return operations with seq strictly less than beforeSeq.") @Nullable Long beforeSeq,
            @McpToolParam(required = false, description = "Optional source filter: 'ws' or 'mcp'.") @Nullable String source
    ) {
        try {
            return envelope.ok(queryService.getOpHistory(docId, limit == null ? 20 : limit, beforeSeq, source));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }
}

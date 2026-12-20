package com.yggdrasil.mcp.tool.lifecycle;

import com.yggdrasil.document.mutation.sheet.SheetMutationOps;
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

/**
 * Document creation and sheet lifecycle MCP tools (US-06, US-07).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class DocLifecycleMcpTools {
    private final SheetMutationOps sheetOps;
    private final McpEnvelopeHelper envelope;

    public DocLifecycleMcpTools(SheetMutationOps sheetOps, McpEnvelopeHelper envelope) {
        this.sheetOps = sheetOps;
        this.envelope = envelope;
    }

    @McpTool(
            name = "create_document",
            description = "Create a new Yggdrasil document server-side without requiring a browser session.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult createDocument(
            McpSyncServerExchange exchange,
            @McpToolParam(required = true, description = "New document identifier (1-128 chars, alphanumeric/._-).") String docId,
            @McpToolParam(required = false, description = "Initial sheet tab name (default 'Sheet 1').") @Nullable String initialSheetName,
            @McpToolParam(required = false, description = "Include default columns and enum schemas (default true).") @Nullable Boolean includeDefaultColumns,
            @McpToolParam(required = false, description = "If true, return existing document summary instead of DOC_ALREADY_EXISTS (default false).") @Nullable Boolean ifNotExists
    ) {
        try {
            return envelope.ok(sheetOps.createDocument(
                    docId, initialSheetName,
                    includeDefaultColumns == null || includeDefaultColumns,
                    Boolean.TRUE.equals(ifNotExists),
                    envelope.extractActor(exchange)
            ));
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
            @McpToolParam(required = false, description = "Optional existing sheetId whose columns and schemas are copied.") @Nullable String templateSheetId,
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(sheetOps.addSheet(docId, name, templateSheetId, expectedRevision, envelope.extractActor(exchange)));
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
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(sheetOps.renameSheet(docId, sheetId, name, expectedRevision, envelope.extractActor(exchange)));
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
            @McpToolParam(required = false, description = "Optional optimistic concurrency check against current revision.") @Nullable Long expectedRevision
    ) {
        try {
            return envelope.ok(sheetOps.deleteSheet(docId, sheetId, expectedRevision, envelope.extractActor(exchange)));
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }
}

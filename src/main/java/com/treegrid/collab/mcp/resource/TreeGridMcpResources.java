package com.treegrid.collab.mcp.resource;

import com.treegrid.collab.document.service.DocService;
import com.treegrid.collab.error.exception.DocServiceException;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import org.springaicommunity.mcp.annotation.McpResource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Exposes read-only MCP resources defined by SPEC-MCP-001 (US-05).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class TreeGridMcpResources {
    private final DocService docService;

    public TreeGridMcpResources(DocService docService) {
        this.docService = docService;
    }

    @McpResource(
            uri = "treegrid://docs",
            name = "treegrid-docs",
            title = "Tree-Grid Documents",
            description = "List of persisted Tree-Grid documents with updatedAt, revision, and sheetCount (capped at 200 docs).",
            mimeType = "application/json"
    )
    public ReadResourceResult listDocsResource() {
        try {
            String json = docService.readDocsResource();
            return new ReadResourceResult(List.of(new TextResourceContents("treegrid://docs", "application/json", json)));
        } catch (DocServiceException e) {
            throw toMcpError(e);
        }
    }

    @McpResource(
            uri = "treegrid://doc/{docId}",
            name = "treegrid-document",
            title = "Tree-Grid Document",
            description = "Full sanitized document JSON and revision (capped at 1 MB; returns truncation hint if oversized).",
            mimeType = "application/json"
    )
    public ReadResourceResult readDocumentResource(String docId) {
        try {
            String json = docService.readDocumentResource(docId);
            String uri = "treegrid://doc/" + docId;
            return new ReadResourceResult(List.of(new TextResourceContents(uri, "application/json", json)));
        } catch (DocServiceException e) {
            throw toMcpError(e);
        }
    }

    @McpResource(
            uri = "treegrid://doc/{docId}/sheet/{sheetId}",
            name = "treegrid-sheet",
            title = "Tree-Grid Sheet",
            description = "Full sanitized sheet JSON and revision (capped at 1 MB; returns truncation hint if oversized).",
            mimeType = "application/json"
    )
    public ReadResourceResult readSheetResource(String docId, String sheetId) {
        try {
            String json = docService.readSheetResource(docId, sheetId);
            String uri = "treegrid://doc/" + docId + "/sheet/" + sheetId;
            return new ReadResourceResult(List.of(new TextResourceContents(uri, "application/json", json)));
        } catch (DocServiceException e) {
            throw toMcpError(e);
        }
    }

    private McpError toMcpError(DocServiceException e) {
        return McpError.builder(ErrorCodes.INVALID_PARAMS)
                .message(e.getCode().name() + ": " + e.getMessage())
                .build();
    }
}

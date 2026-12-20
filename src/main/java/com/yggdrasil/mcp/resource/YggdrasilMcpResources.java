package com.yggdrasil.mcp.resource;

import com.yggdrasil.document.query.resource.DocResourceReader;
import com.yggdrasil.error.exception.DocServiceException;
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
public class YggdrasilMcpResources {
    private final DocResourceReader resourceReader;

    public YggdrasilMcpResources(DocResourceReader resourceReader) {
        this.resourceReader = resourceReader;
    }

    @McpResource(
            uri = "yggdrasil://docs",
            name = "yggdrasil-docs",
            title = "Yggdrasil Documents",
            description = "List of persisted Yggdrasil documents with updatedAt, revision, and sheetCount (capped at 200 docs).",
            mimeType = "application/json"
    )
    public ReadResourceResult listDocsResource() {
        try {
            return new ReadResourceResult(List.of(new TextResourceContents("yggdrasil://docs", "application/json", resourceReader.readDocsResource())));
        } catch (DocServiceException e) {
            throw toMcpError(e);
        }
    }

    @McpResource(
            uri = "yggdrasil://doc/{docId}",
            name = "yggdrasil-document",
            title = "Yggdrasil Document",
            description = "Full sanitized document JSON and revision (capped at 1 MB; returns truncation hint if oversized).",
            mimeType = "application/json"
    )
    public ReadResourceResult readDocumentResource(String docId) {
        try {
            return new ReadResourceResult(List.of(new TextResourceContents("yggdrasil://doc/" + docId, "application/json", resourceReader.readDocumentResource(docId))));
        } catch (DocServiceException e) {
            throw toMcpError(e);
        }
    }

    @McpResource(
            uri = "yggdrasil://doc/{docId}/sheet/{sheetId}",
            name = "yggdrasil-sheet",
            title = "Yggdrasil Sheet",
            description = "Full sanitized sheet JSON and revision (capped at 1 MB; returns truncation hint if oversized).",
            mimeType = "application/json"
    )
    public ReadResourceResult readSheetResource(String docId, String sheetId) {
        try {
            return new ReadResourceResult(List.of(new TextResourceContents(
                    "yggdrasil://doc/" + docId + "/sheet/" + sheetId,
                    "application/json",
                    resourceReader.readSheetResource(docId, sheetId)
            )));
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

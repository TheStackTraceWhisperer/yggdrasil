package com.treegrid.collab.mcp.envelope;

import com.treegrid.collab.document.service.DocService;
import com.treegrid.collab.error.exception.DocServiceException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.treegrid.collab.document.validation.SheetSchemaValidator.ValidationWarning;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Formats standardized MCP CallToolResult envelopes per SPEC-MCP-001 (02 & 04).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class McpEnvelopeHelper {
    private final ObjectMapper mapper;

    public McpEnvelopeHelper(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public CallToolResult ok(String docId, Long revision, Object data, List<ValidationWarning> warnings) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        if (docId != null) {
            body.put("docId", docId);
        }
        if (revision != null) {
            body.put("revision", revision);
        }
        body.put("data", data);
        body.put("validationWarnings", warnings == null ? List.of() : warnings);
        return CallToolResult.builder()
                .isError(false)
                .addTextContent(toJson(body))
                .build();
    }

    public CallToolResult ok(DocService.ServiceResult result) {
        return ok(result.docId(), result.revision(), result.data(), result.warnings());
    }

    public CallToolResult error(DocServiceException ex) {
        Map<String, Object> errorObj = new LinkedHashMap<>();
        errorObj.put("code", ex.getCode().name());
        errorObj.put("message", ex.getMessage());
        errorObj.put("details", ex.getDetails());
        errorObj.put("retryable", ex.isRetryable());
        if (ex.getSuggestion() != null && !ex.getSuggestion().isBlank()) {
            errorObj.put("suggestion", ex.getSuggestion());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", errorObj);
        return CallToolResult.builder()
                .isError(true)
                .addTextContent(toJson(body))
                .build();
    }

    public String extractActor(McpSyncServerExchange exchange) {
        if (exchange == null) {
            return "mcp:unknown";
        }
        McpSchema.Implementation clientInfo = exchange.getClientInfo();
        if (clientInfo == null || clientInfo.name() == null || clientInfo.name().isBlank()) {
            return "mcp:unknown";
        }
        String sanitized = clientInfo.name().trim().replaceAll("\\s+", "_");
        return "mcp:" + sanitized;
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize MCP tool envelope", e);
        }
    }
}

package com.yggdrasil.mcp.envelope;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.validation.ValidationWarning;
import com.yggdrasil.error.exception.DocServiceException;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.jspecify.annotations.Nullable;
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

    public CallToolResult ok(@Nullable String docId, @Nullable Long revision, Object data, @Nullable List<ValidationWarning> warnings) {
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

    public CallToolResult ok(ServiceResult result) {
        return ok(result.docId(), result.revision(), result.data(), result.warnings());
    }

    public CallToolResult error(DocServiceException ex) {
        Map<String, Object> errorObj = new LinkedHashMap<>();
        errorObj.put("code", ex.getCode().name());
        errorObj.put("message", ex.getMessage());
        errorObj.put("details", ex.getDetails());
        errorObj.put("retryable", ex.isRetryable());
        String suggestion = ex.getSuggestion();
        if (suggestion != null && !suggestion.isBlank()) {
            errorObj.put("suggestion", suggestion);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", errorObj);
        return CallToolResult.builder()
                .isError(true)
                .addTextContent(toJson(body))
                .build();
    }

    public String extractActor(@Nullable McpSyncServerExchange exchange) {
        if (exchange == null) {
            return "mcp:unknown";
        }
        McpSchema.Implementation clientInfo = exchange.getClientInfo();
        if (clientInfo == null || clientInfo.name() == null || clientInfo.name().isBlank()) {
            return "mcp:unknown";
        }
        return "mcp:" + clientInfo.name().trim().replaceAll("\\s+", "_");
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize MCP tool envelope", e);
        }
    }
}

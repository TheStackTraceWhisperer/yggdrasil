package com.yggdrasil.mcp.tool.presence;

import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import com.yggdrasil.mcp.envelope.McpEnvelopeHelper;
import com.yggdrasil.mcp.presence.McpAliasRegistry;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.jspecify.annotations.Nullable;
import org.springaicommunity.mcp.annotation.McpTool;
import org.springaicommunity.mcp.annotation.McpTool.McpAnnotations;
import org.springaicommunity.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ephemeral session presence MCP tool ({@code set_alias}, SPEC-UI-VIS-001 D7).
 */
@Component
@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)
public class PresenceMcpTools {
    private final McpAliasRegistry aliasRegistry;
    private final McpEnvelopeHelper envelope;

    public PresenceMcpTools(McpAliasRegistry aliasRegistry, McpEnvelopeHelper envelope) {
        this.aliasRegistry = aliasRegistry;
        this.envelope = envelope;
    }

    @McpTool(
            name = "set_alias",
            description = "Set or clear an ephemeral session display alias (1-24 printable non-control chars; null/empty clears back to clientInfo.name) used for live presence cursors and doc_ops.actor attribution.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult setAlias(
            McpSyncServerExchange exchange,
            @McpToolParam(required = false, description = "Display alias (1-24 printable non-control chars). Pass null or empty string to reset to default client name.") @Nullable String alias
    ) {
        try {
            String sessionId = exchange.sessionId();
            if (sessionId == null || sessionId.isBlank()) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Cannot set alias without an active MCP session ID.",
                        Map.of(),
                        false,
                        "Initialize a Streamable HTTP MCP session before calling set_alias."
                );
            }
            @Nullable String activeAlias = aliasRegistry.setAlias(sessionId, alias);
            PresenceActor actor = envelope.resolveActor(exchange);
            Map<String, @Nullable Object> data = new LinkedHashMap<>();
            data.put("alias", activeAlias);
            data.put("effectiveActor", actor.auditActor());
            data.put("defaultClientName", envelope.extractDefaultClientName(exchange));
            return envelope.ok(null, null, data, List.of());
        } catch (DocServiceException e) {
            return envelope.error(e);
        }
    }
}

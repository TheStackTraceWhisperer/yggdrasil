package com.yggdrasil.document.presence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.model.presence.BroadcastMeta;
import com.yggdrasil.document.model.presence.CursorTarget;
import com.yggdrasil.document.model.presence.PresenceActor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds ephemeral MCP {@code CURSOR} frames, derives cursor targets from mutation results,
 * and attaches broadcast-only {@code meta} without mutating persisted {@code doc_ops} payloads.
 */
@Component
public class PresenceFrameFactory {
    public static final int MCP_WRITE_TTL_MS = 4000;
    public static final int MCP_READ_TTL_MS = 2500;
    public static final String ACTION_VIEWING = "viewing";

    private final ObjectMapper mapper;

    public PresenceFrameFactory(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public String buildMcpCursorFrame(PresenceActor actor, String action, int ttlMs, CursorTarget target) {
        ObjectNode frame = mapper.createObjectNode();
        frame.put("op", "CURSOR");
        frame.put("clientId", actor.clientId());
        frame.put("user", actor.displayName());
        frame.put("source", "mcp");
        frame.put("sheetId", target.sheetId());
        String nodeId = target.nodeId();
        if (nodeId != null && !nodeId.isBlank()) {
            frame.put("nodeId", nodeId);
        }
        String col = target.col();
        if (col != null && !col.isBlank()) {
            frame.put("col", col);
        }
        frame.put("action", action);
        frame.put("ttlMs", ttlMs);
        return writeJson(frame);
    }

    /**
     * Returns new JSON payloads with top-level broadcast-only {@code meta} attached.
     * Persisted {@code doc_ops} payloads passed in remain untouched.
     */
    public List<String> enrichBroadcastPayloads(List<String> persistedPayloads, BroadcastMeta meta) {
        if (persistedPayloads.isEmpty()) {
            return List.of();
        }
        ObjectNode metaNode = buildMetaNode(meta);
        List<String> enriched = new ArrayList<>(persistedPayloads.size());
        for (String raw : persistedPayloads) {
            enriched.add(attachMeta(raw, metaNode));
        }
        return enriched;
    }

    public @Nullable CursorTarget extractCursorTarget(String opLabel, Map<String, Object> resultEntry) {
        String sheetId = firstNonBlankString(resultEntry, "sheetId", "deletedSheetId");
        if (sheetId == null) {
            return null;
        }
        return switch (opLabel) {
            case "set_cell" -> new CursorTarget(
                    sheetId,
                    nonBlankString(resultEntry.get("nodeId")),
                    nonBlankString(resultEntry.get("col"))
            );
            case "insert_node", "move_node", "set_row_height" -> new CursorTarget(
                    sheetId,
                    nonBlankString(resultEntry.get("nodeId")),
                    "name"
            );
            case "swap_nodes" -> new CursorTarget(
                    sheetId,
                    nonBlankString(resultEntry.get("nodeIdA")),
                    "name"
            );
            default -> new CursorTarget(sheetId, null, null);
        };
    }

    private ObjectNode buildMetaNode(BroadcastMeta meta) {
        ObjectNode node = mapper.createObjectNode();
        node.put("clientId", meta.clientId());
        node.put("user", meta.user());
        node.put("source", meta.source());
        if (meta.batchId() != null) {
            node.put("batchId", meta.batchId());
        }
        if (meta.batchSize() != null) {
            node.put("batchSize", meta.batchSize());
        }
        return node;
    }

    private String attachMeta(String rawJson, ObjectNode metaNode) {
        try {
            JsonNode parsed = mapper.readTree(rawJson);
            if (parsed instanceof ObjectNode obj) {
                obj.set("meta", metaNode.deepCopy());
                return writeJson(obj);
            }
            return rawJson;
        } catch (JsonProcessingException e) {
            return rawJson;
        }
    }

    private String writeJson(ObjectNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize presence JSON frame", e);
        }
    }

    private static @Nullable String firstNonBlankString(Map<String, Object> map, String firstKey, String secondKey) {
        String first = nonBlankString(map.get(firstKey));
        return first != null ? first : nonBlankString(map.get(secondKey));
    }

    private static @Nullable String nonBlankString(@Nullable Object value) {
        if (value instanceof String s && !s.isBlank()) {
            return s;
        }
        return null;
    }
}

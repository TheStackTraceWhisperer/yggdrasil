package com.yggdrasil.document.presence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yggdrasil.document.model.presence.BroadcastMeta;
import com.yggdrasil.document.model.presence.CursorTarget;
import com.yggdrasil.document.model.presence.PresenceActor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PresenceFrameFactoryTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final PresenceFrameFactory factory = new PresenceFrameFactory(mapper);

    @Test
    void buildsMcpCursorFramesAndEnrichesBroadcastMetaWithoutMutatingSourceList() throws Exception {
        PresenceActor actor = PresenceActor.forMcp("mcp:sess-1", "claude-triage", "mcp:claude-triage");
        CursorTarget target = new CursorTarget("sheet-1", "node-1", "status");

        JsonNode cursor = mapper.readTree(factory.buildMcpCursorFrame(
                actor, "set_cell", PresenceFrameFactory.MCP_WRITE_TTL_MS, target
        ));
        assertThat(cursor.path("op").asText()).isEqualTo("CURSOR");
        assertThat(cursor.path("clientId").asText()).isEqualTo("mcp:sess-1");
        assertThat(cursor.path("user").asText()).isEqualTo("claude-triage");
        assertThat(cursor.path("source").asText()).isEqualTo("mcp");
        assertThat(cursor.path("sheetId").asText()).isEqualTo("sheet-1");
        assertThat(cursor.path("nodeId").asText()).isEqualTo("node-1");
        assertThat(cursor.path("col").asText()).isEqualTo("status");
        assertThat(cursor.path("action").asText()).isEqualTo("set_cell");
        assertThat(cursor.path("ttlMs").asInt()).isEqualTo(4000);

        List<String> raw = List.of("{\"op\":\"SET_CELL\",\"sheetId\":\"sheet-1\",\"nodeId\":\"node-1\",\"col\":\"status\",\"value\":\"Done\"}");
        List<String> enriched = factory.enrichBroadcastPayloads(raw, BroadcastMeta.batch(actor, "b-12345678", 4));
        assertThat(raw.getFirst()).doesNotContain("\"meta\"");

        JsonNode broadcast = mapper.readTree(enriched.getFirst());
        assertThat(broadcast.path("meta").path("clientId").asText()).isEqualTo("mcp:sess-1");
        assertThat(broadcast.path("meta").path("user").asText()).isEqualTo("claude-triage");
        assertThat(broadcast.path("meta").path("source").asText()).isEqualTo("mcp");
        assertThat(broadcast.path("meta").path("batchId").asText()).isEqualTo("b-12345678");
        assertThat(broadcast.path("meta").path("batchSize").asInt()).isEqualTo(4);
    }

    @Test
    void extractsCursorTargetsAcrossAllMutationResultShapes() {
        assertThat(factory.extractCursorTarget("set_cell", Map.of("sheetId", "s1", "nodeId", "n1", "col", "status")))
                .isEqualTo(new CursorTarget("s1", "n1", "status"));
        assertThat(factory.extractCursorTarget("insert_node", Map.of("sheetId", "s1", "nodeId", "n2")))
                .isEqualTo(new CursorTarget("s1", "n2", "name"));
        assertThat(factory.extractCursorTarget("move_node", Map.of("sheetId", "s1", "nodeId", "n2")))
                .isEqualTo(new CursorTarget("s1", "n2", "name"));
        assertThat(factory.extractCursorTarget("set_row_height", Map.of("sheetId", "s1", "nodeId", "n2")))
                .isEqualTo(new CursorTarget("s1", "n2", "name"));
        assertThat(factory.extractCursorTarget("swap_nodes", Map.of("sheetId", "s1", "nodeIdA", "a1", "nodeIdB", "b1")))
                .isEqualTo(new CursorTarget("s1", "a1", "name"));
        assertThat(factory.extractCursorTarget("delete_sheet", Map.of("deletedSheetId", "s9")))
                .isEqualTo(new CursorTarget("s9", null, null));
        assertThat(factory.extractCursorTarget("add_column", Map.of("sheetId", "s1", "colKey", "col_1")))
                .isEqualTo(new CursorTarget("s1", null, null));
        assertThat(factory.extractCursorTarget("unknown", Map.of())).isNull();
    }
}

package com.yggdrasil.mcp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpStreamableHttpIT {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:sqlite:" + tempDir.resolve("mcp-it.sqlite").toAbsolutePath());
    }

    @LocalServerPort
    private int port;

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void fullMcpStreamableHttpLifecycleLiveWsBroadcastAndErrors() throws Exception {
        String mcpUrl = "http://localhost:" + port + "/mcp";

        // 1. Origin check (EC-25)
        HttpResponse<String> evilResp = http.send(
                HttpRequest.newBuilder(URI.create(mcpUrl))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json, text/event-stream")
                        .header("Origin", "https://evil.example")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(evilResp.statusCode()).isEqualTo(403);
        assertThat(evilResp.body()).contains("ORIGIN_FORBIDDEN");

        // 2. Initialize MCP session with allowed Origin
        HttpResponse<String> initResp = http.send(
                HttpRequest.newBuilder(URI.create(mcpUrl))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json, text/event-stream")
                        .header("Origin", "http://localhost:" + port)
                        .POST(HttpRequest.BodyPublishers.ofString("""
                                {
                                  "jsonrpc":"2.0",
                                  "id":1,
                                  "method":"initialize",
                                  "params":{
                                    "protocolVersion":"2025-03-26",
                                    "capabilities":{},
                                    "clientInfo":{"name":"mcp-it-client","version":"1.0.0"}
                                  }
                                }
                                """))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(initResp.statusCode()).isEqualTo(200);
        String sessionId = initResp.headers().firstValue("Mcp-Session-Id").orElseThrow();
        JsonNode initJson = parseMcpResponse(initResp.body());
        assertThat(initJson.path("result").path("serverInfo").path("name").asText()).isEqualTo("yggdrasil");

        // Send notifications/initialized
        HttpResponse<String> notifResp = sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        assertThat(notifResp.statusCode()).isIn(200, 202, 204);

        // 3. Verify all 22 tools (including set_alias), 3 resources/templates, and 3 prompts registered
        JsonNode toolsList = parseMcpResponse(sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}").body());
        assertThat(toolsList.path("result").path("tools")).hasSize(22);
        assertThat(toolsList.path("result").path("tools")).extracting(t -> t.path("name").asText()).contains("set_alias");

        JsonNode resourcesList = parseMcpResponse(sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"resources/list\",\"params\":{}}").body());
        assertThat(resourcesList.path("result").path("resources")).hasSize(1);
        assertThat(resourcesList.path("result").path("resources").get(0).path("uri").asText()).isEqualTo("yggdrasil://docs");

        JsonNode templatesList = parseMcpResponse(sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/templates/list\",\"params\":{}}").body());
        assertThat(templatesList.path("result").path("resourceTemplates")).hasSize(2);

        JsonNode promptsList = parseMcpResponse(sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"prompts/list\",\"params\":{}}").body());
        assertThat(promptsList.path("result").path("prompts")).hasSize(3);

        // 4. Connect live WS subscriber before creating doc
        StandardWebSocketClient wsClient = new StandardWebSocketClient();
        BlockingQueue<JsonNode> wsQueue = new LinkedBlockingQueue<>();
        WebSocketSession wsSession = wsClient.execute(
                new QueueHandler(wsQueue, mapper),
                new WebSocketHttpHeaders(),
                URI.create("ws://localhost:" + port + "/ws/doc/live-mcp-doc")
        ).get(5, TimeUnit.SECONDS);
        assertThat(awaitMessage(wsQueue, m -> "INIT".equals(m.path("op").asText())).path("state").isNull()).isTrue();

        // 5. create_document -> WS receives SYNC_FULL
        JsonNode createRes = callTool(mcpUrl, sessionId, 10, "create_document", Map.of(
                "docId", "live-mcp-doc",
                "initialSheetName", "Roadmap",
                "includeDefaultColumns", true
        ));
        assertThat(createRes.path("ok").asBoolean()).isTrue();
        String sheetId = createRes.path("data").path("sheetId").asText();
        assertThat(awaitMessage(wsQueue, m -> "SYNC_FULL".equals(m.path("op").asText()))).isNotNull();

        // 6. add_column + reject unknown param 'hidden' (-32602, EC-15)
        JsonNode unknownParamRaw = parseMcpResponse(sendMcp(mcpUrl, sessionId, mapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", 11, "method", "tools/call",
                "params", Map.of("name", "add_column", "arguments", Map.of(
                        "docId", "live-mcp-doc", "sheetId", sheetId, "label", "Bad", "hidden", true
                ))
        ))).body());
        assertThat(unknownParamRaw.path("error").path("code").asInt()).isEqualTo(-32602);

        JsonNode colRes = callTool(mcpUrl, sessionId, 12, "add_column", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "label", "Priority",
                "schema", Map.of("type", "enum", "enumOptions", List.of("P0", "P1", "P2"))
        ));
        String prioCol = colRes.path("data").path("colKey").asText();
        assertThat(prioCol).startsWith("col_");
        assertThat(awaitMessage(wsQueue, m -> "SYNC_COLUMNS".equals(m.path("op").asText()))).isNotNull();

        // 7. insert_node + set_cell -> WS broadcasts INSERT_NODE & SET_CELL
        JsonNode nodeRes = callTool(mcpUrl, sessionId, 13, "insert_node", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "name", "API Gateway",
                "cells", Map.of("env", "PROD", "status", "Active", prioCol, "P0")
        ));
        String nodeId = nodeRes.path("data").path("nodeId").asText();
        assertThat(awaitMessage(wsQueue, m -> "INSERT_NODE".equals(m.path("op").asText()))).isNotNull();

        JsonNode cellRes = callTool(mcpUrl, sessionId, 14, "set_cell", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "nodeId", nodeId,
                "col", "status", "value", "InvalidDraft", "strictValidation", false
        ));
        assertThat(cellRes.path("ok").asBoolean()).isTrue();
        assertThat(cellRes.path("validationWarnings")).hasSize(1);
        assertThat(awaitMessage(wsQueue, m -> "SET_CELL".equals(m.path("op").asText()))).isNotNull();

        // 7b. reorder_columns & set_row_height + batch_mutate + errors -> WS broadcasts
        List<String> newOrder = List.of("name", prioCol, "env", "status", "owner", "notes");
        JsonNode reorderRes = callTool(mcpUrl, sessionId, 20, "reorder_columns", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "orderedKeys", newOrder
        ));
        assertThat(reorderRes.path("ok").asBoolean()).isTrue();
        assertThat(awaitMessage(wsQueue, m -> "REORDER_COLUMNS".equals(m.path("op").asText())).path("orderedKeys"))
                .extracting(JsonNode::asText).containsExactlyElementsOf(newOrder);

        JsonNode badReorder = callTool(mcpUrl, sessionId, 21, "reorder_columns", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "orderedKeys", List.of("name", "nope")
        ));
        assertThat(badReorder.path("ok").asBoolean()).isFalse();
        assertThat(badReorder.path("error").path("code").asText()).isEqualTo("COLUMN_NOT_FOUND");

        JsonNode badPin = callTool(mcpUrl, sessionId, 22, "reorder_columns", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "orderedKeys", List.of(prioCol, "name", "env", "status", "owner", "notes")
        ));
        assertThat(badPin.path("ok").asBoolean()).isFalse();
        assertThat(badPin.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        JsonNode heightRes = callTool(mcpUrl, sessionId, 23, "set_row_height", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "nodeId", nodeId, "heightPx", 120
        ));
        assertThat(heightRes.path("ok").asBoolean()).isTrue();
        assertThat(awaitMessage(wsQueue, m -> "SET_ROW_HEIGHT".equals(m.path("op").asText())).path("heightPx").asInt()).isEqualTo(120);

        Map<String, Object> clearArgs = new LinkedHashMap<>();
        clearArgs.put("docId", "live-mcp-doc");
        clearArgs.put("sheetId", sheetId);
        clearArgs.put("nodeId", nodeId);
        clearArgs.put("heightPx", null);
        JsonNode clearHeightRes = callTool(mcpUrl, sessionId, 24, "set_row_height", clearArgs);
        assertThat(clearHeightRes.path("ok").asBoolean()).isTrue();
        assertThat(awaitMessage(wsQueue, m -> "SET_ROW_HEIGHT".equals(m.path("op").asText())).path("heightPx").isNull()).isTrue();

        JsonNode missingHeightParam = parseMcpResponse(sendMcp(mcpUrl, sessionId, mapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", 25, "method", "tools/call",
                "params", Map.of("name", "set_row_height", "arguments", Map.of(
                        "docId", "live-mcp-doc", "sheetId", sheetId, "nodeId", nodeId
                ))
        ))).body());
        assertThat(missingHeightParam.path("error").path("code").asInt()).isEqualTo(-32602);

        JsonNode badNodeHeight = callTool(mcpUrl, sessionId, 26, "set_row_height", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "nodeId", "missing-node", "heightPx", 100
        ));
        assertThat(badNodeHeight.path("error").path("code").asText()).isEqualTo("NODE_NOT_FOUND");

        JsonNode badRangeHeight = callTool(mcpUrl, sessionId, 27, "set_row_height", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "nodeId", nodeId, "heightPx", 500
        ));
        assertThat(badRangeHeight.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        List<String> batchOrder = List.of("name", "notes", prioCol, "env", "status", "owner");
        JsonNode batchRes = callTool(mcpUrl, sessionId, 28, "batch_mutate", Map.of(
                "docId", "live-mcp-doc",
                "operations", List.of(
                        Map.of("tool", "reorder_columns", "args", Map.of("sheetId", sheetId, "orderedKeys", batchOrder)),
                        Map.of("tool", "set_row_height", "args", Map.of("sheetId", sheetId, "nodeId", nodeId, "heightPx", 88))
                )
        ));
        assertThat(batchRes.path("ok").asBoolean()).isTrue();
        assertThat(awaitMessage(wsQueue, m -> "REORDER_COLUMNS".equals(m.path("op").asText())).path("orderedKeys"))
                .extracting(JsonNode::asText).containsExactlyElementsOf(batchOrder);
        JsonNode batchHeightMsg = awaitMessage(wsQueue, m -> "SET_ROW_HEIGHT".equals(m.path("op").asText()));
        assertThat(batchHeightMsg.path("heightPx").asInt()).isEqualTo(88);
        assertThat(batchHeightMsg.path("meta").path("batchSize").asInt()).isEqualTo(2);
        assertThat(batchHeightMsg.path("meta").path("batchId").asText()).startsWith("b-");
        assertThat(awaitMessage(wsQueue, m -> "CURSOR".equals(m.path("op").asText()) && "batch_mutate".equals(m.path("action").asText())).path("ttlMs").asInt()).isEqualTo(4000);

        // 8. search_nodes(onlyInvalid=true) emits viewing cursor & finds the warning cell
        wsQueue.clear();
        JsonNode searchRes = callTool(mcpUrl, sessionId, 15, "search_nodes", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "onlyInvalid", true
        ));
        assertThat(searchRes.path("data").path("totalMatched").asInt()).isEqualTo(1);
        JsonNode viewCursor = awaitMessage(wsQueue, m -> "CURSOR".equals(m.path("op").asText()));
        assertThat(viewCursor.path("source").asText()).isEqualTo("mcp");
        assertThat(viewCursor.path("action").asText()).isEqualTo("viewing");
        assertThat(viewCursor.path("ttlMs").asInt()).isEqualTo(2500);
        assertThat(viewCursor.path("clientId").asText()).isEqualTo("mcp:" + sessionId);

        // 8b. set_alias validation, concurrent session isolation (EC-VIS-18), broadcast meta & doc_ops.actor
        JsonNode badLenAlias = callTool(mcpUrl, sessionId, 30, "set_alias", Map.of("alias", "x".repeat(25)));
        assertThat(badLenAlias.path("ok").asBoolean()).isFalse();
        assertThat(badLenAlias.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        JsonNode badCtrlAlias = callTool(mcpUrl, sessionId, 31, "set_alias", Map.of("alias", "bad\nalias"));
        assertThat(badCtrlAlias.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        HttpResponse<String> initResp2 = http.send(
                HttpRequest.newBuilder(URI.create(mcpUrl))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json, text/event-stream")
                        .header("Origin", "http://localhost:" + port)
                        .POST(HttpRequest.BodyPublishers.ofString("""
                                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"mcp-it-client","version":"1.0.0"}}}
                                """))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        String sessionId2 = initResp2.headers().firstValue("Mcp-Session-Id").orElseThrow();
        sendMcp(mcpUrl, sessionId2, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

        assertThat(callTool(mcpUrl, sessionId, 32, "set_alias", Map.of("alias", "alpha-agent")).path("data").path("effectiveActor").asText()).isEqualTo("mcp:alpha-agent");
        assertThat(callTool(mcpUrl, sessionId2, 33, "set_alias", Map.of("alias", "beta-agent")).path("data").path("effectiveActor").asText()).isEqualTo("mcp:beta-agent");

        wsQueue.clear();
        callTool(mcpUrl, sessionId, 34, "set_cell", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "nodeId", nodeId, "col", "owner", "value", "Alpha"
        ));
        JsonNode alphaOp = awaitMessage(wsQueue, m -> "SET_CELL".equals(m.path("op").asText()));
        assertThat(alphaOp.path("meta").path("user").asText()).isEqualTo("alpha-agent");
        assertThat(alphaOp.path("meta").path("clientId").asText()).isEqualTo("mcp:" + sessionId);
        JsonNode alphaCursor = awaitMessage(wsQueue, m -> "CURSOR".equals(m.path("op").asText()));
        assertThat(alphaCursor.path("user").asText()).isEqualTo("alpha-agent");
        assertThat(alphaCursor.path("action").asText()).isEqualTo("set_cell");
        assertThat(alphaCursor.path("ttlMs").asInt()).isEqualTo(4000);

        wsQueue.clear();
        callTool(mcpUrl, sessionId2, 35, "get_sheet", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "rootNodeId", nodeId
        ));
        JsonNode betaCursor = awaitMessage(wsQueue, m -> "CURSOR".equals(m.path("op").asText()));
        assertThat(betaCursor.path("clientId").asText()).isEqualTo("mcp:" + sessionId2);
        assertThat(betaCursor.path("user").asText()).isEqualTo("beta-agent");
        assertThat(betaCursor.path("action").asText()).isEqualTo("viewing");
        assertThat(betaCursor.path("nodeId").asText()).isEqualTo(nodeId);
        assertThat(betaCursor.path("ttlMs").asInt()).isEqualTo(2500);

        // Reset alias back to default client name
        Map<String, Object> clearAliasArgs = new LinkedHashMap<>();
        clearAliasArgs.put("alias", null);
        assertThat(callTool(mcpUrl, sessionId, 36, "set_alias", clearAliasArgs).path("data").path("effectiveActor").asText()).isEqualTo("mcp:mcp-it-client");

        // 9. get_op_history attributes mcp alias actor and omits broadcast-only meta
        JsonNode histRes = callTool(mcpUrl, sessionId, 16, "get_op_history", Map.of(
                "docId", "live-mcp-doc", "source", "mcp", "limit", 10
        ));
        assertThat(histRes.path("data").path("operations").get(0).path("actor").asText()).isEqualTo("mcp:alpha-agent");
        assertThat(histRes.path("data").path("operations").get(0).path("payload").has("meta")).isFalse();

        // 10. Read resources
        JsonNode readDoc = parseMcpResponse(sendMcp(mcpUrl, sessionId, """
                {"jsonrpc":"2.0","id":17,"method":"resources/read","params":{"uri":"yggdrasil://doc/live-mcp-doc"}}
                """).body());
        assertThat(readDoc.path("result").path("contents").get(0).path("text").asText()).contains("API Gateway");

        // 11. Malformed JSON returns -32700 or 400
        HttpResponse<String> badJson = http.send(
                HttpRequest.newBuilder(URI.create(mcpUrl))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json, text/event-stream")
                        .POST(HttpRequest.BodyPublishers.ofString("{broken"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(badJson.statusCode()).isIn(200, 400);

        // 12. WebSocket evil Origin rejected (Phase 3 / D7)
        WebSocketHttpHeaders evilHeaders = new WebSocketHttpHeaders();
        evilHeaders.setOrigin("https://evil.example");
        assertThatThrownBy(() -> wsClient.execute(
                new QueueHandler(new LinkedBlockingQueue<>(), mapper),
                evilHeaders,
                URI.create("ws://localhost:" + port + "/ws/doc/live-mcp-doc")
        ).get(5, TimeUnit.SECONDS)).isInstanceOf(Exception.class);

        wsSession.close();
    }

    private JsonNode callTool(String mcpUrl, String sessionId, int id, String toolName, Map<String, Object> args) throws Exception {
        String body = mapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", id,
                "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", args)
        ));
        JsonNode rpcResp = parseMcpResponse(sendMcp(mcpUrl, sessionId, body).body());
        JsonNode content = rpcResp.path("result").path("content");
        assertThat(content.isArray() && !content.isEmpty())
                .as("Expected content[0] for %s, got: %s", toolName, rpcResp)
                .isTrue();
        String text = content.get(0).path("text").asText();
        return mapper.readTree(text);
    }

    private HttpResponse<String> sendMcp(String mcpUrl, String sessionId, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(mcpUrl))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (sessionId != null) {
            b.header("Mcp-Session-Id", sessionId);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode parseMcpResponse(String body) throws Exception {
        String trimmed = body.trim();
        if (trimmed.startsWith("{")) {
            return mapper.readTree(trimmed);
        }
        for (String line : trimmed.split("\n", -1)) {
            if (line.startsWith("data:")) {
                String data = line.substring(5).trim();
                if (!data.isEmpty()) {
                    return mapper.readTree(data);
                }
            }
        }
        throw new AssertionError("Unexpected MCP response body: " + body);
    }

    private JsonNode awaitMessage(BlockingQueue<JsonNode> queue, Predicate<JsonNode> matcher) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            long remaining = Math.max(10, deadline - System.currentTimeMillis());
            JsonNode msg = queue.poll(remaining, TimeUnit.MILLISECONDS);
            if (msg != null && matcher.test(msg)) {
                return msg;
            }
        }
        throw new AssertionError("Timed out waiting for matching WebSocket message");
    }

    private static final class QueueHandler extends TextWebSocketHandler {
        private final BlockingQueue<JsonNode> queue;
        private final ObjectMapper mapper;

        QueueHandler(BlockingQueue<JsonNode> queue, ObjectMapper mapper) {
            this.queue = queue;
            this.mapper = mapper;
        }

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
            queue.add(mapper.readTree(message.getPayload()));
        }
    }
}

package com.treegrid.collab.mcp;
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
        assertThat(initJson.path("result").path("serverInfo").path("name").asText()).isEqualTo("tree-grid-collab");

        // Send notifications/initialized
        HttpResponse<String> notifResp = sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        assertThat(notifResp.statusCode()).isIn(200, 202, 204);

        // 3. Verify all 19 tools, 3 resources/templates, and 3 prompts registered
        JsonNode toolsList = parseMcpResponse(sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}").body());
        assertThat(toolsList.path("result").path("tools")).hasSize(19);

        JsonNode resourcesList = parseMcpResponse(sendMcp(mcpUrl, sessionId, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"resources/list\",\"params\":{}}").body());
        assertThat(resourcesList.path("result").path("resources")).hasSize(1);
        assertThat(resourcesList.path("result").path("resources").get(0).path("uri").asText()).isEqualTo("treegrid://docs");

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

        // 8. search_nodes(onlyInvalid=true) finds the warning cell
        JsonNode searchRes = callTool(mcpUrl, sessionId, 15, "search_nodes", Map.of(
                "docId", "live-mcp-doc", "sheetId", sheetId, "onlyInvalid", true
        ));
        assertThat(searchRes.path("data").path("totalMatched").asInt()).isEqualTo(1);

        // 9. get_op_history attributes mcp actor
        JsonNode histRes = callTool(mcpUrl, sessionId, 16, "get_op_history", Map.of(
                "docId", "live-mcp-doc", "source", "mcp", "limit", 10
        ));
        assertThat(histRes.path("data").path("operations").get(0).path("actor").asText()).isEqualTo("mcp:mcp-it-client");

        // 10. Read resources
        JsonNode readDoc = parseMcpResponse(sendMcp(mcpUrl, sessionId, """
                {"jsonrpc":"2.0","id":17,"method":"resources/read","params":{"uri":"treegrid://doc/live-mcp-doc"}}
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
        String text = rpcResp.path("result").path("content").get(0).path("text").asText();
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
        for (String line : trimmed.split("\n")) {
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

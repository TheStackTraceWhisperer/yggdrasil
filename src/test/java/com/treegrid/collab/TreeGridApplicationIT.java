package com.treegrid.collab;

import com.treegrid.collab.document.persistence.SqliteDocStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TreeGridApplicationIT {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:sqlite:" + tempDir.resolve("app-it.sqlite").toAbsolutePath());
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private SqliteDocStore store;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void rootRedirectsToDefaultAndDocRouteServesHtml() {
        SimpleClientHttpRequestFactory noRedirectFactory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        TestRestTemplate noRedirect = new TestRestTemplate();
        noRedirect.getRestTemplate().setRequestFactory(noRedirectFactory);

        ResponseEntity<String> rootResp = noRedirect.exchange(
                "http://localhost:" + port + "/", HttpMethod.GET, null, String.class);
        assertThat(rootResp.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(rootResp.getHeaders().getLocation()).isNotNull();
        assertThat(rootResp.getHeaders().getLocation().getPath()).isEqualTo("/doc/default");

        ResponseEntity<String> docResp = restTemplate.getForEntity("/doc/it-doc", String.class);
        assertThat(docResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(docResp.getBody()).containsIgnoringCase("<html");
    }

    @Test
    void endToEndWebSocketCollaborationPersistsAndReloadsState() throws Exception {
        String wsUrl = "ws://localhost:" + port + "/ws/doc/it-collab";
        StandardWebSocketClient client = new StandardWebSocketClient();

        BlockingQueue<JsonNode> q1 = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> q2 = new LinkedBlockingQueue<>();

        WebSocketSession peer1 = client.execute(new QueueHandler(q1, mapper), wsUrl).get(5, TimeUnit.SECONDS);
        assertThat(awaitMessage(q1, m -> "INIT".equals(m.path("op").asText())).path("state").isNull()).isTrue();

        WebSocketSession peer2 = client.execute(new QueueHandler(q2, mapper), wsUrl).get(5, TimeUnit.SECONDS);
        assertThat(awaitMessage(q2, m -> "INIT".equals(m.path("op").asText())).path("state").isNull()).isTrue();
        assertThat(awaitMessage(q1, m -> "PEERS".equals(m.path("op").asText()) && m.path("count").asInt() == 2)).isNotNull();

        // Seed document with expanded=true
        peer1.sendMessage(new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"sheet-1","name":"Sheet 1","columns":[{"key":"name","label":"Item"}],"columnSchemas":{},"nodes":[{"id":"1","parentId":null,"name":"Root","expanded":true}]}]}}
                """));
        JsonNode syncFull = awaitMessage(q2, m -> "SYNC_FULL".equals(m.path("op").asText()));
        assertThat(syncFull.path("state").path("sheets").get(0).path("nodes").get(0).has("expanded")).isFalse();

        // Live mutations broadcast to peer2
        peer1.sendMessage(new TextMessage("""
                {"op":"SET_CELL","sheetId":"sheet-1","nodeId":"1","col":"name","value":"Updated Root"}
                """));
        assertThat(awaitMessage(q2, m -> "SET_CELL".equals(m.path("op").asText())).path("value").asText())
                .isEqualTo("Updated Root");

        peer1.sendMessage(new TextMessage("""
                {"op":"INSERT_NODE","sheetId":"sheet-1","node":{"id":"2","parentId":"1","name":"Child"},"afterNodeId":"1"}
                """));
        assertThat(awaitMessage(q2, m -> "INSERT_NODE".equals(m.path("op").asText())).path("node").path("id").asText())
                .isEqualTo("2");

        peer1.sendMessage(new TextMessage("""
                {"op":"ADD_SHEET","sheet":{"id":"sheet-2","name":"Second","columns":[{"key":"name","label":"Item"}],"columnSchemas":{},"nodes":[]}}
                """));
        assertThat(awaitMessage(q2, m -> "ADD_SHEET".equals(m.path("op").asText())).path("sheet").path("id").asText())
                .isEqualTo("sheet-2");

        peer1.sendMessage(new TextMessage("""
                {"op":"RENAME_SHEET","sheetId":"sheet-2","name":"Renamed Second"}
                """));
        assertThat(awaitMessage(q2, m -> "RENAME_SHEET".equals(m.path("op").asText())).path("name").asText())
                .isEqualTo("Renamed Second");

        peer1.sendMessage(new TextMessage("""
                {"op":"DELETE_SHEET","sheetId":"sheet-2"}
                """));
        assertThat(awaitMessage(q2, m -> "DELETE_SHEET".equals(m.path("op").asText())).path("sheetId").asText())
                .isEqualTo("sheet-2");

        // Cursor broadcast enriched with clientId
        peer1.sendMessage(new TextMessage("""
                {"op":"CURSOR","sheetId":"sheet-1","nodeId":"2","col":"name"}
                """));
        JsonNode cursor = awaitMessage(q2, m -> "CURSOR".equals(m.path("op").asText()));
        assertThat(cursor.path("clientId").asText()).isNotBlank();

        // Disconnect peer1 -> peer2 sees PEER_LEFT and PEERS count=1
        peer1.close();
        assertThat(awaitMessage(q2, m -> "PEER_LEFT".equals(m.path("op").asText()))).isNotNull();
        assertThat(awaitMessage(q2, m -> "PEERS".equals(m.path("op").asText()) && m.path("count").asInt() == 1)).isNotNull();

        // Disconnect last peer -> room evicts; peer3 reloads persisted state from SQLite
        peer2.close();
        assertThat(store.loadSnapshot("it-collab")).isPresent();

        BlockingQueue<JsonNode> q3 = new LinkedBlockingQueue<>();
        WebSocketSession peer3 = client.execute(new QueueHandler(q3, mapper), wsUrl).get(5, TimeUnit.SECONDS);
        JsonNode init3 = awaitMessage(q3, m -> "INIT".equals(m.path("op").asText()));
        JsonNode reloadedNodes = init3.path("state").path("sheets").get(0).path("nodes");
        assertThat(reloadedNodes).hasSize(2);
        assertThat(reloadedNodes.get(0).path("name").asText()).isEqualTo("Updated Root");
        assertThat(reloadedNodes.get(1).path("id").asText()).isEqualTo("2");
        peer3.close();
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

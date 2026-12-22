package com.yggdrasil.websocket.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.persistence.SqliteDocStore;
import com.yggdrasil.document.presence.PresenceEmitter;
import com.yggdrasil.document.presence.PresenceFrameFactory;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.ws.DocWsSyncService;
import com.yggdrasil.websocket.broadcast.DocRoomBroadcaster;
import com.yggdrasil.websocket.presence.WsSessionPresenceRegistry;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketExtension;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class DocWebSocketHandlerTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper mapper = new ObjectMapper();
    private JdbcTemplate jdbc;
    private SqliteDocStore store;
    private DocWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("unit-test.sqlite").toAbsolutePath();
        DriverManagerDataSource ds = new DriverManagerDataSource(dbUrl);
        ds.setDriverClassName("org.sqlite.JDBC");
        jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        store = new SqliteDocStore(jdbc, tx);
        store.init();

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        ObjectProvider<DocRoomBroadcaster> broadcasterProvider = bf.getBeanProvider(DocRoomBroadcaster.class);
        DocRoomEngine engine = new DocRoomEngine();
        PresenceFrameFactory presenceFrames = new PresenceFrameFactory(mapper);
        PresenceEmitter presenceEmitter = new PresenceEmitter(broadcasterProvider, presenceFrames);
        DocRoomCoordinator coordinator = new DocRoomCoordinator(store, engine, mapper, broadcasterProvider, presenceFrames, presenceEmitter);
        DocWsSyncService wsSyncService = new DocWsSyncService(coordinator, store, engine, mapper, presenceFrames);
        handler = new DocWebSocketHandler(wsSyncService, mapper, new WsSessionPresenceRegistry());
        bf.addBean("handler", handler);
    }

    @Test
    void connectSeedBroadcastCursorAndCloseFlow() throws Exception {
        FakeWebSocketSession s1 = new FakeWebSocketSession("s1", URI.create("ws://localhost:9090/ws/doc/unit-room"));
        FakeWebSocketSession s2 = new FakeWebSocketSession("s2", URI.create("ws://localhost:9090/ws/doc/unit-room"));

        handler.afterConnectionEstablished(s1);
        JsonNode init1 = mapper.readTree(s1.sent.get(0));
        assertThat(init1.path("op").asText()).isEqualTo("INIT");
        assertThat(init1.path("docId").asText()).isEqualTo("unit-room");
        assertThat(init1.path("clientId").asText()).isEqualTo("s1");
        assertThat(init1.path("state").isNull()).isTrue();

        handler.afterConnectionEstablished(s2);
        assertThat(mapper.readTree(s1.sent.getLast()).path("op").asText()).isEqualTo("PEERS");
        assertThat(mapper.readTree(s1.sent.getLast()).path("count").asInt()).isEqualTo(2);

        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"SET_CELL","sheetId":"sheet-1","nodeId":"1","col":"name","value":"Ignored"}
                """));
        assertThat(store.loadSnapshot("unit-room")).isEmpty();

        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"sheet-1","name":"Sheet 1","columns":[{"key":"name","label":"Item","hidden":true}],"nodes":[{"id":"1","parentId":null,"name":"Root","expanded":true}]}]}}
                """));
        JsonNode syncFromFirst = mapper.readTree(s2.sent.getLast());
        assertThat(syncFromFirst.path("op").asText()).isEqualTo("SYNC_FULL");
        assertThat(syncFromFirst.path("state").path("sheets").get(0).path("nodes").get(0).has("expanded")).isFalse();
        assertThat(syncFromFirst.path("state").path("sheets").get(0).path("columns").get(0).has("hidden")).isFalse();

        s2.sent.clear();
        handler.handleTextMessage(s2, new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"sheet-1","name":"Overwrite Attempt","nodes":[]}]}}
                """));
        JsonNode syncAuthoritative = mapper.readTree(s2.sent.getLast());
        assertThat(syncAuthoritative.path("op").asText()).isEqualTo("SYNC_FULL");
        assertThat(syncAuthoritative.path("state").path("sheets").get(0).path("name").asText()).isEqualTo("Sheet 1");

        s1.sent.clear();
        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"CURSOR","user":"Alice\\nBad","sheetId":"sheet-1","nodeId":"1","col":"name"}
                """));
        assertThat(s1.sent).isEmpty();
        JsonNode cursorMsg = mapper.readTree(s2.sent.getLast());
        assertThat(cursorMsg.path("op").asText()).isEqualTo("CURSOR");
        assertThat(cursorMsg.path("clientId").asText()).isEqualTo("s1");
        assertThat(cursorMsg.path("source").asText()).isEqualTo("ws");
        assertThat(cursorMsg.path("user").asText()).isEqualTo("AliceBad");

        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"SET_CELL","sheetId":"sheet-1","nodeId":"1","col":"name","value":"Updated"}
                """));
        JsonNode setCellBroadcast = mapper.readTree(s2.sent.getLast());
        assertThat(setCellBroadcast.path("value").asText()).isEqualTo("Updated");
        assertThat(setCellBroadcast.path("meta").path("clientId").asText()).isEqualTo("s1");
        assertThat(setCellBroadcast.path("meta").path("user").asText()).isEqualTo("AliceBad");
        assertThat(setCellBroadcast.path("meta").path("source").asText()).isEqualTo("ws");
        assertThat(store.loadSnapshot("unit-room").orElseThrow()).contains("Updated");
        var history = store.getOpHistory("unit-room", 5, null, "ws");
        assertThat(history).isNotEmpty();
        assertThat(history.getFirst().actor()).isEqualTo("ws:s1");
        assertThat(history.getFirst().payloadJson()).doesNotContain("\"meta\"");

        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"SET_CELL","sheetId":"sheet-1","nodeId":"missing","col":"name","value":"NoOp"}
                """));
        assertThat(s2.sent).isEmpty();

        s2.sent.clear();
        handler.afterConnectionClosed(s1, CloseStatus.NORMAL);
        assertThat(s2.sent.stream().map(this::opOf)).contains("PEER_LEFT", "PEERS");

        handler.afterConnectionClosed(s2, CloseStatus.NORMAL);
    }

    @Test
    void extractDocIdFallbacksAndCorruptSnapshotNotOverwritten() throws Exception {
        FakeWebSocketSession nullUri = new FakeWebSocketSession("u1", null);
        handler.afterConnectionEstablished(nullUri);
        assertThat(mapper.readTree(nullUri.sent.get(0)).path("docId").asText()).isEqualTo("default");
        handler.afterConnectionClosed(nullUri, CloseStatus.NORMAL);

        FakeWebSocketSession trailingSlash = new FakeWebSocketSession("u2", URI.create("ws://localhost:9090/ws/doc/"));
        handler.afterConnectionEstablished(trailingSlash);
        assertThat(mapper.readTree(trailingSlash.sent.get(0)).path("docId").asText()).isEqualTo("default");
        handler.afterConnectionClosed(trailingSlash, CloseStatus.NORMAL);

        jdbc.update("INSERT INTO documents (id, snapshot_json, updated_at, version) VALUES (?, ?, ?, ?)",
                "corrupt", "{bad-json", 1L, 1L);
        FakeWebSocketSession corruptSession = new FakeWebSocketSession("c1", URI.create("ws://localhost:9090/ws/doc/corrupt"));
        handler.afterConnectionEstablished(corruptSession);
        assertThat(mapper.readTree(corruptSession.sent.get(0)).path("state").isNull()).isTrue();

        handler.handleTextMessage(corruptSession, new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"s1","name":"Attempt Overwrite","nodes":[]}]}}
                """));
        assertThat(store.loadSnapshot("corrupt")).contains("{bad-json");

        FakeWebSocketSession closedPeer = new FakeWebSocketSession("c2", URI.create("ws://localhost:9090/ws/doc/corrupt"));
        closedPeer.open.set(false);
        handler.afterConnectionEstablished(closedPeer);
        FakeWebSocketSession throwingPeer = new FakeWebSocketSession("c3", URI.create("ws://localhost:9090/ws/doc/corrupt"));
        throwingPeer.throwOnSend = true;
        handler.afterConnectionEstablished(throwingPeer);
        handler.afterConnectionClosed(throwingPeer, CloseStatus.SERVER_ERROR);
    }

    @Test
    void reorderColumnsBroadcastsAuthoritativelyOnDivergenceAndRowHeightsSync() throws Exception {
        FakeWebSocketSession s1 = new FakeWebSocketSession("s1", URI.create("ws://localhost:9090/ws/doc/tvm-room"));
        FakeWebSocketSession s2 = new FakeWebSocketSession("s2", URI.create("ws://localhost:9090/ws/doc/tvm-room"));
        handler.afterConnectionEstablished(s1);
        handler.afterConnectionEstablished(s2);

        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"sheet-1","name":"Sheet 1","columns":[{"key":"name","label":"Item"},{"key":"status","label":"Status"},{"key":"owner","label":"Owner"}],"nodes":[{"id":"1","parentId":null,"name":"Root"}]}]}}
                """));

        // Matching order -> sender excluded, peer receives REORDER_COLUMNS
        s1.sent.clear();
        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"REORDER_COLUMNS","sheetId":"sheet-1","orderedKeys":["name","owner","status"]}
                """));
        assertThat(s1.sent).isEmpty();
        assertThat(mapper.readTree(s2.sent.getLast()).path("orderedKeys"))
                .extracting(JsonNode::asText).containsExactly("name", "owner", "status");

        // Concurrent column added via SYNC_COLUMNS; sender sends stale reorder -> BOTH receive authoritative order
        handler.handleTextMessage(s2, new TextMessage("""
                {"op":"SYNC_COLUMNS","sheetId":"sheet-1","columns":[{"key":"name","label":"Item"},{"key":"owner","label":"Owner"},{"key":"status","label":"Status"},{"key":"notes","label":"Notes","width":"5000px"}]}
                """));
        s1.sent.clear();
        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"REORDER_COLUMNS","sheetId":"sheet-1","orderedKeys":["name","status","owner"]}
                """));
        assertThat(s1.sent).hasSize(1);
        assertThat(s2.sent).hasSize(1);
        assertThat(mapper.readTree(s1.sent.getLast()).path("orderedKeys"))
                .extracting(JsonNode::asText).containsExactly("name", "status", "owner", "notes");
        assertThat(mapper.readTree(s2.sent.getLast()).path("orderedKeys"))
                .extracting(JsonNode::asText).containsExactly("name", "status", "owner", "notes");

        // SET_ROW_HEIGHT clamped & CLEAR_ROW_HEIGHTS broadcast and persisted
        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"SET_ROW_HEIGHT","sheetId":"sheet-1","nodeId":"1","heightPx":999}
                """));
        assertThat(mapper.readTree(s2.sent.getLast()).path("heightPx").asInt()).isEqualTo(400);
        assertThat(store.loadSnapshot("tvm-room").orElseThrow()).contains("\"rowHeights\":{\"1\":400}");

        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"CLEAR_ROW_HEIGHTS","sheetId":"sheet-1"}
                """));
        assertThat(mapper.readTree(s2.sent.getLast()).path("op").asText()).isEqualTo("CLEAR_ROW_HEIGHTS");
        assertThat(store.loadSnapshot("tvm-room").orElseThrow()).doesNotContain("rowHeights");

        handler.afterConnectionClosed(s1, CloseStatus.NORMAL);
        handler.afterConnectionClosed(s2, CloseStatus.NORMAL);
    }

    private String opOf(String json) {
        try {
            return mapper.readTree(json).path("op").asText();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static final class FakeWebSocketSession implements WebSocketSession {
        private final String id;
        private final @Nullable URI uri;
        private final Map<String, Object> attrs = new ConcurrentHashMap<>();
        final List<String> sent = new CopyOnWriteArrayList<>();
        final AtomicBoolean open = new AtomicBoolean(true);
        volatile boolean throwOnSend = false;

        FakeWebSocketSession(String id, @Nullable URI uri) {
            this.id = id;
            this.uri = uri;
        }

        @Override public String getId() { return id; }
        @Override public @Nullable URI getUri() { return uri; }
        @Override public HttpHeaders getHandshakeHeaders() { return new HttpHeaders(); }
        @Override public Map<String, Object> getAttributes() { return attrs; }
        @Override public @Nullable Principal getPrincipal() { return null; }
        @Override public @Nullable InetSocketAddress getLocalAddress() { return null; }
        @Override public @Nullable InetSocketAddress getRemoteAddress() { return null; }
        @Override public @Nullable String getAcceptedProtocol() { return null; }
        @Override public void setTextMessageSizeLimit(int messageSizeLimit) {}
        @Override public int getTextMessageSizeLimit() { return 2 * 1024 * 1024; }
        @Override public void setBinaryMessageSizeLimit(int messageSizeLimit) {}
        @Override public int getBinaryMessageSizeLimit() { return 2 * 1024 * 1024; }
        @Override public List<WebSocketExtension> getExtensions() { return List.of(); }
        @Override public void sendMessage(WebSocketMessage<?> message) throws IOException {
            if (throwOnSend) {
                throw new IOException("simulated send failure");
            }
            sent.add(String.valueOf(message.getPayload()));
        }
        @Override public boolean isOpen() { return open.get(); }
        @Override public void close() { open.set(false); }
        @Override public void close(CloseStatus status) { open.set(false); }
    }
}

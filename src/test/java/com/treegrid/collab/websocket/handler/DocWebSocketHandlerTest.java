package com.treegrid.collab.websocket.handler;

import com.treegrid.collab.document.engine.DocRoomEngine;
import com.treegrid.collab.document.persistence.SqliteDocStore;
import com.treegrid.collab.document.service.DocService;
import com.treegrid.collab.document.validation.SheetSchemaValidator;
import com.treegrid.collab.websocket.broadcast.DocRoomBroadcaster;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    private DocService docService;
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
        docService = new DocService(store, new DocRoomEngine(), new SheetSchemaValidator(), mapper, broadcasterProvider);
        handler = new DocWebSocketHandler(docService, mapper);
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

        // Operation before INIT_SEED is ignored
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"SET_CELL","sheetId":"sheet-1","nodeId":"1","col":"name","value":"Ignored"}
                """));
        assertThat(store.loadSnapshot("unit-room")).isEmpty();

        // First INIT_SEED wins and broadcasts SYNC_FULL (with expanded & column.hidden stripped) to s2
        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"sheet-1","name":"Sheet 1","columns":[{"key":"name","label":"Item","hidden":true}],"nodes":[{"id":"1","parentId":null,"name":"Root","expanded":true}]}]}}
                """));
        JsonNode syncFromFirst = mapper.readTree(s2.sent.getLast());
        assertThat(syncFromFirst.path("op").asText()).isEqualTo("SYNC_FULL");
        assertThat(syncFromFirst.path("state").path("sheets").get(0).path("nodes").get(0).has("expanded")).isFalse();
        assertThat(syncFromFirst.path("state").path("sheets").get(0).path("columns").get(0).has("hidden")).isFalse();

        // Second INIT_SEED returns authoritative SYNC_FULL back to caller (s2)
        s2.sent.clear();
        handler.handleTextMessage(s2, new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"sheet-1","name":"Overwrite Attempt","nodes":[]}]}}
                """));
        JsonNode syncAuthoritative = mapper.readTree(s2.sent.getLast());
        assertThat(syncAuthoritative.path("op").asText()).isEqualTo("SYNC_FULL");
        assertThat(syncAuthoritative.path("state").path("sheets").get(0).path("name").asText()).isEqualTo("Sheet 1");

        // CURSOR enriches clientId and broadcasts only to other peers
        s1.sent.clear();
        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"CURSOR","sheetId":"sheet-1","nodeId":"1","col":"name"}
                """));
        assertThat(s1.sent).isEmpty();
        JsonNode cursorMsg = mapper.readTree(s2.sent.getLast());
        assertThat(cursorMsg.path("op").asText()).isEqualTo("CURSOR");
        assertThat(cursorMsg.path("clientId").asText()).isEqualTo("s1");

        // Valid SET_CELL persists with ws actor/source and broadcasts to s2; invalid op does not broadcast
        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"SET_CELL","sheetId":"sheet-1","nodeId":"1","col":"name","value":"Updated"}
                """));
        assertThat(mapper.readTree(s2.sent.getLast()).path("value").asText()).isEqualTo("Updated");
        assertThat(store.loadSnapshot("unit-room").orElseThrow()).contains("Updated");
        var history = store.getOpHistory("unit-room", 5, null, "ws");
        assertThat(history).isNotEmpty();
        assertThat(history.getFirst().actor()).isEqualTo("ws:s1");

        s2.sent.clear();
        handler.handleTextMessage(s1, new TextMessage("""
                {"op":"SET_CELL","sheetId":"sheet-1","nodeId":"missing","col":"name","value":"NoOp"}
                """));
        assertThat(s2.sent).isEmpty();

        // Disconnect s1 -> s2 gets PEER_LEFT and PEERS=1
        s2.sent.clear();
        handler.afterConnectionClosed(s1, CloseStatus.NORMAL);
        assertThat(s2.sent.stream().map(this::opOf)).contains("PEER_LEFT", "PEERS");

        // Disconnect last peer s2 -> room state cleaned up
        handler.afterConnectionClosed(s2, CloseStatus.NORMAL);
    }

    @Test
    void extractDocIdFallbacksAndCorruptSnapshotNotOverwritten() throws Exception {
        // Null URI and trailing slash URI fall back to "default"
        FakeWebSocketSession nullUri = new FakeWebSocketSession("u1", null);
        handler.afterConnectionEstablished(nullUri);
        assertThat(mapper.readTree(nullUri.sent.get(0)).path("docId").asText()).isEqualTo("default");
        handler.afterConnectionClosed(nullUri, CloseStatus.NORMAL);

        FakeWebSocketSession trailingSlash = new FakeWebSocketSession("u2", URI.create("ws://localhost:9090/ws/doc/"));
        handler.afterConnectionEstablished(trailingSlash);
        assertThat(mapper.readTree(trailingSlash.sent.get(0)).path("docId").asText()).isEqualTo("default");
        handler.afterConnectionClosed(trailingSlash, CloseStatus.NORMAL);

        // Corrupt JSON snapshot returns INIT with state: null AND refuses INIT_SEED overwrite (EC-24)
        jdbc.update("INSERT INTO documents (id, snapshot_json, updated_at, version) VALUES (?, ?, ?, ?)",
                "corrupt", "{bad-json", 1L, 1L);
        FakeWebSocketSession corruptSession = new FakeWebSocketSession("c1", URI.create("ws://localhost:9090/ws/doc/corrupt"));
        handler.afterConnectionEstablished(corruptSession);
        assertThat(mapper.readTree(corruptSession.sent.get(0)).path("state").isNull()).isTrue();

        handler.handleTextMessage(corruptSession, new TextMessage("""
                {"op":"INIT_SEED","state":{"sheets":[{"id":"s1","name":"Attempt Overwrite","nodes":[]}]}}
                """));
        assertThat(store.loadSnapshot("corrupt")).contains("{bad-json");

        // Closed session and throwing session do not crash broadcasts
        FakeWebSocketSession closedPeer = new FakeWebSocketSession("c2", URI.create("ws://localhost:9090/ws/doc/corrupt"));
        closedPeer.open.set(false);
        handler.afterConnectionEstablished(closedPeer);
        FakeWebSocketSession throwingPeer = new FakeWebSocketSession("c3", URI.create("ws://localhost:9090/ws/doc/corrupt"));
        throwingPeer.throwOnSend = true;
        handler.afterConnectionEstablished(throwingPeer);
        handler.afterConnectionClosed(throwingPeer, CloseStatus.SERVER_ERROR);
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
        private final URI uri;
        private final Map<String, Object> attrs = new ConcurrentHashMap<>();
        final List<String> sent = new CopyOnWriteArrayList<>();
        final AtomicBoolean open = new AtomicBoolean(true);
        volatile boolean throwOnSend = false;

        FakeWebSocketSession(String id, URI uri) {
            this.id = id;
            this.uri = uri;
        }

        @Override public String getId() { return id; }
        @Override public URI getUri() { return uri; }
        @Override public HttpHeaders getHandshakeHeaders() { return new HttpHeaders(); }
        @Override public Map<String, Object> getAttributes() { return attrs; }
        @Override public Principal getPrincipal() { return null; }
        @Override public InetSocketAddress getLocalAddress() { return null; }
        @Override public InetSocketAddress getRemoteAddress() { return null; }
        @Override public String getAcceptedProtocol() { return null; }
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

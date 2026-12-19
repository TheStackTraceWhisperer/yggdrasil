package com.treegrid.collab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

@Component
public class DocWebSocketHandler extends TextWebSocketHandler {
    private static final int SEND_TIME_LIMIT_MS = 5000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 2 * 1024 * 1024;

    private final SqliteDocStore store;
    private final DocRoomEngine engine;
    private final ObjectMapper mapper = new ObjectMapper();

    private final ConcurrentHashMap<String, Map<String, WebSocketSession>> rooms = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ObjectNode> roomStates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> roomLocks = new ConcurrentHashMap<>();

    public DocWebSocketHandler(SqliteDocStore store, DocRoomEngine engine) {
        this.store = store;
        this.engine = engine;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) throws Exception {
        String docId = extractDocId(rawSession);
        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT_BYTES
        );
        rooms.computeIfAbsent(docId, k -> new ConcurrentHashMap<>()).put(rawSession.getId(), safeSession);

        ReentrantLock lock = roomLocks.computeIfAbsent(docId, k -> new ReentrantLock());
        ObjectNode snapshotNode;
        lock.lock();
        try {
            snapshotNode = getOrLoadRoomState(docId).orElse(null);
        } finally {
            lock.unlock();
        }

        ObjectNode initMsg = mapper.createObjectNode();
        initMsg.put("op", "INIT");
        initMsg.put("docId", docId);
        initMsg.put("clientId", rawSession.getId());
        if (snapshotNode != null) {
            initMsg.set("state", snapshotNode.deepCopy());
        } else {
            initMsg.putNull("state");
        }

        sendSafe(safeSession, mapper.writeValueAsString(initMsg));
        broadcastPeerCount(docId);
    }

    @Override
    protected void handleTextMessage(WebSocketSession rawSession, TextMessage message) throws Exception {
        String docId = extractDocId(rawSession);
        String payload = message.getPayload();
        JsonNode json = mapper.readTree(payload);
        String op = json.path("op").asText("");

        if ("CURSOR".equals(op) && json instanceof ObjectNode cursorMsg) {
            cursorMsg.put("clientId", rawSession.getId());
            broadcastToOthers(docId, rawSession.getId(), mapper.writeValueAsString(cursorMsg));
            return;
        }

        ReentrantLock lock = roomLocks.computeIfAbsent(docId, k -> new ReentrantLock());
        lock.lock();
        try {
            Optional<ObjectNode> currentOpt = getOrLoadRoomState(docId);

            if ("INIT_SEED".equals(op) && json.has("state")) {
                if (currentOpt.isEmpty()) {
                    ObjectNode seeded = engine.sanitizeFullState(json.get("state"), mapper);
                    roomStates.put(docId, seeded);
                    store.saveSnapshotAndAppendOp(docId, mapper.writeValueAsString(seeded), payload);

                    ObjectNode syncMsg = mapper.createObjectNode();
                    syncMsg.put("op", "SYNC_FULL");
                    syncMsg.set("state", seeded.deepCopy());
                    broadcastToOthers(docId, rawSession.getId(), mapper.writeValueAsString(syncMsg));
                } else {
                    WebSocketSession caller = getDecoratedSession(docId, rawSession.getId());
                    if (caller != null) {
                        ObjectNode syncMsg = mapper.createObjectNode();
                        syncMsg.put("op", "SYNC_FULL");
                        syncMsg.set("state", currentOpt.get().deepCopy());
                        sendSafe(caller, mapper.writeValueAsString(syncMsg));
                    }
                }
                return;
            }

            if (currentOpt.isPresent()) {
                ObjectNode docRoot = currentOpt.get();
                if (engine.applyOperation(docRoot, json)) {
                    store.saveSnapshotAndAppendOp(docId, mapper.writeValueAsString(docRoot), payload);
                    broadcastToOthers(docId, rawSession.getId(), payload);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession rawSession, CloseStatus status) {
        String docId = extractDocId(rawSession);
        Map<String, WebSocketSession> peers = rooms.get(docId);
        if (peers != null) {
            peers.remove(rawSession.getId());

            ObjectNode leftMsg = mapper.createObjectNode();
            leftMsg.put("op", "PEER_LEFT");
            leftMsg.put("clientId", rawSession.getId());
            try {
                broadcastToOthers(docId, rawSession.getId(), mapper.writeValueAsString(leftMsg));
            } catch (IOException ignored) {
            }

            if (peers.isEmpty()) {
                ReentrantLock lock = roomLocks.get(docId);
                if (lock != null && lock.tryLock()) {
                    try {
                        if (peers.isEmpty()) {
                            rooms.remove(docId);
                            roomStates.remove(docId);
                            roomLocks.remove(docId);
                        }
                    } finally {
                        lock.unlock();
                    }
                }
            } else {
                broadcastPeerCount(docId);
            }
        }
    }

    private Optional<ObjectNode> getOrLoadRoomState(String docId) {
        ObjectNode cached = roomStates.get(docId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<String> fromDb = store.loadSnapshot(docId);
        if (fromDb.isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode parsed = mapper.readTree(fromDb.get());
            if (parsed instanceof ObjectNode obj) {
                roomStates.put(docId, obj);
                return Optional.of(obj);
            }
        } catch (IOException ignored) {
        }
        return Optional.empty();
    }

    private WebSocketSession getDecoratedSession(String docId, String sessionId) {
        Map<String, WebSocketSession> peers = rooms.get(docId);
        return peers != null ? peers.get(sessionId) : null;
    }

    private void broadcastPeerCount(String docId) {
        Map<String, WebSocketSession> peers = rooms.get(docId);
        if (peers == null) {
            return;
        }
        ObjectNode msg = mapper.createObjectNode();
        msg.put("op", "PEERS");
        msg.put("count", peers.size());
        try {
            String text = mapper.writeValueAsString(msg);
            for (WebSocketSession peer : peers.values()) {
                sendSafe(peer, text);
            }
        } catch (IOException ignored) {
        }
    }

    private void broadcastToOthers(String docId, String senderSessionId, String payload) {
        Map<String, WebSocketSession> peers = rooms.get(docId);
        if (peers == null) {
            return;
        }
        for (Map.Entry<String, WebSocketSession> entry : peers.entrySet()) {
            if (!entry.getKey().equals(senderSessionId)) {
                sendSafe(entry.getValue(), payload);
            }
        }
    }

    private void sendSafe(WebSocketSession session, String text) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(new TextMessage(text));
        } catch (IOException ignored) {
        }
    }

    private String extractDocId(WebSocketSession session) {
        URI uri = session.getUri();
        if (uri == null || uri.getPath() == null) {
            return "default";
        }
        String path = uri.getPath();
        int idx = path.lastIndexOf('/');
        return (idx >= 0 && idx < path.length() - 1) ? path.substring(idx + 1) : "default";
    }
}
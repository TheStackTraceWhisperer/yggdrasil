package com.treegrid.collab.websocket.handler;

import com.treegrid.collab.document.service.DocService;
import com.treegrid.collab.error.exception.CorruptDocumentException;
import com.treegrid.collab.error.exception.DocServiceException;
import com.treegrid.collab.websocket.broadcast.DocRoomBroadcaster;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

@Component
public class DocWebSocketHandler extends TextWebSocketHandler implements DocRoomBroadcaster {
    private static final Logger log = LoggerFactory.getLogger(DocWebSocketHandler.class);
    private static final int SEND_TIME_LIMIT_MS = 5000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 2 * 1024 * 1024;

    private final DocService docService;
    private final ObjectMapper mapper;

    private final ConcurrentHashMap<String, Map<String, WebSocketSession>> rooms = new ConcurrentHashMap<>();

    public DocWebSocketHandler(DocService docService, ObjectMapper mapper) {
        this.docService = docService;
        this.mapper = mapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) throws Exception {
        String docId = extractDocId(rawSession);
        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT_BYTES
        );
        rooms.computeIfAbsent(docId, k -> new ConcurrentHashMap<>()).put(rawSession.getId(), safeSession);

        Optional<ObjectNode> snapshotOpt;
        try {
            snapshotOpt = docService.getSnapshotForWsInit(docId);
        } catch (CorruptDocumentException e) {
            log.error("WS INIT failed for corrupt docId={}: {}", docId, e.getMessage());
            snapshotOpt = Optional.empty();
        }

        ObjectNode initMsg = mapper.createObjectNode();
        initMsg.put("op", "INIT");
        initMsg.put("docId", docId);
        initMsg.put("clientId", rawSession.getId());
        if (snapshotOpt.isPresent()) {
            initMsg.set("state", snapshotOpt.get());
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
            broadcastToRoom(docId, rawSession.getId(), mapper.writeValueAsString(cursorMsg));
            return;
        }

        try {
            if ("INIT_SEED".equals(op) && json.has("state")) {
                docService.handleWsInitSeed(docId, rawSession.getId(), json.get("state"), payload);
                return;
            }
            docService.handleWsOperation(docId, rawSession.getId(), json, payload);
        } catch (CorruptDocumentException e) {
            log.error("Refusing WS op={} on corrupt docId={}: {}", op, docId, e.getMessage());
        } catch (DocServiceException e) {
            log.warn("Rejected WS op={} docId={} code={}: {}", op, docId, e.getCode(), e.getMessage());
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
                broadcastToRoom(docId, rawSession.getId(), mapper.writeValueAsString(leftMsg));
            } catch (IOException ignored) {
            }

            if (peers.isEmpty()) {
                rooms.remove(docId, peers);
                docService.evictCachedState(docId);
            } else {
                broadcastPeerCount(docId);
            }
        }
    }

    @Override
    public void broadcastToRoom(String docId, String excludeSessionId, String payloadJson) {
        Map<String, WebSocketSession> peers = rooms.get(docId);
        if (peers == null) {
            return;
        }
        for (Map.Entry<String, WebSocketSession> entry : peers.entrySet()) {
            if (excludeSessionId == null || !entry.getKey().equals(excludeSessionId)) {
                sendSafe(entry.getValue(), payloadJson);
            }
        }
    }

    @Override
    public void sendToSession(String docId, String sessionId, String payloadJson) {
        Map<String, WebSocketSession> peers = rooms.get(docId);
        if (peers == null) {
            return;
        }
        WebSocketSession session = peers.get(sessionId);
        if (session != null) {
            sendSafe(session, payloadJson);
        }
    }

    @Override
    public boolean hasConnectedPeers(String docId) {
        Map<String, WebSocketSession> peers = rooms.get(docId);
        return peers != null && !peers.isEmpty();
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

package com.yggdrasil.websocket.broadcast;

import org.jspecify.annotations.Nullable;

/**
 * Abstraction for broadcasting committed mutations to live WebSocket room subscribers.
 */
public interface DocRoomBroadcaster {
    void broadcastToRoom(String docId, @Nullable String excludeSessionId, String payloadJson);

    void sendToSession(String docId, String sessionId, String payloadJson);

    boolean hasConnectedPeers(String docId);
}

package com.yggdrasil.document.presence;

import com.yggdrasil.document.model.presence.CursorTarget;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.websocket.broadcast.DocRoomBroadcaster;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Best-effort dispatcher for ephemeral synthetic MCP {@code CURSOR} presence frames.
 * Always invoked after releasing document room locks; never touches persistence.
 */
@Component
public class PresenceEmitter {
    private final ObjectProvider<DocRoomBroadcaster> broadcasterProvider;
    private final PresenceFrameFactory frameFactory;

    public PresenceEmitter(
            ObjectProvider<DocRoomBroadcaster> broadcasterProvider,
            PresenceFrameFactory frameFactory
    ) {
        this.broadcasterProvider = broadcasterProvider;
        this.frameFactory = frameFactory;
    }

    public void emitMcpWriteCursor(
            String docId,
            PresenceActor actor,
            String action,
            @Nullable CursorTarget target
    ) {
        emit(docId, actor, action, PresenceFrameFactory.MCP_WRITE_TTL_MS, target);
    }

    public void emitMcpReadCursor(
            String docId,
            PresenceActor actor,
            @Nullable CursorTarget target
    ) {
        emit(docId, actor, PresenceFrameFactory.ACTION_VIEWING, PresenceFrameFactory.MCP_READ_TTL_MS, target);
    }

    private void emit(
            String docId,
            PresenceActor actor,
            String action,
            int ttlMs,
            @Nullable CursorTarget target
    ) {
        if (!actor.isMcp() || target == null) {
            return;
        }
        DocRoomBroadcaster broadcaster = broadcasterProvider.getIfAvailable();
        if (broadcaster == null || !broadcaster.hasConnectedPeers(docId)) {
            return;
        }
        String frameJson = frameFactory.buildMcpCursorFrame(actor, action, ttlMs, target);
        broadcaster.broadcastToRoom(docId, null, frameJson);
    }
}

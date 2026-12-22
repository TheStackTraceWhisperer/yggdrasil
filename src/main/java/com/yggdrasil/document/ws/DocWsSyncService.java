package com.yggdrasil.document.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.model.presence.BroadcastMeta;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.persistence.SqliteDocStore;
import com.yggdrasil.document.presence.PresenceFrameFactory;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.state.DocRoomCoordinator.CachedDoc;
import com.yggdrasil.document.state.DocRoomCoordinator.PendingBroadcast;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Coordinates WebSocket room initialization, seeding, live mutations, and cache eviction.
 */
@Service
public class DocWsSyncService {
    private final DocRoomCoordinator coordinator;
    private final SqliteDocStore store;
    private final DocRoomEngine engine;
    private final ObjectMapper mapper;
    private final PresenceFrameFactory presenceFrames;

    public DocWsSyncService(
            DocRoomCoordinator coordinator,
            SqliteDocStore store,
            DocRoomEngine engine,
            ObjectMapper mapper,
            PresenceFrameFactory presenceFrames
    ) {
        this.coordinator = coordinator;
        this.store = store;
        this.engine = engine;
        this.mapper = mapper;
        this.presenceFrames = presenceFrames;
    }

    public Optional<ObjectNode> getSnapshotForWsInit(String docId) {
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            return coordinator.getOrLoadDoc(docId).map(c -> c.state().deepCopy());
        } finally {
            lock.unlock();
        }
    }

    public void handleWsInitSeed(String docId, String sessionId, JsonNode rawState, String rawPayload) {
        PendingBroadcast pending;
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            Optional<CachedDoc> existing = coordinator.getOrLoadDoc(docId);
            if (existing.isEmpty()) {
                ObjectNode seeded = engine.sanitizeFullState(rawState, mapper);
                String snapshotJson = coordinator.writeJson(seeded);
                coordinator.ensureWithinWsLimit(snapshotJson, docId, "INIT_SEED snapshot");
                long rev = store.saveSnapshotAndAppendOps(
                        docId, snapshotJson, List.of(rawPayload), "ws:" + sessionId, "ws"
                );
                coordinator.cacheDoc(docId, seeded, rev);
                pending = new PendingBroadcast(docId, sessionId, List.of(buildSyncFullJson(seeded)), null, null);
            } else {
                pending = new PendingBroadcast(
                        docId, sessionId, List.of(), sessionId, buildSyncFullJson(existing.get().state())
                );
            }
        } finally {
            lock.unlock();
        }
        coordinator.dispatchBroadcast(pending);
    }

    public void handleWsOperation(String docId, String sessionId, PresenceActor actor, JsonNode msg) {
        PendingBroadcast pending = null;
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            Optional<CachedDoc> currentOpt = coordinator.getOrLoadDoc(docId);
            if (currentOpt.isPresent()) {
                ObjectNode working = currentOpt.get().state().deepCopy();
                if (engine.applyOperation(working, msg)) {
                    ObjectNode authoritativeOp = engine.buildBroadcastPayload(working, msg, mapper);
                    String cleanOpJson = coordinator.writeJson(authoritativeOp);
                    String snapshotJson = coordinator.writeJson(working);
                    coordinator.ensureWithinWsLimit(cleanOpJson, docId, "WS operation payload");
                    coordinator.ensureWithinWsLimit(snapshotJson, docId, "document snapshot");
                    long newRev = store.saveSnapshotAndAppendOps(
                            docId, snapshotJson, List.of(cleanOpJson), actor.auditActor(), "ws"
                    );
                    coordinator.cacheDoc(docId, working, newRev);
                    String excludeSessionId = isAuthoritativeReorderDivergent(msg, authoritativeOp) ? null : sessionId;
                    List<String> broadcastPayloads = presenceFrames.enrichBroadcastPayloads(
                            List.of(cleanOpJson), BroadcastMeta.single(actor)
                    );
                    pending = new PendingBroadcast(docId, excludeSessionId, broadcastPayloads, null, null);
                }
            }
        } finally {
            lock.unlock();
        }
        coordinator.dispatchBroadcast(pending);
    }

    public void evictCachedState(String docId) {
        coordinator.evictCachedState(docId);
    }

    private boolean isAuthoritativeReorderDivergent(JsonNode incoming, ObjectNode authoritative) {
        return "REORDER_COLUMNS".equals(authoritative.path("op").asText(""))
                && !authoritative.path("orderedKeys").equals(incoming.path("orderedKeys"));
    }

    private String buildSyncFullJson(ObjectNode state) {
        ObjectNode syncMsg = mapper.createObjectNode();
        syncMsg.put("op", "SYNC_FULL");
        syncMsg.set("state", state.deepCopy());
        return coordinator.writeJson(syncMsg);
    }
}

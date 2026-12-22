package com.yggdrasil.document.state;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.model.presence.BroadcastMeta;
import com.yggdrasil.document.model.presence.CursorTarget;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.model.result.MutationOutcome;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.persistence.SqliteDocStore;
import com.yggdrasil.document.persistence.SqliteDocStore.DocumentRecord;
import com.yggdrasil.document.presence.PresenceEmitter;
import com.yggdrasil.document.presence.PresenceFrameFactory;
import com.yggdrasil.document.state.error.DocLookupSupport;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.CorruptDocumentException;
import com.yggdrasil.error.exception.DocServiceException;
import com.yggdrasil.websocket.broadcast.DocRoomBroadcaster;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Owns fixed striped room locks, in-memory cached document state, optimistic revision checks,
 * payload-size enforcement, and lock-released WebSocket broadcast dispatch.
 */
@Service
public class DocRoomCoordinator {
    private static final Logger log = LoggerFactory.getLogger(DocRoomCoordinator.class);

    public static final int LOCK_STRIPES = 128;
    public static final int MAX_WS_PAYLOAD_BYTES = 2 * 1024 * 1024;
    public static final int MAX_RESOURCE_BYTES = 1 * 1024 * 1024;

    public record CachedDoc(ObjectNode state, long revision, long updatedAt) {}

    public record PendingBroadcast(
            String docId,
            @Nullable String excludeSessionId,
            List<String> payloads,
            @Nullable String directSessionId,
            @Nullable String directPayload
    ) {}

    @FunctionalInterface
    public interface DocMutator {
        MutationOutcome apply(ObjectNode workingDoc);
    }

    private final SqliteDocStore store;
    private final DocRoomEngine engine;
    private final ObjectMapper mapper;
    private final ObjectProvider<DocRoomBroadcaster> broadcasterProvider;
    private final PresenceFrameFactory presenceFrames;
    private final PresenceEmitter presenceEmitter;
    private final ReentrantLock[] stripedLocks;
    private final ConcurrentHashMap<String, CachedDoc> roomStates = new ConcurrentHashMap<>();

    public DocRoomCoordinator(
            SqliteDocStore store,
            DocRoomEngine engine,
            ObjectMapper mapper,
            ObjectProvider<DocRoomBroadcaster> broadcasterProvider,
            PresenceFrameFactory presenceFrames,
            PresenceEmitter presenceEmitter
    ) {
        this.store = store;
        this.engine = engine;
        this.mapper = mapper;
        this.broadcasterProvider = broadcasterProvider;
        this.presenceFrames = presenceFrames;
        this.presenceEmitter = presenceEmitter;
        this.stripedLocks = new ReentrantLock[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            this.stripedLocks[i] = new ReentrantLock();
        }
    }

    public ReentrantLock lockFor(String docId) {
        return stripedLocks[Math.floorMod(docId.hashCode(), LOCK_STRIPES)];
    }

    public Optional<CachedDoc> getOrLoadDoc(String docId) {
        CachedDoc cached = roomStates.get(docId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<DocumentRecord> fromDb = store.loadDocument(docId);
        if (fromDb.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(parseAndCache(docId, fromDb.get()));
    }

    public CachedDoc getOrLoadDocRequired(String docId) {
        return getOrLoadDoc(docId).orElseThrow(() -> new DocServiceException(
                ErrorCode.DOC_NOT_FOUND,
                "Document '" + docId + "' does not exist.",
                Map.of("docId", docId),
                "Call list_documents to discover existing documents or create_document to create one."
        ));
    }

    public void cacheDoc(String docId, ObjectNode state, long revision) {
        roomStates.put(docId, new CachedDoc(state, revision, Instant.now().toEpochMilli()));
    }

    public void evictCachedState(String docId) {
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            DocRoomBroadcaster b = broadcasterProvider.getIfAvailable();
            if (b == null || !b.hasConnectedPeers(docId)) {
                roomStates.remove(docId);
            }
        } finally {
            lock.unlock();
        }
    }

    public boolean hasConnectedPeers(String docId) {
        DocRoomBroadcaster b = broadcasterProvider.getIfAvailable();
        return b != null && b.hasConnectedPeers(docId);
    }

    public void dispatchBroadcast(@Nullable PendingBroadcast pending) {
        DocRoomBroadcaster b = pending == null ? null : broadcasterProvider.getIfAvailable();
        if (pending == null || b == null) {
            return;
        }
        if (pending.directSessionId() != null && pending.directPayload() != null) {
            b.sendToSession(pending.docId(), pending.directSessionId(), pending.directPayload());
        }
        for (String payload : pending.payloads()) {
            b.broadcastToRoom(pending.docId(), pending.excludeSessionId(), payload);
        }
    }

    public ServiceResult executeSingleMutation(
            String docId,
            String opLabel,
            @Nullable Long expectedRevision,
            PresenceActor actor,
            DocMutator mutator
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        PendingBroadcast pending;
        ServiceResult result;
        @Nullable CursorTarget cursorTarget;
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc current = getOrLoadDocRequired(docId);
            checkExpectedRevision(docId, current.revision(), expectedRevision);
            ObjectNode working = current.state().deepCopy();
            MutationOutcome outcome = mutator.apply(working);
            long newRev = commitPayloads(docId, working, outcome.broadcastPayloads(), actor.auditActor());
            List<String> broadcastPayloads = presenceFrames.enrichBroadcastPayloads(
                    outcome.broadcastPayloads(), BroadcastMeta.single(actor)
            );
            pending = new PendingBroadcast(docId, null, broadcastPayloads, null, null);
            cursorTarget = presenceFrames.extractCursorTarget(opLabel, outcome.resultEntry());
            result = new ServiceResult(docId, newRev, outcome.resultEntry(), outcome.warnings());
        } finally {
            lock.unlock();
        }
        dispatchBroadcast(pending);
        presenceEmitter.emitMcpWriteCursor(docId, actor, opLabel, cursorTarget);
        log.info("op={} docId={} revision={} warnings={} actor={} durationMs={}",
                opLabel, docId, result.revision(), result.warnings().size(), actor.auditActor(), System.currentTimeMillis() - start);
        return result;
    }

    public long commitPayloads(String docId, ObjectNode working, List<String> payloads, String actor) {
        String snapshotJson = writeJson(working);
        ensureWithinWsLimit(snapshotJson, docId, "document snapshot");
        for (String opJson : payloads) {
            ensureWithinWsLimit(opJson, docId, "operation payload");
        }
        long newRev = store.saveSnapshotAndAppendOps(docId, snapshotJson, payloads, actor, "mcp");
        cacheDoc(docId, working, newRev);
        return newRev;
    }

    public void checkExpectedRevision(String docId, long actualRevision, @Nullable Long expectedRevision) {
        DocLookupSupport.checkExpectedRevision(docId, actualRevision, expectedRevision);
    }

    public ObjectNode requireSheet(ObjectNode docRoot, String docId, String sheetId) {
        return DocLookupSupport.requireSheet(engine, docRoot, docId, sheetId);
    }

    public DocServiceException sheetNotFound(String docId, String sheetId, boolean createdInBatch) {
        return DocLookupSupport.sheetNotFound(docId, sheetId, createdInBatch);
    }

    public DocServiceException nodeNotFound(String docId, String sheetId, String nodeId, boolean createdInBatch) {
        return DocLookupSupport.nodeNotFound(docId, sheetId, nodeId, createdInBatch);
    }

    public DocServiceException columnNotFound(String docId, String sheetId, String colKey, boolean createdInBatch) {
        return DocLookupSupport.columnNotFound(docId, sheetId, colKey, createdInBatch);
    }

    public void ensureWithinWsLimit(String json, String docId, String label) {
        DocLookupSupport.ensureWithinLimit(json, docId, label, MAX_WS_PAYLOAD_BYTES);
    }

    public String writeJson(Object obj) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    public String mintUniqueId(ArrayNode container, String entityLabel) {
        return DocLookupSupport.mintUniqueId(engine, container, entityLabel);
    }

    private CachedDoc parseAndCache(String docId, DocumentRecord rec) {
        try {
            JsonNode parsed = mapper.readTree(rec.snapshotJson());
            if (!(parsed instanceof ObjectNode obj)) {
                log.error("Corrupt document snapshot for docId={}: root JSON is not an object", docId);
                throw new CorruptDocumentException(docId, "Document snapshot for '" + docId + "' is not a valid JSON object.", null);
            }
            CachedDoc loaded = new CachedDoc(obj, rec.revision(), rec.updatedAt());
            roomStates.put(docId, loaded);
            return loaded;
        } catch (JsonProcessingException e) {
            log.error("Corrupt document snapshot JSON for docId={}", docId, e);
            throw new CorruptDocumentException(docId, "Document snapshot for '" + docId + "' contains corrupt JSON.", e);
        }
    }
}

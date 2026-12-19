package com.treegrid.collab.document.service;

import com.treegrid.collab.document.engine.DocRoomEngine;
import com.treegrid.collab.document.persistence.SqliteDocStore;
import com.treegrid.collab.document.validation.SheetSchemaValidator;
import com.treegrid.collab.error.code.ErrorCode;
import com.treegrid.collab.error.exception.CorruptDocumentException;
import com.treegrid.collab.error.exception.DocServiceException;
import com.treegrid.collab.websocket.broadcast.DocRoomBroadcaster;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.treegrid.collab.document.validation.SheetSchemaValidator.ValidationWarning;
import com.treegrid.collab.document.persistence.SqliteDocStore.DocumentRecord;
import com.treegrid.collab.document.persistence.SqliteDocStore.OpHistoryRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Single source of truth for room locking, in-memory state caching, optimistic revision tracking,
 * structural/schema guards, SQLite WAL persistence, and live WebSocket broadcast coordination.
 */
@Service
public class DocService {
    private static final Logger log = LoggerFactory.getLogger(DocService.class);

    public static final int LOCK_STRIPES = 128;
    public static final int MAX_WS_PAYLOAD_BYTES = 2 * 1024 * 1024;
    public static final int MAX_RESOURCE_BYTES = 1 * 1024 * 1024;
    public static final int MAX_BATCH_SIZE = 200;
    public static final int MAX_DOCS_LIST_LIMIT = 200;
    public static final int MAX_SHEET_LIST_LIMIT = 1000;
    public static final int MAX_SEARCH_LIMIT = 500;
    public static final int MAX_HISTORY_LIMIT = 200;

    public record ServiceResult(String docId, long revision, Map<String, Object> data, List<ValidationWarning> warnings) {}

    public record BatchOpInput(String tool, Map<String, Object> args) {}

    private record CachedDoc(ObjectNode state, long revision, long updatedAt) {}

    private record PendingBroadcast(String docId, String excludeSessionId, List<String> payloads, String directSessionId, String directPayload) {}

    private record SingleOpOutcome(
            Map<String, Object> resultEntry,
            List<ValidationWarning> warnings,
            List<String> broadcastPayloads
    ) {}

    private final SqliteDocStore store;
    private final DocRoomEngine engine;
    private final SheetSchemaValidator validator;
    private final ObjectMapper mapper;
    private final ObjectProvider<DocRoomBroadcaster> broadcasterProvider;

    private final ReentrantLock[] stripedLocks;
    private final ConcurrentHashMap<String, CachedDoc> roomStates = new ConcurrentHashMap<>();

    public DocService(
            SqliteDocStore store,
            DocRoomEngine engine,
            SheetSchemaValidator validator,
            ObjectMapper mapper,
            ObjectProvider<DocRoomBroadcaster> broadcasterProvider
    ) {
        this.store = store;
        this.engine = engine;
        this.validator = validator;
        this.mapper = mapper;
        this.broadcasterProvider = broadcasterProvider;
        this.stripedLocks = new ReentrantLock[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            this.stripedLocks[i] = new ReentrantLock();
        }
    }

    private ReentrantLock lockFor(String docId) {
        int idx = Math.floorMod(docId.hashCode(), LOCK_STRIPES);
        return stripedLocks[idx];
    }

    private DocRoomBroadcaster broadcaster() {
        return broadcasterProvider.getIfAvailable();
    }

    private CachedDoc getOrLoadDocRequired(String docId) {
        return getOrLoadDoc(docId).orElseThrow(() -> new DocServiceException(
                ErrorCode.DOC_NOT_FOUND,
                "Document '" + docId + "' does not exist.",
                Map.of("docId", docId),
                "Call list_documents to discover existing documents or create_document to create one."
        ));
    }

    private Optional<CachedDoc> getOrLoadDoc(String docId) {
        CachedDoc cached = roomStates.get(docId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<DocumentRecord> fromDb = store.loadDocument(docId);
        if (fromDb.isEmpty()) {
            return Optional.empty();
        }
        DocumentRecord rec = fromDb.get();
        try {
            JsonNode parsed = mapper.readTree(rec.snapshotJson());
            if (!(parsed instanceof ObjectNode obj)) {
                log.error("Corrupt document snapshot for docId={}: root JSON is not an object", docId);
                throw new CorruptDocumentException(docId, "Document snapshot for '" + docId + "' is not a valid JSON object.", null);
            }
            CachedDoc loaded = new CachedDoc(obj, rec.revision(), rec.updatedAt());
            roomStates.put(docId, loaded);
            return Optional.of(loaded);
        } catch (JsonProcessingException e) {
            log.error("Corrupt document snapshot JSON for docId={}", docId, e);
            throw new CorruptDocumentException(docId, "Document snapshot for '" + docId + "' contains corrupt JSON.", e);
        }
    }

    public void evictCachedState(String docId) {
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            DocRoomBroadcaster b = broadcaster();
            if (b == null || !b.hasConnectedPeers(docId)) {
                roomStates.remove(docId);
            }
        } finally {
            lock.unlock();
        }
    }

    // =========================================================================
    // WebSocket Coordination Entry Points
    // =========================================================================

    public Optional<ObjectNode> getSnapshotForWsInit(String docId) {
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            return getOrLoadDoc(docId).map(c -> c.state().deepCopy());
        } finally {
            lock.unlock();
        }
    }

    public void handleWsInitSeed(String docId, String sessionId, JsonNode rawState, String rawPayload) {
        PendingBroadcast pending;
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            Optional<CachedDoc> existing = getOrLoadDoc(docId);
            if (existing.isEmpty()) {
                ObjectNode seeded = engine.sanitizeFullState(rawState, mapper);
                String snapshotJson = writeJson(seeded);
                ensureWithinWsLimit(snapshotJson, docId, "INIT_SEED snapshot");
                long rev = store.saveSnapshotAndAppendOps(
                        docId,
                        snapshotJson,
                        List.of(rawPayload),
                        "ws:" + sessionId,
                        "ws"
                );
                roomStates.put(docId, new CachedDoc(seeded, rev, Instant.now().toEpochMilli()));

                ObjectNode syncMsg = mapper.createObjectNode();
                syncMsg.put("op", "SYNC_FULL");
                syncMsg.set("state", seeded.deepCopy());
                String syncJson = writeJson(syncMsg);
                pending = new PendingBroadcast(docId, sessionId, List.of(syncJson), null, null);
            } else {
                ObjectNode syncMsg = mapper.createObjectNode();
                syncMsg.put("op", "SYNC_FULL");
                syncMsg.set("state", existing.get().state().deepCopy());
                pending = new PendingBroadcast(docId, sessionId, List.of(), sessionId, writeJson(syncMsg));
            }
        } finally {
            lock.unlock();
        }
        dispatchBroadcast(pending);
    }

    public void handleWsOperation(String docId, String sessionId, JsonNode msg, String rawPayload) {
        PendingBroadcast pending = null;
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            Optional<CachedDoc> currentOpt = getOrLoadDoc(docId);
            if (currentOpt.isEmpty()) {
                return;
            }
            CachedDoc current = currentOpt.get();
            ObjectNode working = current.state().deepCopy();
            if (!engine.applyOperation(working, msg)) {
                return;
            }
            ObjectNode cleanOp = engine.sanitizeOperationPayload(msg, mapper);
            String cleanOpJson = writeJson(cleanOp);
            String snapshotJson = writeJson(working);
            ensureWithinWsLimit(cleanOpJson, docId, "WS operation payload");
            ensureWithinWsLimit(snapshotJson, docId, "document snapshot");

            long newRev = store.saveSnapshotAndAppendOps(
                    docId,
                    snapshotJson,
                    List.of(cleanOpJson),
                    "ws:" + sessionId,
                    "ws"
            );
            roomStates.put(docId, new CachedDoc(working, newRev, Instant.now().toEpochMilli()));
            pending = new PendingBroadcast(docId, sessionId, List.of(cleanOpJson), null, null);
        } finally {
            lock.unlock();
        }
        dispatchBroadcast(pending);
    }

    private void dispatchBroadcast(PendingBroadcast pending) {
        if (pending == null) {
            return;
        }
        DocRoomBroadcaster b = broadcaster();
        if (b == null) {
            return;
        }
        if (pending.directSessionId() != null && pending.directPayload() != null) {
            b.sendToSession(pending.docId(), pending.directSessionId(), pending.directPayload());
        }
        for (String payload : pending.payloads()) {
            b.broadcastToRoom(pending.docId(), pending.excludeSessionId(), payload);
        }
    }

    // =========================================================================
    // Read & Query Operations (US-01 .. US-05, US-16)
    // =========================================================================

    public Map<String, Object> listDocuments(int limit, int offset) {
        long start = System.currentTimeMillis();
        if (limit < 1 || limit > MAX_DOCS_LIST_LIMIT) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "limit must be between 1 and " + MAX_DOCS_LIST_LIMIT + ".",
                    Map.of("limit", limit),
                    "Provide a limit between 1 and " + MAX_DOCS_LIST_LIMIT + "."
            );
        }
        if (offset < 0) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "offset must be >= 0.",
                    Map.of("offset", offset),
                    "Provide a non-negative offset."
            );
        }

        int total = store.countDocuments();
        List<DocumentRecord> records = store.listDocuments(limit, offset);
        List<Map<String, Object>> docs = new ArrayList<>();
        for (DocumentRecord rec : records) {
            int sheetCount = 0;
            try {
                JsonNode parsed = mapper.readTree(rec.snapshotJson());
                if (parsed != null && parsed.path("sheets").isArray()) {
                    sheetCount = parsed.path("sheets").size();
                }
            } catch (JsonProcessingException e) {
                log.error("Corrupt document snapshot JSON encountered in listDocuments for docId={}", rec.docId(), e);
                throw new CorruptDocumentException(rec.docId(), "Document snapshot for '" + rec.docId() + "' contains corrupt JSON.", e);
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("docId", rec.docId());
            entry.put("updatedAt", rec.updatedAt());
            entry.put("revision", rec.revision());
            entry.put("sheetCount", sheetCount);
            docs.add(entry);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documents", docs);
        data.put("total", total);
        data.put("limit", limit);
        data.put("offset", offset);
        data.put("hasMore", offset + docs.size() < total);

        log.info("op=list_documents total={} returned={} durationMs={}", total, docs.size(), elapsed(start));
        return data;
    }

    public ServiceResult getDocumentSummary(String docId) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = getOrLoadDocRequired(docId);
            ArrayNode sheets = engine.ensureArray(doc.state(), "sheets");
            List<Map<String, Object>> sheetSummaries = new ArrayList<>();
            for (JsonNode s : sheets) {
                if (s instanceof ObjectNode sheetObj) {
                    ArrayNode nodes = engine.ensureArray(sheetObj, "nodes");
                    Map<String, Object> summary = new LinkedHashMap<>();
                    summary.put("id", sheetObj.path("id").asText(""));
                    summary.put("name", sheetObj.path("name").asText(""));
                    summary.put("nodeCount", nodes.size());
                    summary.put("rootNodeCount", engine.countRootNodes(nodes));
                    summary.put("maxDepth", engine.computeMaxDepth(nodes));
                    summary.put("columns", sheetObj.path("columns").isArray() ? sheetObj.get("columns").deepCopy() : mapper.createArrayNode());
                    summary.put("columnSchemas", sheetObj.path("columnSchemas").isObject() ? sheetObj.get("columnSchemas").deepCopy() : mapper.createObjectNode());
                    sheetSummaries.add(summary);
                }
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("updatedAt", doc.updatedAt());
            data.put("sheetCount", sheetSummaries.size());
            data.put("sheets", sheetSummaries);
            log.info("op=get_document_summary docId={} revision={} sheets={} durationMs={}", docId, doc.revision(), sheetSummaries.size(), elapsed(start));
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    public ServiceResult getSheet(
            String docId,
            String sheetId,
            String format,
            String rootNodeId,
            Integer maxDepth,
            List<String> columns,
            int limit,
            int offset
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        String resolvedFormat = (format == null || format.isBlank()) ? "tree" : format.trim().toLowerCase(Locale.ROOT);
        if (!"tree".equals(resolvedFormat) && !"flat".equals(resolvedFormat)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Unsupported format '" + format + "'. Expected 'tree' or 'flat'.",
                    Map.of("format", format),
                    "Use format='tree' or format='flat'."
            );
        }
        if (maxDepth != null && maxDepth < 0) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "maxDepth must be >= 0.",
                    Map.of("maxDepth", maxDepth),
                    "Pass a non-negative integer for maxDepth or omit it."
            );
        }
        if (limit < 1 || limit > MAX_SHEET_LIST_LIMIT) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "limit must be between 1 and " + MAX_SHEET_LIST_LIMIT + ".",
                    Map.of("limit", limit),
                    "Provide a limit between 1 and " + MAX_SHEET_LIST_LIMIT + "."
            );
        }
        if (offset < 0) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "offset must be >= 0.",
                    Map.of("offset", offset),
                    "Provide a non-negative offset."
            );
        }

        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = getOrLoadDocRequired(docId);
            ObjectNode sheet = requireSheet(doc.state(), docId, sheetId);
            ArrayNode nodes = engine.ensureArray(sheet, "nodes");

            Set<String> projection = buildProjection(columns, "tree".equals(resolvedFormat));
            Map<String, ObjectNode> byId = new LinkedHashMap<>();
            Map<String, List<ObjectNode>> childrenByParent = new HashMap<>();
            for (JsonNode n : nodes) {
                if (n instanceof ObjectNode nodeObj) {
                    String id = nodeObj.path("id").asText("");
                    byId.put(id, nodeObj);
                    String parent = engine.nullableParentId(nodeObj);
                    childrenByParent.computeIfAbsent(parent == null ? "" : parent, k -> new ArrayList<>()).add(nodeObj);
                }
            }

            if (rootNodeId != null && !rootNodeId.isBlank() && !byId.containsKey(rootNodeId)) {
                throw new DocServiceException(
                        ErrorCode.NODE_NOT_FOUND,
                        "rootNodeId '" + rootNodeId + "' not found in sheet '" + sheetId + "'.",
                        Map.of("docId", docId, "sheetId", sheetId, "rootNodeId", rootNodeId),
                        "Provide an existing nodeId or omit rootNodeId."
                );
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("sheetId", sheetId);
            data.put("name", sheet.path("name").asText(""));
            data.put("format", resolvedFormat);
            data.put("columns", sheet.path("columns").deepCopy());
            data.put("columnSchemas", sheet.path("columnSchemas").deepCopy());
            data.put("totalNodes", nodes.size());

            if ("flat".equals(resolvedFormat)) {
                List<ObjectNode> sourceList;
                if (rootNodeId != null && !rootNodeId.isBlank()) {
                    Set<String> subtreeIds = new LinkedHashSet<>(engine.collectDescendants(nodes, rootNodeId));
                    sourceList = new ArrayList<>();
                    for (ObjectNode n : byId.values()) {
                        if (subtreeIds.contains(n.path("id").asText(""))) {
                            sourceList.add(n);
                        }
                    }
                } else {
                    sourceList = new ArrayList<>(byId.values());
                }

                if (maxDepth != null) {
                    Map<String, Integer> depths = engine.computeDepths(nodes);
                    int baseDepth = (rootNodeId != null && !rootNodeId.isBlank()) ? depths.getOrDefault(rootNodeId, 0) : 0;
                    sourceList = sourceList.stream()
                            .filter(n -> depths.getOrDefault(n.path("id").asText(""), 0) - baseDepth <= maxDepth)
                            .toList();
                }

                int total = sourceList.size();
                int from = Math.min(offset, total);
                int to = Math.min(from + limit, total);
                List<ObjectNode> page = new ArrayList<>();
                for (int i = from; i < to; i++) {
                    page.add(projectNode(sourceList.get(i), projection));
                }
                boolean hasMore = to < total;
                data.put("total", total);
                data.put("offset", offset);
                data.put("limit", limit);
                data.put("hasMore", hasMore);
                data.put("truncated", hasMore);
                data.put("nextOffset", hasMore ? to : null);
                data.put("nodes", page);
            } else {
                List<ObjectNode> roots;
                if (rootNodeId != null && !rootNodeId.isBlank()) {
                    roots = List.of(byId.get(rootNodeId));
                } else {
                    roots = new ArrayList<>();
                    for (ObjectNode n : byId.values()) {
                        String p = engine.nullableParentId(n);
                        if (p == null || !byId.containsKey(p)) {
                            roots.add(n);
                        }
                    }
                }

                int[] remaining = new int[]{limit};
                boolean[] truncated = new boolean[]{false};
                List<ObjectNode> tree = new ArrayList<>();
                for (ObjectNode r : roots) {
                    if (remaining[0] <= 0) {
                        truncated[0] = true;
                        break;
                    }
                    tree.add(buildTreeNode(r, childrenByParent, 0, maxDepth, projection, remaining, truncated, new HashSet<>()));
                }
                data.put("total", nodes.size());
                data.put("truncated", truncated[0]);
                data.put("hasMore", truncated[0]);
                data.put("nextOffset", null);
                data.put("nodes", tree);
            }

            log.info("op=get_sheet docId={} sheetId={} format={} revision={} totalNodes={} durationMs={}",
                    docId, sheetId, resolvedFormat, doc.revision(), nodes.size(), elapsed(start));
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    private ObjectNode buildTreeNode(
            ObjectNode source,
            Map<String, List<ObjectNode>> childrenByParent,
            int depth,
            Integer maxDepth,
            Set<String> projection,
            int[] remaining,
            boolean[] truncated,
            Set<String> ancestors
    ) {
        remaining[0]--;
        ObjectNode out = projectNode(source, projection);
        ArrayNode childrenArr = out.putArray("children");
        String id = source.path("id").asText("");
        if (!ancestors.add(id)) {
            return out;
        }
        List<ObjectNode> children = childrenByParent.getOrDefault(id, List.of());
        if (maxDepth != null && depth >= maxDepth) {
            if (!children.isEmpty()) {
                truncated[0] = true;
            }
            ancestors.remove(id);
            return out;
        }
        for (ObjectNode child : children) {
            if (remaining[0] <= 0) {
                truncated[0] = true;
                break;
            }
            childrenArr.add(buildTreeNode(child, childrenByParent, depth + 1, maxDepth, projection, remaining, truncated, ancestors));
        }
        ancestors.remove(id);
        return out;
    }

    public ServiceResult searchNodes(
            String docId,
            String sheetId,
            String query,
            Map<String, String> filters,
            String parentId,
            boolean includeAncestors,
            boolean onlyInvalid,
            int limit
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        if (limit < 1 || limit > MAX_SEARCH_LIMIT) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "limit must be between 1 and " + MAX_SEARCH_LIMIT + ".",
                    Map.of("limit", limit),
                    "Provide a limit between 1 and " + MAX_SEARCH_LIMIT + "."
            );
        }

        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = getOrLoadDocRequired(docId);
            ObjectNode sheet = requireSheet(doc.state(), docId, sheetId);
            ArrayNode nodes = engine.ensureArray(sheet, "nodes");

            Map<String, ObjectNode> byId = new LinkedHashMap<>();
            for (JsonNode n : nodes) {
                if (n instanceof ObjectNode nodeObj) {
                    byId.put(nodeObj.path("id").asText(""), nodeObj);
                }
            }

            Set<String> subtreeFilter = null;
            if (parentId != null && !parentId.isBlank()) {
                if (!byId.containsKey(parentId)) {
                    throw new DocServiceException(
                            ErrorCode.PARENT_NOT_FOUND,
                            "parentId '" + parentId + "' not found in sheet '" + sheetId + "'.",
                            Map.of("docId", docId, "sheetId", sheetId, "parentId", parentId),
                            "Provide an existing nodeId or omit parentId."
                    );
                }
                subtreeFilter = new HashSet<>(engine.collectDescendants(nodes, parentId));
                subtreeFilter.remove(parentId);
            }

            if (filters != null) {
                for (String colKey : filters.keySet()) {
                    if (!engine.hasColumn(sheet, colKey)) {
                        throw new DocServiceException(
                                ErrorCode.COLUMN_NOT_FOUND,
                                "Column '" + colKey + "' does not exist in sheet '" + sheetId + "'.",
                                Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey),
                                "Use a column key defined in the sheet's columns[] metadata."
                        );
                    }
                }
            }

            String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            Set<String> matchedIds = new LinkedHashSet<>();
            Map<String, List<Map<String, String>>> violationsById = new HashMap<>();

            for (ObjectNode nodeObj : byId.values()) {
                String id = nodeObj.path("id").asText("");
                if (subtreeFilter != null && !subtreeFilter.contains(id)) {
                    continue;
                }
                if (!q.isEmpty() && !nodeMatchesQuery(nodeObj, q)) {
                    continue;
                }
                if (filters != null && !filters.isEmpty() && !nodeMatchesFilters(nodeObj, filters)) {
                    continue;
                }
                List<Map<String, String>> violations = validator.validateNodeAllColumns(sheet, nodeObj);
                if (onlyInvalid && violations.isEmpty()) {
                    continue;
                }
                matchedIds.add(id);
                if (!violations.isEmpty()) {
                    violationsById.put(id, violations);
                }
            }

            int totalMatched = matchedIds.size();
            boolean truncated = totalMatched > limit;
            Set<String> selectedMatchIds = new LinkedHashSet<>();
            int count = 0;
            for (String id : matchedIds) {
                if (count >= limit) {
                    break;
                }
                selectedMatchIds.add(id);
                count++;
            }

            Set<String> includedIds = new LinkedHashSet<>(selectedMatchIds);
            if (includeAncestors) {
                Map<String, String> parentMap = engine.buildParentMap(nodes);
                for (String matchId : selectedMatchIds) {
                    String cursor = parentMap.get(matchId);
                    Set<String> guard = new HashSet<>();
                    while (cursor != null && !cursor.isEmpty() && byId.containsKey(cursor) && guard.add(cursor)) {
                        includedIds.add(cursor);
                        cursor = parentMap.get(cursor);
                    }
                }
            }

            List<Map<String, Object>> results = new ArrayList<>();
            for (ObjectNode nodeObj : byId.values()) {
                String id = nodeObj.path("id").asText("");
                if (!includedIds.contains(id)) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("node", nodeObj.deepCopy());
                item.put("matched", selectedMatchIds.contains(id));
                List<Map<String, String>> v = violationsById.get(id);
                if (v != null && !v.isEmpty()) {
                    item.put("violations", v);
                }
                results.add(item);
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("sheetId", sheetId);
            data.put("totalMatched", totalMatched);
            data.put("returnedMatches", selectedMatchIds.size());
            data.put("returnedTotal", results.size());
            data.put("truncated", truncated);
            data.put("results", results);

            log.info("op=search_nodes docId={} sheetId={} matched={} returned={} durationMs={}",
                    docId, sheetId, totalMatched, results.size(), elapsed(start));
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    public ServiceResult getOpHistory(String docId, int limit, Long beforeSeq, String source) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        if (limit < 1 || limit > MAX_HISTORY_LIMIT) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "limit must be between 1 and " + MAX_HISTORY_LIMIT + ".",
                    Map.of("limit", limit),
                    "Provide a limit between 1 and " + MAX_HISTORY_LIMIT + "."
            );
        }
        String normalizedSource = null;
        if (source != null && !source.isBlank()) {
            normalizedSource = source.trim().toLowerCase(Locale.ROOT);
            if (!"ws".equals(normalizedSource) && !"mcp".equals(normalizedSource)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Invalid source filter '" + source + "'. Expected 'ws' or 'mcp'.",
                        Map.of("source", source),
                        "Use source='ws', source='mcp', or omit source."
                );
            }
        }

        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = getOrLoadDocRequired(docId);
            List<OpHistoryRow> rows = store.getOpHistory(docId, limit + 1, beforeSeq, normalizedSource);
            boolean hasMore = rows.size() > limit;
            if (hasMore) {
                rows = rows.subList(0, limit);
            }

            List<Map<String, Object>> operations = new ArrayList<>();
            Long nextBeforeSeq = null;
            for (OpHistoryRow row : rows) {
                JsonNode payloadNode;
                String opName = "UNKNOWN";
                try {
                    payloadNode = mapper.readTree(row.payloadJson());
                    if (payloadNode != null) {
                        opName = payloadNode.path("op").asText("UNKNOWN");
                    }
                } catch (JsonProcessingException e) {
                    payloadNode = mapper.getNodeFactory().textNode(row.payloadJson());
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("seq", row.seq());
                entry.put("ts", row.ts());
                entry.put("op", opName);
                entry.put("actor", row.actor());
                entry.put("source", row.source());
                entry.put("payload", payloadNode);
                operations.add(entry);
                nextBeforeSeq = row.seq();
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("operations", operations);
            data.put("totalReturned", operations.size());
            data.put("hasMore", hasMore);
            data.put("nextBeforeSeq", hasMore ? nextBeforeSeq : null);

            log.info("op=get_op_history docId={} returned={} hasMore={} durationMs={}",
                    docId, operations.size(), hasMore, elapsed(start));
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    public String readDocsResource() {
        Map<String, Object> data = listDocuments(MAX_DOCS_LIST_LIMIT, 0);
        return writeJson(data.get("documents"));
    }

    public String readDocumentResource(String docId) {
        engine.validateDocId(docId);
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = getOrLoadDocRequired(docId);
            ObjectNode out = mapper.createObjectNode();
            out.put("docId", docId);
            out.put("revision", doc.revision());
            out.put("updatedAt", doc.updatedAt());
            out.set("document", doc.state().deepCopy());
            String json = writeJson(out);
            if (utf8Bytes(json) > MAX_RESOURCE_BYTES) {
                ObjectNode notice = mapper.createObjectNode();
                notice.put("docId", docId);
                notice.put("revision", doc.revision());
                notice.put("truncated", true);
                notice.put("reason", "PAYLOAD_TOO_LARGE");
                notice.put("sizeBytes", utf8Bytes(json));
                notice.put("maxBytes", MAX_RESOURCE_BYTES);
                notice.put("message", "Document exceeds the 1 MB resource cap. Call get_document_summary and get_sheet with maxDepth, columns, or limit/offset.");
                return writeJson(notice);
            }
            return json;
        } finally {
            lock.unlock();
        }
    }

    public String readSheetResource(String docId, String sheetId) {
        engine.validateDocId(docId);
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = getOrLoadDocRequired(docId);
            ObjectNode sheet = requireSheet(doc.state(), docId, sheetId);
            ObjectNode out = mapper.createObjectNode();
            out.put("docId", docId);
            out.put("revision", doc.revision());
            out.set("sheet", sheet.deepCopy());
            String json = writeJson(out);
            if (utf8Bytes(json) > MAX_RESOURCE_BYTES) {
                ObjectNode notice = mapper.createObjectNode();
                notice.put("docId", docId);
                notice.put("sheetId", sheetId);
                notice.put("revision", doc.revision());
                notice.put("truncated", true);
                notice.put("reason", "PAYLOAD_TOO_LARGE");
                notice.put("sizeBytes", utf8Bytes(json));
                notice.put("maxBytes", MAX_RESOURCE_BYTES);
                notice.put("message", "Sheet exceeds the 1 MB resource cap. Call get_sheet with maxDepth, columns, or limit/offset.");
                return writeJson(notice);
            }
            return json;
        } finally {
            lock.unlock();
        }
    }

    // =========================================================================
    // Mutating Operations (US-06 .. US-15)
    // =========================================================================

    public ServiceResult createDocument(
            String docId,
            String initialSheetName,
            boolean includeDefaultColumns,
            boolean ifNotExists,
            String actor
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        String sheetName = validateSheetName(
                (initialSheetName == null || initialSheetName.isBlank()) ? "Sheet 1" : initialSheetName
        );

        PendingBroadcast pending = null;
        ServiceResult result;
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            Optional<CachedDoc> existing = getOrLoadDoc(docId);
            if (existing.isPresent()) {
                if (ifNotExists) {
                    CachedDoc ex = existing.get();
                    ArrayNode sheets = engine.ensureArray(ex.state(), "sheets");
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("created", false);
                    data.put("sheetCount", sheets.size());
                    data.put("sheetId", sheets.isEmpty() ? null : sheets.get(0).path("id").asText(null));
                    log.info("op=create_document docId={} created=false ifNotExists=true revision={} durationMs={}",
                            docId, ex.revision(), elapsed(start));
                    return new ServiceResult(docId, ex.revision(), data, List.of());
                }
                throw new DocServiceException(
                        ErrorCode.DOC_ALREADY_EXISTS,
                        "Document '" + docId + "' already exists.",
                        Map.of("docId", docId, "revision", existing.get().revision()),
                        "Pass ifNotExists=true for idempotent creation, or choose a different docId."
                );
            }

            String sheetId = UUID.randomUUID().toString();
            ObjectNode docState = engine.createDefaultDocument(mapper, sheetId, sheetName, includeDefaultColumns);
            String snapshotJson = writeJson(docState);
            ensureWithinWsLimit(snapshotJson, docId, "document snapshot");

            ObjectNode syncMsg = mapper.createObjectNode();
            syncMsg.put("op", "SYNC_FULL");
            syncMsg.set("state", docState.deepCopy());
            String syncJson = writeJson(syncMsg);
            ensureWithinWsLimit(syncJson, docId, "SYNC_FULL payload");

            long rev = store.createDocument(docId, snapshotJson, syncJson, actor, "mcp");
            roomStates.put(docId, new CachedDoc(docState, rev, Instant.now().toEpochMilli()));

            DocRoomBroadcaster b = broadcaster();
            if (b != null && b.hasConnectedPeers(docId)) {
                pending = new PendingBroadcast(docId, null, List.of(syncJson), null, null);
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("created", true);
            data.put("sheetId", sheetId);
            data.put("sheetName", sheetName);
            data.put("includeDefaultColumns", includeDefaultColumns);
            result = new ServiceResult(docId, rev, data, List.of());
        } finally {
            lock.unlock();
        }
        dispatchBroadcast(pending);
        log.info("op=create_document docId={} created=true revision={} actor={} durationMs={}",
                docId, result.revision(), actor, elapsed(start));
        return result;
    }

    public ServiceResult addSheet(String docId, String name, String templateSheetId, Long expectedRevision, String actor) {
        return executeSingleMutation(docId, "add_sheet", expectedRevision, actor,
                doc -> applyAddSheetOp(doc, docId, name, templateSheetId, Set.of()));
    }

    public ServiceResult renameSheet(String docId, String sheetId, String name, Long expectedRevision, String actor) {
        return executeSingleMutation(docId, "rename_sheet", expectedRevision, actor,
                doc -> applyRenameSheetOp(doc, docId, sheetId, name, Set.of()));
    }

    public ServiceResult deleteSheet(String docId, String sheetId, Long expectedRevision, String actor) {
        return executeSingleMutation(docId, "delete_sheet", expectedRevision, actor,
                doc -> applyDeleteSheetOp(doc, docId, sheetId, Set.of()));
    }

    public ServiceResult setCell(
            String docId,
            String sheetId,
            String nodeId,
            String col,
            Object rawValue,
            boolean strictValidation,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "set_cell", expectedRevision, actor,
                doc -> applySetCellOp(doc, docId, sheetId, nodeId, col, rawValue, strictValidation, Set.of(), Set.of(), Set.of()));
    }

    public ServiceResult insertNode(
            String docId,
            String sheetId,
            String name,
            String parentId,
            String afterNodeId,
            Map<String, Object> cells,
            boolean strictValidation,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "insert_node", expectedRevision, actor,
                doc -> applyInsertNodeOp(doc, docId, sheetId, name, parentId, afterNodeId, cells, strictValidation, Set.of(), Set.of(), Set.of()));
    }

    public ServiceResult moveNode(
            String docId,
            String sheetId,
            String nodeId,
            String parentId,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "move_node", expectedRevision, actor,
                doc -> applyMoveNodeOp(doc, docId, sheetId, nodeId, parentId, Set.of(), Set.of()));
    }

    public ServiceResult swapNodes(
            String docId,
            String sheetId,
            String nodeIdA,
            String nodeIdB,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "swap_nodes", expectedRevision, actor,
                doc -> applySwapNodesOp(doc, docId, sheetId, nodeIdA, nodeIdB, Set.of(), Set.of()));
    }

    public ServiceResult deleteNode(
            String docId,
            String sheetId,
            String nodeId,
            boolean cascade,
            String orphanPolicy,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "delete_node", expectedRevision, actor,
                doc -> applyDeleteNodeOp(doc, docId, sheetId, nodeId, cascade, orphanPolicy, Set.of(), Set.of()));
    }

    public ServiceResult addColumn(
            String docId,
            String sheetId,
            String label,
            String width,
            JsonNode rawSchema,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "add_column", expectedRevision, actor,
                doc -> applyAddColumnOp(doc, docId, sheetId, label, width, rawSchema, Set.of()));
    }

    public ServiceResult updateColumn(
            String docId,
            String sheetId,
            String colKey,
            String label,
            String width,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "update_column", expectedRevision, actor,
                doc -> applyUpdateColumnOp(doc, docId, sheetId, colKey, label, width, Set.of(), Set.of()));
    }

    public ServiceResult removeColumn(
            String docId,
            String sheetId,
            String colKey,
            boolean purgeCellData,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "remove_column", expectedRevision, actor,
                doc -> applyRemoveColumnOp(doc, docId, sheetId, colKey, purgeCellData, Set.of(), Set.of()));
    }

    public ServiceResult setColumnSchema(
            String docId,
            String sheetId,
            String colKey,
            JsonNode rawSchema,
            Long expectedRevision,
            String actor
    ) {
        return executeSingleMutation(docId, "set_column_schema", expectedRevision, actor,
                doc -> applySetColumnSchemaOp(doc, docId, sheetId, colKey, rawSchema, Set.of(), Set.of()));
    }

    @FunctionalInterface
    private interface DocMutator {
        SingleOpOutcome apply(ObjectNode workingDoc);
    }

    private ServiceResult executeSingleMutation(
            String docId,
            String opLabel,
            Long expectedRevision,
            String actor,
            DocMutator mutator
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);

        PendingBroadcast pending;
        ServiceResult result;
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc current = getOrLoadDocRequired(docId);
            checkExpectedRevision(docId, current.revision(), expectedRevision);

            ObjectNode working = current.state().deepCopy();
            SingleOpOutcome outcome = mutator.apply(working);

            String snapshotJson = writeJson(working);
            ensureWithinWsLimit(snapshotJson, docId, "document snapshot");
            for (String opJson : outcome.broadcastPayloads()) {
                ensureWithinWsLimit(opJson, docId, "operation payload");
            }

            long newRev = store.saveSnapshotAndAppendOps(docId, snapshotJson, outcome.broadcastPayloads(), actor, "mcp");
            roomStates.put(docId, new CachedDoc(working, newRev, Instant.now().toEpochMilli()));
            pending = new PendingBroadcast(docId, null, outcome.broadcastPayloads(), null, null);
            result = new ServiceResult(docId, newRev, outcome.resultEntry(), outcome.warnings());
        } finally {
            lock.unlock();
        }
        dispatchBroadcast(pending);
        log.info("op={} docId={} revision={} warnings={} actor={} durationMs={}",
                opLabel, docId, result.revision(), result.warnings().size(), actor, elapsed(start));
        return result;
    }

    public ServiceResult batchMutate(
            String docId,
            List<BatchOpInput> operations,
            boolean strictValidation,
            Long expectedRevision,
            String actor
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        if (operations == null || operations.isEmpty()) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "batch_mutate requires a non-empty 'operations' array.",
                    Map.of("docId", docId),
                    "Provide between 1 and " + MAX_BATCH_SIZE + " operations."
            );
        }
        if (operations.size() > MAX_BATCH_SIZE) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Batch size " + operations.size() + " exceeds max allowed " + MAX_BATCH_SIZE + ".",
                    Map.of("docId", docId, "size", operations.size(), "maxBatchSize", MAX_BATCH_SIZE),
                    "Split the request into batches of at most " + MAX_BATCH_SIZE + " operations."
            );
        }
        for (int i = 0; i < operations.size(); i++) {
            BatchOpInput item = operations.get(i);
            if (item == null || item.tool() == null || item.tool().isBlank()) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Operation at index " + i + " is missing 'tool'.",
                        Map.of("index", i),
                        "Provide { \"tool\": \"<name>\", \"args\": { ... } } for each operation."
                );
            }
            if ("batch_mutate".equals(item.tool())) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Nested batch_mutate is not permitted (index " + i + ").",
                        Map.of("index", i),
                        "Flatten nested operations into the top-level operations[] array."
                );
            }
        }

        PendingBroadcast pending;
        ServiceResult result;
        ReentrantLock lock = lockFor(docId);
        lock.lock();
        try {
            CachedDoc current = getOrLoadDocRequired(docId);
            checkExpectedRevision(docId, current.revision(), expectedRevision);

            ObjectNode working = current.state().deepCopy();
            Set<String> newSheetIds = new HashSet<>();
            Set<String> newNodeIds = new HashSet<>();
            Set<String> newColKeys = new HashSet<>();

            List<Map<String, Object>> opResults = new ArrayList<>();
            List<ValidationWarning> allWarnings = new ArrayList<>();
            List<String> allBroadcasts = new ArrayList<>();

            for (int i = 0; i < operations.size(); i++) {
                BatchOpInput item = operations.get(i);
                String tool = item.tool().trim();
                Map<String, Object> args = item.args() == null ? Map.of() : item.args();
                try {
                    SingleOpOutcome outcome = executeBatchItem(
                            working, docId, tool, args, strictValidation,
                            newSheetIds, newNodeIds, newColKeys
                    );
                    Map<String, Object> resEntry = new LinkedHashMap<>();
                    resEntry.put("opIndex", i);
                    resEntry.put("tool", tool);
                    if (outcome.resultEntry().containsKey("sheetId") && "add_sheet".equals(tool)) {
                        String sid = String.valueOf(outcome.resultEntry().get("sheetId"));
                        resEntry.put("createdId", sid);
                        newSheetIds.add(sid);
                    } else if (outcome.resultEntry().containsKey("nodeId") && "insert_node".equals(tool)) {
                        String nid = String.valueOf(outcome.resultEntry().get("nodeId"));
                        resEntry.put("createdId", nid);
                        newNodeIds.add(nid);
                    } else if (outcome.resultEntry().containsKey("colKey") && "add_column".equals(tool)) {
                        String ck = String.valueOf(outcome.resultEntry().get("colKey"));
                        resEntry.put("createdId", ck);
                        newColKeys.add(ck);
                    }
                    opResults.add(resEntry);
                    for (ValidationWarning w : outcome.warnings()) {
                        allWarnings.add(w.withOpIndex(i));
                    }
                    allBroadcasts.addAll(outcome.broadcastPayloads());
                } catch (DocServiceException ex) {
                    Map<String, Object> cause = new LinkedHashMap<>();
                    cause.put("code", ex.getCode().name());
                    cause.put("message", ex.getMessage());
                    cause.put("details", ex.getDetails());
                    cause.put("retryable", ex.isRetryable());
                    if (ex.getSuggestion() != null) {
                        cause.put("suggestion", ex.getSuggestion());
                    }
                    Map<String, Object> details = new LinkedHashMap<>();
                    details.put("docId", docId);
                    details.put("failedIndex", i);
                    details.put("failedTool", tool);
                    details.put("cause", cause);
                    log.warn("op=batch_mutate docId={} failedIndex={} failedTool={} cause={} actor={} durationMs={}",
                            docId, i, tool, ex.getCode(), actor, elapsed(start));
                    throw new DocServiceException(
                            ErrorCode.BATCH_FAILED,
                            "Batch failed at index " + i + " (" + tool + "): " + ex.getMessage() + " All changes were rolled back.",
                            details,
                            ex.isRetryable(),
                            "Fix operation at index " + i + " and retry. Remember intra-batch cross-references to newly created IDs are not supported."
                    );
                }
            }

            String snapshotJson = writeJson(working);
            ensureWithinWsLimit(snapshotJson, docId, "document snapshot");
            for (String opJson : allBroadcasts) {
                ensureWithinWsLimit(opJson, docId, "batch operation payload");
            }

            long newRev = store.saveSnapshotAndAppendOps(docId, snapshotJson, allBroadcasts, actor, "mcp");
            roomStates.put(docId, new CachedDoc(working, newRev, Instant.now().toEpochMilli()));
            pending = new PendingBroadcast(docId, null, allBroadcasts, null, null);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("operationCount", operations.size());
            data.put("results", opResults);
            result = new ServiceResult(docId, newRev, data, allWarnings);
        } finally {
            lock.unlock();
        }
        dispatchBroadcast(pending);
        log.info("op=batch_mutate docId={} ops={} revision={} warnings={} actor={} durationMs={}",
                docId, operations.size(), result.revision(), result.warnings().size(), actor, elapsed(start));
        return result;
    }

    private SingleOpOutcome executeBatchItem(
            ObjectNode working,
            String docId,
            String tool,
            Map<String, Object> args,
            boolean defaultStrict,
            Set<String> newSheetIds,
            Set<String> newNodeIds,
            Set<String> newColKeys
    ) {
        boolean strict = args.containsKey("strictValidation")
                ? asBoolean(args.get("strictValidation"), "strictValidation", defaultStrict)
                : defaultStrict;

        return switch (tool) {
            case "add_sheet" -> applyAddSheetOp(
                    working, docId,
                    reqString(args, "name"),
                    optString(args, "templateSheetId"),
                    newSheetIds
            );
            case "rename_sheet" -> applyRenameSheetOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "name"),
                    newSheetIds
            );
            case "delete_sheet" -> applyDeleteSheetOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    newSheetIds
            );
            case "set_cell" -> applySetCellOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "nodeId"),
                    reqString(args, "col"),
                    args.get("value"),
                    strict,
                    newSheetIds, newNodeIds, newColKeys
            );
            case "insert_node" -> applyInsertNodeOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "name"),
                    optString(args, "parentId"),
                    optString(args, "afterNodeId"),
                    asCellsMap(args.get("cells")),
                    strict,
                    newSheetIds, newNodeIds, newColKeys
            );
            case "move_node" -> applyMoveNodeOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "nodeId"),
                    optString(args, "parentId"),
                    newSheetIds, newNodeIds
            );
            case "swap_nodes" -> applySwapNodesOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "nodeIdA"),
                    reqString(args, "nodeIdB"),
                    newSheetIds, newNodeIds
            );
            case "delete_node" -> applyDeleteNodeOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "nodeId"),
                    asBoolean(args.get("cascade"), "cascade", true),
                    optString(args, "orphanPolicy"),
                    newSheetIds, newNodeIds
            );
            case "add_column" -> applyAddColumnOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "label"),
                    optString(args, "width"),
                    toJsonNode(args.get("schema")),
                    newSheetIds
            );
            case "update_column" -> applyUpdateColumnOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "colKey"),
                    optString(args, "label"),
                    optString(args, "width"),
                    newSheetIds, newColKeys
            );
            case "remove_column" -> applyRemoveColumnOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "colKey"),
                    asBoolean(args.get("purgeCellData"), "purgeCellData", false),
                    newSheetIds, newColKeys
            );
            case "set_column_schema" -> applySetColumnSchemaOp(
                    working, docId,
                    reqString(args, "sheetId"),
                    reqString(args, "colKey"),
                    toJsonNode(args.get("schema")),
                    newSheetIds, newColKeys
            );
            default -> throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Unsupported batch operation tool '" + tool + "'.",
                    Map.of("tool", tool),
                    "Supported tools: add_sheet, rename_sheet, delete_sheet, set_cell, insert_node, move_node, swap_nodes, delete_node, add_column, update_column, remove_column, set_column_schema."
            );
        };
    }

    // =========================================================================
    // Shared Internal Op Execution Helpers (used by single + batch paths)
    // =========================================================================

    private SingleOpOutcome applyAddSheetOp(
            ObjectNode working,
            String docId,
            String name,
            String templateSheetId,
            Set<String> disallowedSheetIds
    ) {
        String cleanName = validateSheetName(name);
        ObjectNode newSheet;
        String newSheetId = mintUniqueSheetId(working);
        if (templateSheetId != null && !templateSheetId.isBlank()) {
            if (disallowedSheetIds.contains(templateSheetId)) {
                throw sheetNotFound(docId, templateSheetId, true);
            }
            ObjectNode template = requireSheet(working, docId, templateSheetId);
            newSheet = engine.createSheetFromTemplate(mapper, newSheetId, cleanName, template);
        } else {
            newSheet = engine.createDefaultSheet(mapper, newSheetId, cleanName, true);
        }

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "ADD_SHEET");
        opMsg.set("sheet", newSheet.deepCopy());
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", newSheetId);
        result.put("name", cleanName);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applyRenameSheetOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String name,
            Set<String> disallowedSheetIds
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        requireSheet(working, docId, sheetId);
        String cleanName = validateSheetName(name);

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "RENAME_SHEET");
        opMsg.put("sheetId", sheetId);
        opMsg.put("name", cleanName);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("name", cleanName);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applyDeleteSheetOp(
            ObjectNode working,
            String docId,
            String sheetId,
            Set<String> disallowedSheetIds
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        requireSheet(working, docId, sheetId);
        ArrayNode sheets = engine.ensureArray(working, "sheets");
        if (sheets.size() <= 1) {
            throw new DocServiceException(
                    ErrorCode.LAST_SHEET_PROTECTED,
                    "Cannot delete the last remaining sheet '" + sheetId + "' in document '" + docId + "'.",
                    Map.of("docId", docId, "sheetId", sheetId),
                    "Add another sheet before deleting this one."
            );
        }
        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "DELETE_SHEET");
        opMsg.put("sheetId", sheetId);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deletedSheetId", sheetId);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applySetCellOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeId,
            String col,
            Object rawValue,
            boolean strictValidation,
            Set<String> disallowedSheetIds,
            Set<String> disallowedNodeIds,
            Set<String> disallowedColKeys
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);

        if (col == null || col.isBlank()) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Column key cannot be empty.");
        }
        if (DocRoomEngine.PROTECTED_CELL_KEYS.contains(col)) {
            throw new DocServiceException(
                    ErrorCode.PROTECTED_COLUMN,
                    "Cannot write protected structural key '" + col + "' via set_cell.",
                    Map.of("docId", docId, "sheetId", sheetId, "col", col),
                    "Use move_node to update parentId; id and expanded cannot be written via set_cell."
            );
        }
        if (disallowedColKeys.contains(col) || !engine.hasColumn(sheet, col)) {
            throw columnNotFound(docId, sheetId, col, disallowedColKeys.contains(col));
        }

        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        if (disallowedNodeIds.contains(nodeId) || engine.findNode(nodes, nodeId).isEmpty()) {
            throw nodeNotFound(docId, sheetId, nodeId, disallowedNodeIds.contains(nodeId));
        }

        String value = validator.normalizeCellValue(rawValue);
        JsonNode schema = sheet.path("columnSchemas").get(col);
        List<ValidationWarning> warnings = new ArrayList<>();
        Optional<String> violation = validator.validateCellValue(value, schema);
        if (violation.isPresent()) {
            if (strictValidation) {
                throw new DocServiceException(
                        ErrorCode.SCHEMA_VALIDATION_FAILED,
                        "Schema validation failed for column '" + col + "': " + violation.get(),
                        Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId, "colKey", col, "value", value, "reason", violation.get()),
                        "Provide a value matching the column schema, or set strictValidation=false."
                );
            }
            warnings.add(new ValidationWarning(sheetId, nodeId, col, value, violation.get()));
        }

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "SET_CELL");
        opMsg.put("sheetId", sheetId);
        opMsg.put("nodeId", nodeId);
        opMsg.put("col", col);
        opMsg.put("value", value);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeId", nodeId);
        result.put("col", col);
        result.put("value", value);
        return new SingleOpOutcome(result, warnings, List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applyInsertNodeOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String name,
            String parentId,
            String afterNodeId,
            Map<String, Object> cells,
            boolean strictValidation,
            Set<String> disallowedSheetIds,
            Set<String> disallowedNodeIds,
            Set<String> disallowedColKeys
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");

        String cleanParentId = (parentId == null || parentId.isEmpty()) ? null : parentId;
        if (cleanParentId != null) {
            if (disallowedNodeIds.contains(cleanParentId) || engine.findNode(nodes, cleanParentId).isEmpty()) {
                throw new DocServiceException(
                        ErrorCode.PARENT_NOT_FOUND,
                        "Parent node '" + cleanParentId + "' not found in sheet '" + sheetId + "'.",
                        Map.of("docId", docId, "sheetId", sheetId, "parentId", cleanParentId),
                        disallowedNodeIds.contains(cleanParentId)
                                ? "Intra-batch references to newly created nodes are not supported; insert parents in an earlier call."
                                : "Pass an existing parentId or null for a root node."
                );
            }
        }

        String cleanAfterId = (afterNodeId == null || afterNodeId.isEmpty()) ? null : afterNodeId;
        if (cleanAfterId != null) {
            if (disallowedNodeIds.contains(cleanAfterId) || engine.findNode(nodes, cleanAfterId).isEmpty()) {
                throw nodeNotFound(docId, sheetId, cleanAfterId, disallowedNodeIds.contains(cleanAfterId));
            }
        }

        String newId = mintUniqueNodeId(nodes);
        ObjectNode newNode = mapper.createObjectNode();
        newNode.put("id", newId);
        if (cleanParentId == null) {
            newNode.putNull("parentId");
        } else {
            newNode.put("parentId", cleanParentId);
        }

        // Initialize all defined columns to ""
        ArrayNode cols = engine.ensureArray(sheet, "columns");
        for (JsonNode c : cols) {
            String key = c.path("key").asText("");
            if (!key.isEmpty()) {
                newNode.put(key, "");
            }
        }
        newNode.put("name", name == null ? "" : name);

        List<ValidationWarning> warnings = new ArrayList<>();
        if (cells != null) {
            for (Map.Entry<String, Object> entry : cells.entrySet()) {
                String colKey = entry.getKey();
                if (DocRoomEngine.PROTECTED_CELL_KEYS.contains(colKey)) {
                    throw new DocServiceException(
                            ErrorCode.PROTECTED_COLUMN,
                            "Cannot set protected structural key '" + colKey + "' in cells.",
                            Map.of("docId", docId, "sheetId", sheetId, "col", colKey),
                            "Use top-level parameters for name and parentId; id and expanded are managed by the server."
                    );
                }
                if (disallowedColKeys.contains(colKey) || !engine.hasColumn(sheet, colKey)) {
                    throw columnNotFound(docId, sheetId, colKey, disallowedColKeys.contains(colKey));
                }
                String normalized = validator.normalizeCellValue(entry.getValue());
                newNode.put(colKey, normalized);
            }
        }

        // Validate all populated columns against columnSchemas
        JsonNode schemas = sheet.get("columnSchemas");
        if (schemas instanceof ObjectNode schemasObj) {
            for (JsonNode c : cols) {
                String colKey = c.path("key").asText("");
                if (colKey.isEmpty()) {
                    continue;
                }
                String val = newNode.path(colKey).asText("");
                Optional<String> violation = validator.validateCellValue(val, schemasObj.get(colKey));
                if (violation.isPresent()) {
                    if (strictValidation) {
                        throw new DocServiceException(
                                ErrorCode.SCHEMA_VALIDATION_FAILED,
                                "Schema validation failed for column '" + colKey + "': " + violation.get(),
                                Map.of("docId", docId, "sheetId", sheetId, "nodeId", newId, "colKey", colKey, "value", val, "reason", violation.get()),
                                "Provide valid cell values matching the column schema, or set strictValidation=false."
                        );
                    }
                    warnings.add(new ValidationWarning(sheetId, newId, colKey, val, violation.get()));
                }
            }
        }

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "INSERT_NODE");
        opMsg.put("sheetId", sheetId);
        opMsg.set("node", newNode.deepCopy());
        if (cleanAfterId == null) {
            opMsg.putNull("afterNodeId");
        } else {
            opMsg.put("afterNodeId", cleanAfterId);
        }
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeId", newId);
        result.put("node", newNode);
        return new SingleOpOutcome(result, warnings, List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applyMoveNodeOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeId,
            String parentId,
            Set<String> disallowedSheetIds,
            Set<String> disallowedNodeIds
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");

        if (disallowedNodeIds.contains(nodeId) || engine.findNode(nodes, nodeId).isEmpty()) {
            throw nodeNotFound(docId, sheetId, nodeId, disallowedNodeIds.contains(nodeId));
        }

        String cleanParentId = (parentId == null || parentId.isEmpty()) ? null : parentId;
        if (cleanParentId != null) {
            if (disallowedNodeIds.contains(cleanParentId) || engine.findNode(nodes, cleanParentId).isEmpty()) {
                throw new DocServiceException(
                        ErrorCode.PARENT_NOT_FOUND,
                        "Target parent node '" + cleanParentId + "' not found in sheet '" + sheetId + "'.",
                        Map.of("docId", docId, "sheetId", sheetId, "parentId", cleanParentId),
                        "Provide an existing parentId or null to move to root."
                );
            }
            if (engine.wouldCreateCycle(nodes, nodeId, cleanParentId)) {
                throw new DocServiceException(
                        ErrorCode.CYCLE_DETECTED,
                        "Cannot move node '" + nodeId + "' under '" + cleanParentId + "' because it would create a cycle.",
                        Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId, "parentId", cleanParentId),
                        "Choose a parentId that is not equal to nodeId or any descendant of nodeId."
                );
            }
        }

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "SET_PARENT");
        opMsg.put("sheetId", sheetId);
        opMsg.put("nodeId", nodeId);
        if (cleanParentId == null) {
            opMsg.putNull("parentId");
        } else {
            opMsg.put("parentId", cleanParentId);
        }
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeId", nodeId);
        result.put("parentId", cleanParentId);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applySwapNodesOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeIdA,
            String nodeIdB,
            Set<String> disallowedSheetIds,
            Set<String> disallowedNodeIds
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        if (nodeIdA.equals(nodeIdB)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Cannot swap node '" + nodeIdA + "' with itself.",
                    Map.of("docId", docId, "sheetId", sheetId, "nodeIdA", nodeIdA, "nodeIdB", nodeIdB),
                    "Provide two distinct node IDs."
            );
        }
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        if (disallowedNodeIds.contains(nodeIdA) || engine.findNode(nodes, nodeIdA).isEmpty()) {
            throw nodeNotFound(docId, sheetId, nodeIdA, disallowedNodeIds.contains(nodeIdA));
        }
        if (disallowedNodeIds.contains(nodeIdB) || engine.findNode(nodes, nodeIdB).isEmpty()) {
            throw nodeNotFound(docId, sheetId, nodeIdB, disallowedNodeIds.contains(nodeIdB));
        }

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "SWAP_NODES");
        opMsg.put("sheetId", sheetId);
        opMsg.put("nodeIdA", nodeIdA);
        opMsg.put("nodeIdB", nodeIdB);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeIdA", nodeIdA);
        result.put("nodeIdB", nodeIdB);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applyDeleteNodeOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeId,
            boolean cascade,
            String orphanPolicy,
            Set<String> disallowedSheetIds,
            Set<String> disallowedNodeIds
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        Optional<ObjectNode> targetOpt = disallowedNodeIds.contains(nodeId)
                ? Optional.empty()
                : engine.findNode(nodes, nodeId);
        if (targetOpt.isEmpty()) {
            throw nodeNotFound(docId, sheetId, nodeId, disallowedNodeIds.contains(nodeId));
        }

        List<String> broadcastPayloads = new ArrayList<>();
        List<String> deletedIds;
        List<String> reparentedIds = new ArrayList<>();

        if (cascade) {
            deletedIds = engine.collectDescendants(nodes, nodeId);
        } else {
            String policy = (orphanPolicy == null || orphanPolicy.isBlank())
                    ? "reject"
                    : orphanPolicy.trim().toLowerCase(Locale.ROOT);
            if (!"reject".equals(policy) && !"reparent".equals(policy)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Invalid orphanPolicy '" + orphanPolicy + "'. Expected 'reject' or 'reparent'.",
                        Map.of("orphanPolicy", orphanPolicy),
                        "Use orphanPolicy='reject' or orphanPolicy='reparent'."
                );
            }
            List<String> directChildren = engine.findDirectChildren(nodes, nodeId);
            if (!directChildren.isEmpty()) {
                if ("reject".equals(policy)) {
                    throw new DocServiceException(
                            ErrorCode.INVALID_ARGUMENT,
                            "Node '" + nodeId + "' has " + directChildren.size() + " child node(s) and cascade=false with orphanPolicy='reject'.",
                            Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId, "childIds", directChildren),
                            "Use cascade=true to delete the subtree, or cascade=false with orphanPolicy='reparent'."
                    );
                }
                String newParent = engine.nullableParentId(targetOpt.get());
                for (String childId : directChildren) {
                    ObjectNode reparentMsg = mapper.createObjectNode();
                    reparentMsg.put("op", "SET_PARENT");
                    reparentMsg.put("sheetId", sheetId);
                    reparentMsg.put("nodeId", childId);
                    if (newParent == null) {
                        reparentMsg.putNull("parentId");
                    } else {
                        reparentMsg.put("parentId", newParent);
                    }
                    engine.applyOperation(working, reparentMsg);
                    broadcastPayloads.add(writeJson(reparentMsg));
                    reparentedIds.add(childId);
                }
            }
            deletedIds = List.of(nodeId);
        }

        ObjectNode delMsg = mapper.createObjectNode();
        delMsg.put("op", "DELETE_NODES");
        delMsg.put("sheetId", sheetId);
        ArrayNode idsArr = delMsg.putArray("nodeIds");
        for (String id : deletedIds) {
            idsArr.add(id);
        }
        engine.applyOperation(working, delMsg);
        broadcastPayloads.add(writeJson(delMsg));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("deletedNodeIds", deletedIds);
        if (!reparentedIds.isEmpty()) {
            result.put("reparentedChildIds", reparentedIds);
        }
        return new SingleOpOutcome(result, List.of(), broadcastPayloads);
    }

    private SingleOpOutcome applyAddColumnOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String label,
            String width,
            JsonNode rawSchema,
            Set<String> disallowedSheetIds
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        String cleanLabel = label == null ? "" : label.trim();
        if (cleanLabel.isEmpty()) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Column label cannot be blank.");
        }
        String cleanWidth = (width == null || width.isBlank()) ? "150px" : width.trim();

        ObjectNode schemaObj;
        if (rawSchema != null && !rawSchema.isNull() && !rawSchema.isMissingNode()) {
            schemaObj = validator.validateAndNormalizeSchema(rawSchema, mapper);
        } else {
            schemaObj = engine.defaultSchema(mapper, "freeform", List.of());
        }

        String colKey = mintUniqueColumnKey(sheet);
        ArrayNode newCols = engine.ensureArray(sheet, "columns").deepCopy();
        ObjectNode colDef = newCols.addObject();
        colDef.put("key", colKey);
        colDef.put("label", cleanLabel);
        colDef.put("width", cleanWidth);

        ObjectNode newSchemas = engine.ensureObject(sheet, "columnSchemas").deepCopy();
        newSchemas.set(colKey, schemaObj);

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "SYNC_COLUMNS");
        opMsg.put("sheetId", sheetId);
        opMsg.set("columns", newCols);
        opMsg.set("columnSchemas", newSchemas);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("colKey", colKey);
        result.put("label", cleanLabel);
        result.put("width", cleanWidth);
        result.put("schema", schemaObj);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applyUpdateColumnOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String colKey,
            String label,
            String width,
            Set<String> disallowedSheetIds,
            Set<String> disallowedColKeys
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        if (disallowedColKeys.contains(colKey) || !engine.hasColumn(sheet, colKey)) {
            throw columnNotFound(docId, sheetId, colKey, disallowedColKeys.contains(colKey));
        }
        if (label == null && width == null) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "update_column requires at least one of 'label' or 'width'.",
                    Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey),
                    "Provide label and/or width to update."
            );
        }
        String cleanLabel = null;
        if (label != null) {
            cleanLabel = label.trim();
            if (cleanLabel.isEmpty()) {
                throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Column label cannot be blank.");
            }
        }
        String cleanWidth = null;
        if (width != null) {
            cleanWidth = width.trim();
            if (cleanWidth.isEmpty()) {
                throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Column width cannot be blank.");
            }
        }

        ArrayNode newCols = engine.ensureArray(sheet, "columns").deepCopy();
        ObjectNode updatedCol = null;
        for (JsonNode c : newCols) {
            if (c instanceof ObjectNode colObj && colKey.equals(colObj.path("key").asText())) {
                if (cleanLabel != null) {
                    colObj.put("label", cleanLabel);
                }
                if (cleanWidth != null) {
                    colObj.put("width", cleanWidth);
                }
                colObj.remove("hidden");
                updatedCol = colObj.deepCopy();
                break;
            }
        }

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "SYNC_COLUMNS");
        opMsg.put("sheetId", sheetId);
        opMsg.set("columns", newCols);
        opMsg.set("columnSchemas", engine.ensureObject(sheet, "columnSchemas").deepCopy());
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("colKey", colKey);
        result.put("column", updatedCol);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applyRemoveColumnOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String colKey,
            boolean purgeCellData,
            Set<String> disallowedSheetIds,
            Set<String> disallowedColKeys
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        if (DocRoomEngine.PRIMARY_COLUMN_KEY.equals(colKey)) {
            throw new DocServiceException(
                    ErrorCode.PROTECTED_COLUMN,
                    "Cannot remove the primary 'name' column.",
                    Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey),
                    "You may rename or resize the 'name' column with update_column, but it cannot be removed."
            );
        }
        if (disallowedColKeys.contains(colKey) || !engine.hasColumn(sheet, colKey)) {
            throw columnNotFound(docId, sheetId, colKey, disallowedColKeys.contains(colKey));
        }

        ArrayNode newCols = mapper.createArrayNode();
        for (JsonNode c : engine.ensureArray(sheet, "columns")) {
            if (c instanceof ObjectNode colObj && !colKey.equals(colObj.path("key").asText())) {
                ObjectNode clean = colObj.deepCopy();
                clean.remove("hidden");
                newCols.add(clean);
            }
        }
        ObjectNode newSchemas = engine.ensureObject(sheet, "columnSchemas").deepCopy();
        newSchemas.remove(colKey);

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "SYNC_COLUMNS");
        opMsg.put("sheetId", sheetId);
        opMsg.set("columns", newCols);
        opMsg.set("columnSchemas", newSchemas);
        engine.applyOperation(working, opMsg);

        if (purgeCellData) {
            for (JsonNode n : engine.ensureArray(sheet, "nodes")) {
                if (n instanceof ObjectNode nodeObj) {
                    nodeObj.remove(colKey);
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("removedColKey", colKey);
        result.put("purgeCellData", purgeCellData);
        return new SingleOpOutcome(result, List.of(), List.of(writeJson(opMsg)));
    }

    private SingleOpOutcome applySetColumnSchemaOp(
            ObjectNode working,
            String docId,
            String sheetId,
            String colKey,
            JsonNode rawSchema,
            Set<String> disallowedSheetIds,
            Set<String> disallowedColKeys
    ) {
        if (disallowedSheetIds.contains(sheetId)) {
            throw sheetNotFound(docId, sheetId, true);
        }
        ObjectNode sheet = requireSheet(working, docId, sheetId);
        if (disallowedColKeys.contains(colKey) || !engine.hasColumn(sheet, colKey)) {
            throw columnNotFound(docId, sheetId, colKey, disallowedColKeys.contains(colKey));
        }
        ObjectNode normalizedSchema = validator.validateAndNormalizeSchema(rawSchema, mapper);

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "SET_SCHEMA");
        opMsg.put("sheetId", sheetId);
        opMsg.put("colKey", colKey);
        opMsg.set("schema", normalizedSchema.deepCopy());
        engine.applyOperation(working, opMsg);

        List<ValidationWarning> warnings = validator.validateSheetColumn(sheetId, sheet, colKey, normalizedSchema);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("colKey", colKey);
        result.put("schema", normalizedSchema);
        return new SingleOpOutcome(result, warnings, List.of(writeJson(opMsg)));
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void checkExpectedRevision(String docId, long actualRevision, Long expectedRevision) {
        if (expectedRevision != null && expectedRevision != actualRevision) {
            throw new DocServiceException(
                    ErrorCode.REVISION_CONFLICT,
                    "Document '" + docId + "' is at revision " + actualRevision + ", expected " + expectedRevision + ".",
                    Map.of("docId", docId, "expectedRevision", expectedRevision, "actualRevision", actualRevision),
                    true,
                    "Re-read the document/sheet to get the latest state and revision, then retry."
            );
        }
    }

    private ObjectNode requireSheet(ObjectNode docRoot, String docId, String sheetId) {
        return engine.findSheet(docRoot, sheetId).orElseThrow(() -> sheetNotFound(docId, sheetId, false));
    }

    private DocServiceException sheetNotFound(String docId, String sheetId, boolean createdInBatch) {
        String hint = createdInBatch
                ? "Intra-batch references to sheets created earlier in the same batch are not supported; split into sequential calls."
                : "Call get_document_summary to list valid sheetIds.";
        return new DocServiceException(
                ErrorCode.SHEET_NOT_FOUND,
                "Sheet '" + sheetId + "' does not exist in document '" + docId + "'.",
                Map.of("docId", docId, "sheetId", sheetId),
                hint
        );
    }

    private DocServiceException nodeNotFound(String docId, String sheetId, String nodeId, boolean createdInBatch) {
        String hint = createdInBatch
                ? "Intra-batch references to nodes created earlier in the same batch are not supported; split into sequential calls."
                : "Use get_sheet or search_nodes to locate valid nodeIds.";
        return new DocServiceException(
                ErrorCode.NODE_NOT_FOUND,
                "Node '" + nodeId + "' not found in sheet '" + sheetId + "'.",
                Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId),
                hint
        );
    }

    private DocServiceException columnNotFound(String docId, String sheetId, String colKey, boolean createdInBatch) {
        String hint = createdInBatch
                ? "Intra-batch references to columns created earlier in the same batch are not supported; add the column in a prior call."
                : "Use get_document_summary to view valid column keys, or call add_column first.";
        return new DocServiceException(
                ErrorCode.COLUMN_NOT_FOUND,
                "Column '" + colKey + "' does not exist in sheet '" + sheetId + "'.",
                Map.of("docId", docId, "sheetId", sheetId, "colKey", colKey),
                hint
        );
    }

    private String validateSheetName(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Sheet name cannot be blank.",
                    Map.of(),
                    "Provide a non-empty sheet name (max " + DocRoomEngine.MAX_SHEET_NAME_LENGTH + " chars)."
            );
        }
        if (trimmed.length() > DocRoomEngine.MAX_SHEET_NAME_LENGTH) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Sheet name exceeds max length of " + DocRoomEngine.MAX_SHEET_NAME_LENGTH + " characters.",
                    Map.of("length", trimmed.length()),
                    "Shorten the sheet name to at most " + DocRoomEngine.MAX_SHEET_NAME_LENGTH + " characters."
            );
        }
        return trimmed;
    }

    private void ensureWithinWsLimit(String json, String docId, String label) {
        int bytes = utf8Bytes(json);
        if (bytes > MAX_WS_PAYLOAD_BYTES) {
            throw new DocServiceException(
                    ErrorCode.PAYLOAD_TOO_LARGE,
                    "Serialized " + label + " (" + bytes + " bytes) exceeds WebSocket limit of " + MAX_WS_PAYLOAD_BYTES + " bytes.",
                    Map.of("docId", docId, "sizeBytes", bytes, "maxBytes", MAX_WS_PAYLOAD_BYTES),
                    "Reduce payload size or split large edits across smaller operations."
            );
        }
    }

    private String mintUniqueSheetId(ObjectNode docRoot) {
        for (int attempt = 0; attempt < 16; attempt++) {
            String candidate = UUID.randomUUID().toString();
            if (engine.findSheet(docRoot, candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to mint unique sheetId");
    }

    private String mintUniqueNodeId(ArrayNode nodes) {
        for (int attempt = 0; attempt < 16; attempt++) {
            String candidate = UUID.randomUUID().toString();
            if (engine.findNode(nodes, candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to mint unique nodeId");
    }

    private String mintUniqueColumnKey(ObjectNode sheet) {
        for (int attempt = 0; attempt < 32; attempt++) {
            String hex = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            String candidate = "col_" + hex;
            if (!engine.hasColumn(sheet, candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to mint unique column key");
    }

    private Set<String> buildProjection(List<String> columns, boolean treeMode) {
        if (columns == null || columns.isEmpty()) {
            return null;
        }
        Set<String> set = new LinkedHashSet<>();
        set.add("id");
        set.add("parentId");
        if (treeMode) {
            set.add("name");
        }
        for (String c : columns) {
            if (c != null && !c.isBlank()) {
                set.add(c.trim());
            }
        }
        return set;
    }

    private ObjectNode projectNode(ObjectNode source, Set<String> projection) {
        if (projection == null) {
            return source.deepCopy();
        }
        ObjectNode out = mapper.createObjectNode();
        for (String key : projection) {
            if (source.has(key)) {
                out.set(key, source.get(key).deepCopy());
            }
        }
        return out;
    }

    private boolean nodeMatchesQuery(ObjectNode nodeObj, String queryLower) {
        var fields = nodeObj.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> e = fields.next();
            String k = e.getKey();
            if ("id".equals(k) || "parentId".equals(k) || "expanded".equals(k)) {
                continue;
            }
            if (e.getValue().asText("").toLowerCase(Locale.ROOT).contains(queryLower)) {
                return true;
            }
        }
        return false;
    }

    private boolean nodeMatchesFilters(ObjectNode nodeObj, Map<String, String> filters) {
        for (Map.Entry<String, String> entry : filters.entrySet()) {
            String expected = entry.getValue() == null ? "" : entry.getValue();
            JsonNode valNode = nodeObj.get(entry.getKey());
            String actual = (valNode == null || valNode.isNull()) ? "" : valNode.asText("");
            if (!expected.equals(actual)) {
                return false;
            }
        }
        return true;
    }

    private String reqString(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (v == null) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Missing required argument '" + key + "'.",
                    Map.of("field", key),
                    "Provide '" + key + "' in args."
            );
        }
        return String.valueOf(v);
    }

    private String optString(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private boolean asBoolean(Object v, String key, boolean defaultVal) {
        if (v == null) {
            return defaultVal;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        throw new DocServiceException(
                ErrorCode.INVALID_ARGUMENT,
                "Argument '" + key + "' must be a boolean.",
                Map.of("field", key),
                "Pass true or false for '" + key + "'."
        );
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asCellsMap(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                out.put(String.valueOf(e.getKey()), e.getValue());
            }
            return out;
        }
        throw new DocServiceException(
                ErrorCode.INVALID_ARGUMENT,
                "Argument 'cells' must be a JSON object map.",
                Map.of("field", "cells"),
                "Provide cells as an object mapping column keys to scalar values."
        );
    }

    private JsonNode toJsonNode(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof JsonNode jn) {
            return jn;
        }
        return mapper.valueToTree(raw);
    }

    private String writeJson(Object obj) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    private int utf8Bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private long elapsed(long startMs) {
        return System.currentTimeMillis() - startMs;
    }
}

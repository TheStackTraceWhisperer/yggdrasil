package com.yggdrasil.document.query;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.persistence.SqliteDocStore;
import com.yggdrasil.document.persistence.SqliteDocStore.DocumentRecord;
import com.yggdrasil.document.persistence.SqliteDocStore.OpHistoryRow;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.state.DocRoomCoordinator.CachedDoc;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.CorruptDocumentException;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Read-only document listing, summary, and operation history queries.
 */
@Service
public class DocQueryService {
    private static final Logger log = LoggerFactory.getLogger(DocQueryService.class);
    public static final int MAX_DOCS_LIST_LIMIT = 200;
    public static final int MAX_HISTORY_LIMIT = 200;

    private final DocRoomCoordinator coordinator;
    private final SqliteDocStore store;
    private final DocRoomEngine engine;
    private final TreeHierarchyAnalyzer hierarchy;
    private final ObjectMapper mapper;

    public DocQueryService(
            DocRoomCoordinator coordinator,
            SqliteDocStore store,
            DocRoomEngine engine,
            TreeHierarchyAnalyzer hierarchy,
            ObjectMapper mapper
    ) {
        this.coordinator = coordinator;
        this.store = store;
        this.engine = engine;
        this.hierarchy = hierarchy;
        this.mapper = mapper;
    }

    public Map<String, Object> listDocuments(int limit, int offset) {
        long start = System.currentTimeMillis();
        validatePagination(limit, offset, MAX_DOCS_LIST_LIMIT);

        int total = store.countDocuments();
        List<DocumentRecord> records = store.listDocuments(limit, offset);
        List<Map<String, Object>> docs = new ArrayList<>();
        for (DocumentRecord rec : records) {
            docs.add(toDocumentEntry(rec));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documents", docs);
        data.put("total", total);
        data.put("limit", limit);
        data.put("offset", offset);
        data.put("hasMore", offset + docs.size() < total);
        log.info("op=list_documents total={} returned={} durationMs={}", total, docs.size(), System.currentTimeMillis() - start);
        return data;
    }

    public ServiceResult getDocumentSummary(String docId) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = coordinator.getOrLoadDocRequired(docId);
            List<Map<String, Object>> summaries = buildSheetSummaries(doc.state());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("updatedAt", doc.updatedAt());
            data.put("sheetCount", summaries.size());
            data.put("sheets", summaries);
            log.info("op=get_document_summary docId={} revision={} sheets={} durationMs={}",
                    docId, doc.revision(), summaries.size(), System.currentTimeMillis() - start);
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    public ServiceResult getOpHistory(String docId, int limit, @Nullable Long beforeSeq, @Nullable String source) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        validatePagination(limit, 0, MAX_HISTORY_LIMIT);
        String normalizedSource = normalizeSourceFilter(source);

        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = coordinator.getOrLoadDocRequired(docId);
            List<OpHistoryRow> rows = store.getOpHistory(docId, limit + 1, beforeSeq, normalizedSource);
            boolean hasMore = rows.size() > limit;
            List<OpHistoryRow> page = hasMore ? rows.subList(0, limit) : rows;
            List<Map<String, Object>> operations = mapHistoryRows(page);
            Long nextBeforeSeq = hasMore && !page.isEmpty() ? page.getLast().seq() : null;

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("operations", operations);
            data.put("totalReturned", operations.size());
            data.put("hasMore", hasMore);
            data.put("nextBeforeSeq", nextBeforeSeq);
            log.info("op=get_op_history docId={} returned={} hasMore={} durationMs={}",
                    docId, operations.size(), hasMore, System.currentTimeMillis() - start);
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    private Map<String, Object> toDocumentEntry(DocumentRecord rec) {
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
        return entry;
    }

    private List<Map<String, Object>> buildSheetSummaries(ObjectNode state) {
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (JsonNode s : engine.ensureArray(state, "sheets")) {
            if (s instanceof ObjectNode sheetObj) {
                ArrayNode nodes = engine.ensureArray(sheetObj, "nodes");
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("id", sheetObj.path("id").asText(""));
                summary.put("name", sheetObj.path("name").asText(""));
                summary.put("nodeCount", nodes.size());
                summary.put("rootNodeCount", hierarchy.countRootNodes(nodes));
                summary.put("maxDepth", hierarchy.computeMaxDepth(nodes));
                summary.put("columns", sheetObj.path("columns").isArray() ? sheetObj.get("columns").deepCopy() : mapper.createArrayNode());
                summary.put("columnSchemas", sheetObj.path("columnSchemas").isObject() ? sheetObj.get("columnSchemas").deepCopy() : mapper.createObjectNode());
                summaries.add(summary);
            }
        }
        return summaries;
    }

    private List<Map<String, Object>> mapHistoryRows(List<OpHistoryRow> rows) {
        List<Map<String, Object>> operations = new ArrayList<>();
        for (OpHistoryRow row : rows) {
            JsonNode payloadNode = parseOpPayload(row.payloadJson());
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("seq", row.seq());
            entry.put("ts", row.ts());
            entry.put("op", payloadNode.path("op").asText("UNKNOWN"));
            entry.put("actor", row.actor());
            entry.put("source", row.source());
            entry.put("payload", payloadNode);
            operations.add(entry);
        }
        return operations;
    }

    private JsonNode parseOpPayload(String raw) {
        try {
            JsonNode parsed = mapper.readTree(raw);
            return parsed == null ? mapper.getNodeFactory().textNode(raw) : parsed;
        } catch (JsonProcessingException e) {
            return mapper.getNodeFactory().textNode(raw);
        }
    }

    private @Nullable String normalizeSourceFilter(@Nullable String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String normalized = source.trim().toLowerCase(Locale.ROOT);
        if (!"ws".equals(normalized) && !"mcp".equals(normalized)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Invalid source filter '" + source + "'. Expected 'ws' or 'mcp'.",
                    Map.of("source", source),
                    "Use source='ws', source='mcp', or omit source."
            );
        }
        return normalized;
    }

    private void validatePagination(int limit, int offset, int maxLimit) {
        if (limit < 1 || limit > maxLimit) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "limit must be between 1 and " + maxLimit + ".",
                    Map.of("limit", limit),
                    "Provide a limit between 1 and " + maxLimit + "."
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
    }
}

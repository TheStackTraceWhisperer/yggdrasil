package com.yggdrasil.document.query.resource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.query.DocQueryService;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.state.DocRoomCoordinator.CachedDoc;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Produces size-capped JSON resource payloads for MCP resource endpoints (US-05, EC-21).
 */
@Service
public class DocResourceReader {
    private final DocRoomCoordinator coordinator;
    private final DocQueryService queryService;
    private final DocRoomEngine engine;
    private final ObjectMapper mapper;

    public DocResourceReader(
            DocRoomCoordinator coordinator,
            DocQueryService queryService,
            DocRoomEngine engine,
            ObjectMapper mapper
    ) {
        this.coordinator = coordinator;
        this.queryService = queryService;
        this.engine = engine;
        this.mapper = mapper;
    }

    public String readDocsResource() {
        Map<String, Object> data = queryService.listDocuments(DocQueryService.MAX_DOCS_LIST_LIMIT, 0);
        Object docs = data.get("documents");
        return coordinator.writeJson(docs == null ? java.util.List.of() : docs);
    }

    public String readDocumentResource(String docId) {
        engine.validateDocId(docId);
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = coordinator.getOrLoadDocRequired(docId);
            ObjectNode out = mapper.createObjectNode();
            out.put("docId", docId);
            out.put("revision", doc.revision());
            out.put("updatedAt", doc.updatedAt());
            out.set("document", doc.state().deepCopy());
            return capResourceJson(out, docId, null, doc.revision(), "Document");
        } finally {
            lock.unlock();
        }
    }

    public String readSheetResource(String docId, String sheetId) {
        engine.validateDocId(docId);
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = coordinator.getOrLoadDocRequired(docId);
            ObjectNode sheet = coordinator.requireSheet(doc.state(), docId, sheetId);
            ObjectNode out = mapper.createObjectNode();
            out.put("docId", docId);
            out.put("revision", doc.revision());
            out.set("sheet", sheet.deepCopy());
            return capResourceJson(out, docId, sheetId, doc.revision(), "Sheet");
        } finally {
            lock.unlock();
        }
    }

    private String capResourceJson(ObjectNode payload, String docId, @Nullable String sheetId, long revision, String label) {
        String json = coordinator.writeJson(payload);
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        if (bytes <= DocRoomCoordinator.MAX_RESOURCE_BYTES) {
            return json;
        }
        ObjectNode notice = mapper.createObjectNode();
        notice.put("docId", docId);
        if (sheetId != null) {
            notice.put("sheetId", sheetId);
        }
        notice.put("revision", revision);
        notice.put("truncated", true);
        notice.put("reason", "PAYLOAD_TOO_LARGE");
        notice.put("sizeBytes", bytes);
        notice.put("maxBytes", DocRoomCoordinator.MAX_RESOURCE_BYTES);
        notice.put("message", label + " exceeds the 1 MB resource cap. Call get_sheet with maxDepth, columns, or limit/offset.");
        return coordinator.writeJson(notice);
    }
}

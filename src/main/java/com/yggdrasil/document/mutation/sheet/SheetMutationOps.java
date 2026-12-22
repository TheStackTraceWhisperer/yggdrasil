package com.yggdrasil.document.mutation.sheet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.model.batch.BatchContext;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.model.result.MutationOutcome;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.persistence.SqliteDocStore;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.state.DocRoomCoordinator.CachedDoc;
import com.yggdrasil.document.state.DocRoomCoordinator.PendingBroadcast;
import com.yggdrasil.document.template.DocTemplateFactory;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Document creation and sheet tab lifecycle mutations (US-06, US-07).
 */
@Service
public class SheetMutationOps {
    private static final Logger log = LoggerFactory.getLogger(SheetMutationOps.class);

    private final DocRoomCoordinator coordinator;
    private final SqliteDocStore store;
    private final DocRoomEngine engine;
    private final DocTemplateFactory templates;
    private final ObjectMapper mapper;

    public SheetMutationOps(
            DocRoomCoordinator coordinator,
            SqliteDocStore store,
            DocRoomEngine engine,
            DocTemplateFactory templates,
            ObjectMapper mapper
    ) {
        this.coordinator = coordinator;
        this.store = store;
        this.engine = engine;
        this.templates = templates;
        this.mapper = mapper;
    }

    public ServiceResult createDocument(
            String docId,
            @Nullable String initialSheetName,
            boolean includeDefaultColumns,
            boolean ifNotExists,
            String actor
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        String sheetName = validateSheetName((initialSheetName == null || initialSheetName.isBlank()) ? "Sheet 1" : initialSheetName);

        PendingBroadcast pending = null;
        ServiceResult result;
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            Optional<CachedDoc> existing = coordinator.getOrLoadDoc(docId);
            if (existing.isPresent()) {
                return handleExistingDocument(docId, existing.get(), ifNotExists);
            }
            String sheetId = UUID.randomUUID().toString();
            ObjectNode docState = templates.createDefaultDocument(mapper, sheetId, sheetName, includeDefaultColumns);
            String snapshotJson = coordinator.writeJson(docState);
            coordinator.ensureWithinWsLimit(snapshotJson, docId, "document snapshot");

            ObjectNode syncMsg = mapper.createObjectNode();
            syncMsg.put("op", "SYNC_FULL");
            syncMsg.set("state", docState.deepCopy());
            String syncJson = coordinator.writeJson(syncMsg);
            coordinator.ensureWithinWsLimit(syncJson, docId, "SYNC_FULL payload");

            long rev = store.createDocument(docId, snapshotJson, syncJson, actor, "mcp");
            coordinator.cacheDoc(docId, docState, rev);
            if (coordinator.hasConnectedPeers(docId)) {
                pending = new PendingBroadcast(docId, null, List.of(syncJson), null, null);
            }
            result = new ServiceResult(docId, rev, createdDocData(sheetId, sheetName, includeDefaultColumns), List.of());
        } finally {
            lock.unlock();
        }
        coordinator.dispatchBroadcast(pending);
        log.info("op=create_document docId={} created=true revision={} actor={} durationMs={}",
                docId, result.revision(), actor, System.currentTimeMillis() - start);
        return result;
    }

    public ServiceResult addSheet(String docId, String name, @Nullable String templateSheetId, @Nullable Long expectedRevision, PresenceActor actor) {
        return coordinator.executeSingleMutation(docId, "add_sheet", expectedRevision, actor,
                doc -> applyAddSheet(doc, docId, name, templateSheetId, BatchContext.empty()));
    }

    public ServiceResult renameSheet(String docId, String sheetId, String name, @Nullable Long expectedRevision, PresenceActor actor) {
        return coordinator.executeSingleMutation(docId, "rename_sheet", expectedRevision, actor,
                doc -> applyRenameSheet(doc, docId, sheetId, name, BatchContext.empty()));
    }

    public ServiceResult deleteSheet(String docId, String sheetId, @Nullable Long expectedRevision, PresenceActor actor) {
        return coordinator.executeSingleMutation(docId, "delete_sheet", expectedRevision, actor,
                doc -> applyDeleteSheet(doc, docId, sheetId, BatchContext.empty()));
    }

    public MutationOutcome applyAddSheet(ObjectNode working, String docId, String name, @Nullable String templateSheetId, BatchContext ctx) {
        String cleanName = validateSheetName(name);
        String newSheetId = mintUniqueSheetId(working);
        ObjectNode newSheet = buildNewSheet(working, docId, newSheetId, cleanName, templateSheetId, ctx);

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "ADD_SHEET");
        opMsg.set("sheet", newSheet.deepCopy());
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", newSheetId);
        result.put("name", cleanName);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyRenameSheet(ObjectNode working, String docId, String sheetId, String name, BatchContext ctx) {
        ensureSheetAllowed(docId, sheetId, ctx);
        coordinator.requireSheet(working, docId, sheetId);
        String cleanName = validateSheetName(name);

        ObjectNode opMsg = mapper.createObjectNode();
        opMsg.put("op", "RENAME_SHEET");
        opMsg.put("sheetId", sheetId);
        opMsg.put("name", cleanName);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("name", cleanName);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyDeleteSheet(ObjectNode working, String docId, String sheetId, BatchContext ctx) {
        ensureSheetAllowed(docId, sheetId, ctx);
        coordinator.requireSheet(working, docId, sheetId);
        if (engine.ensureArray(working, "sheets").size() <= 1) {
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
        return new MutationOutcome(Map.of("deletedSheetId", sheetId), List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    private ServiceResult handleExistingDocument(String docId, CachedDoc existing, boolean ifNotExists) {
        if (!ifNotExists) {
            throw new DocServiceException(
                    ErrorCode.DOC_ALREADY_EXISTS,
                    "Document '" + docId + "' already exists.",
                    Map.of("docId", docId, "revision", existing.revision()),
                    "Pass ifNotExists=true for idempotent creation, or choose a different docId."
            );
        }
        ArrayNode sheets = engine.ensureArray(existing.state(), "sheets");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("created", false);
        data.put("sheetCount", sheets.size());
        data.put("sheetId", sheets.isEmpty() ? null : sheets.get(0).path("id").asText(null));
        return new ServiceResult(docId, existing.revision(), data, List.of());
    }

    private Map<String, Object> createdDocData(String sheetId, String sheetName, boolean includeDefaultColumns) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("created", true);
        data.put("sheetId", sheetId);
        data.put("sheetName", sheetName);
        data.put("includeDefaultColumns", includeDefaultColumns);
        return data;
    }

    private ObjectNode buildNewSheet(
            ObjectNode working,
            String docId,
            String newSheetId,
            String cleanName,
            @Nullable String templateSheetId,
            BatchContext ctx
    ) {
        if (templateSheetId == null || templateSheetId.isBlank()) {
            return templates.createDefaultSheet(mapper, newSheetId, cleanName, true);
        }
        ensureSheetAllowed(docId, templateSheetId, ctx);
        ObjectNode template = coordinator.requireSheet(working, docId, templateSheetId);
        return templates.createSheetFromTemplate(mapper, newSheetId, cleanName, template);
    }

    private void ensureSheetAllowed(String docId, String sheetId, BatchContext ctx) {
        if (ctx.newSheetIds().contains(sheetId)) {
            throw coordinator.sheetNotFound(docId, sheetId, true);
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

    private String validateSheetName(@Nullable String raw) {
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
}

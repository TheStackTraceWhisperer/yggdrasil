package com.yggdrasil.document.mutation.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.model.batch.BatchContext;
import com.yggdrasil.document.model.batch.BatchOpInput;
import com.yggdrasil.document.model.presence.BroadcastMeta;
import com.yggdrasil.document.model.presence.CursorTarget;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.model.result.MutationOutcome;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.mutation.batch.args.BatchArgReader;
import com.yggdrasil.document.mutation.column.ColumnMutationOps;
import com.yggdrasil.document.mutation.node.NodeMutationOps;
import com.yggdrasil.document.mutation.node.RowHeightMutationOps;
import com.yggdrasil.document.mutation.sheet.SheetMutationOps;
import com.yggdrasil.document.presence.PresenceEmitter;
import com.yggdrasil.document.presence.PresenceFrameFactory;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.state.DocRoomCoordinator.CachedDoc;
import com.yggdrasil.document.state.DocRoomCoordinator.PendingBroadcast;
import com.yggdrasil.document.validation.ValidationWarning;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Executes atomic multi-operation batches against a deep copy before a single SQLite commit (US-09, EC-11, EC-26).
 */
@Service
public class BatchMutationService {
    private static final Logger log = LoggerFactory.getLogger(BatchMutationService.class);
    public static final int MAX_BATCH_SIZE = 200;

    private final DocRoomCoordinator coordinator;
    private final DocRoomEngine engine;
    private final SheetMutationOps sheetOps;
    private final NodeMutationOps nodeOps;
    private final RowHeightMutationOps rowHeightOps;
    private final ColumnMutationOps columnOps;
    private final ObjectMapper mapper;
    private final PresenceFrameFactory presenceFrames;
    private final PresenceEmitter presenceEmitter;

    public BatchMutationService(
            DocRoomCoordinator coordinator,
            DocRoomEngine engine,
            SheetMutationOps sheetOps,
            NodeMutationOps nodeOps,
            RowHeightMutationOps rowHeightOps,
            ColumnMutationOps columnOps,
            ObjectMapper mapper,
            PresenceFrameFactory presenceFrames,
            PresenceEmitter presenceEmitter
    ) {
        this.coordinator = coordinator;
        this.engine = engine;
        this.sheetOps = sheetOps;
        this.nodeOps = nodeOps;
        this.rowHeightOps = rowHeightOps;
        this.columnOps = columnOps;
        this.mapper = mapper;
        this.presenceFrames = presenceFrames;
        this.presenceEmitter = presenceEmitter;
    }

    public ServiceResult batchMutate(
            String docId,
            @Nullable List<BatchOpInput> operations,
            boolean strictValidation,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        List<BatchOpInput> validOps = validateBatchShape(docId, operations);

        PendingBroadcast pending;
        ServiceResult result;
        @Nullable CursorTarget lastCursorTarget;
        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            CachedDoc current = coordinator.getOrLoadDocRequired(docId);
            coordinator.checkExpectedRevision(docId, current.revision(), expectedRevision);
            ObjectNode working = current.state().deepCopy();
            BatchRun run = executeAll(working, docId, validOps, strictValidation, actor.auditActor(), start);
            long newRev = coordinator.commitPayloads(docId, working, run.broadcasts(), actor.auditActor());
            String batchId = "b-" + UUID.randomUUID().toString().substring(0, 8);
            List<String> broadcastPayloads = presenceFrames.enrichBroadcastPayloads(
                    run.broadcasts(), BroadcastMeta.batch(actor, batchId, validOps.size())
            );
            pending = new PendingBroadcast(docId, null, broadcastPayloads, null, null);
            lastCursorTarget = run.lastCursorTarget();
            result = new ServiceResult(docId, newRev, Map.of("operationCount", validOps.size(), "results", run.results()), run.warnings());
        } finally {
            lock.unlock();
        }
        coordinator.dispatchBroadcast(pending);
        presenceEmitter.emitMcpWriteCursor(docId, actor, "batch_mutate", lastCursorTarget);
        log.info("op=batch_mutate docId={} ops={} revision={} warnings={} actor={} durationMs={}",
                docId, validOps.size(), result.revision(), result.warnings().size(), actor.auditActor(), System.currentTimeMillis() - start);
        return result;
    }

    private record BatchRun(
            List<Map<String, Object>> results,
            List<ValidationWarning> warnings,
            List<String> broadcasts,
            @Nullable CursorTarget lastCursorTarget
    ) {}

    private BatchRun executeAll(
            ObjectNode working,
            String docId,
            List<BatchOpInput> operations,
            boolean strictValidation,
            String actor,
            long startMs
    ) {
        BatchContext ctx = new BatchContext();
        List<Map<String, Object>> opResults = new ArrayList<>();
        List<ValidationWarning> warnings = new ArrayList<>();
        List<String> broadcasts = new ArrayList<>();
        @Nullable CursorTarget lastCursorTarget = null;

        for (int i = 0; i < operations.size(); i++) {
            BatchOpInput item = operations.get(i);
            String tool = item.tool().trim();
            try {
                MutationOutcome outcome = executeItem(working, docId, tool, item.args(), strictValidation, ctx);
                opResults.add(recordResult(i, tool, outcome, ctx));
                for (ValidationWarning w : outcome.warnings()) {
                    warnings.add(w.withOpIndex(i));
                }
                broadcasts.addAll(outcome.broadcastPayloads());
                @Nullable CursorTarget candidate = presenceFrames.extractCursorTarget(tool, outcome.resultEntry());
                if (candidate != null) {
                    lastCursorTarget = candidate;
                }
            } catch (DocServiceException ex) {
                log.warn("op=batch_mutate docId={} failedIndex={} failedTool={} cause={} actor={} durationMs={}",
                        docId, i, tool, ex.getCode(), actor, System.currentTimeMillis() - startMs);
                throw BatchArgReader.wrapBatchFailure(docId, i, tool, ex);
            }
        }
        return new BatchRun(opResults, warnings, broadcasts, lastCursorTarget);
    }

    private Map<String, Object> recordResult(int index, String tool, MutationOutcome outcome, BatchContext ctx) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("opIndex", index);
        entry.put("tool", tool);
        if ("add_sheet".equals(tool) && outcome.resultEntry().get("sheetId") instanceof String sid) {
            entry.put("createdId", sid);
            ctx.newSheetIds().add(sid);
        } else if ("insert_node".equals(tool) && outcome.resultEntry().get("nodeId") instanceof String nid) {
            entry.put("createdId", nid);
            ctx.newNodeIds().add(nid);
        } else if ("add_column".equals(tool) && outcome.resultEntry().get("colKey") instanceof String ck) {
            entry.put("createdId", ck);
            ctx.newColKeys().add(ck);
        }
        return entry;
    }

    private MutationOutcome executeItem(
            ObjectNode working,
            String docId,
            String tool,
            Map<String, Object> args,
            boolean defaultStrict,
            BatchContext ctx
    ) {
        boolean strict = BatchArgReader.asBoolean(args.get("strictValidation"), "strictValidation", defaultStrict);
        return switch (tool) {
            case "add_sheet" -> sheetOps.applyAddSheet(working, docId, BatchArgReader.reqString(args, "name"), BatchArgReader.optString(args, "templateSheetId"), ctx);
            case "rename_sheet" -> sheetOps.applyRenameSheet(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "name"), ctx);
            case "delete_sheet" -> sheetOps.applyDeleteSheet(working, docId, BatchArgReader.reqString(args, "sheetId"), ctx);
            case "set_cell" -> nodeOps.applySetCell(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "nodeId"), BatchArgReader.reqString(args, "col"), args.get("value"), strict, ctx);
            case "insert_node" -> nodeOps.applyInsertNode(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "name"), BatchArgReader.optString(args, "parentId"), BatchArgReader.optString(args, "afterNodeId"), BatchArgReader.asCellsMap(args.get("cells")), strict, ctx);
            case "move_node" -> nodeOps.applyMoveNode(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "nodeId"), BatchArgReader.optString(args, "parentId"), ctx);
            case "swap_nodes" -> nodeOps.applySwapNodes(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "nodeIdA"), BatchArgReader.reqString(args, "nodeIdB"), ctx);
            case "delete_node" -> nodeOps.applyDeleteNode(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "nodeId"), BatchArgReader.asBoolean(args.get("cascade"), "cascade", true), BatchArgReader.optString(args, "orphanPolicy"), ctx);
            case "add_column" -> columnOps.applyAddColumn(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "label"), BatchArgReader.optString(args, "width"), BatchArgReader.toJsonNode(mapper, args.get("schema")), ctx);
            case "update_column" -> columnOps.applyUpdateColumn(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "colKey"), BatchArgReader.optString(args, "label"), BatchArgReader.optString(args, "width"), ctx);
            case "remove_column" -> columnOps.applyRemoveColumn(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "colKey"), BatchArgReader.asBoolean(args.get("purgeCellData"), "purgeCellData", false), ctx);
            case "set_column_schema" -> columnOps.applySetColumnSchema(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "colKey"), BatchArgReader.toJsonNode(mapper, args.get("schema")), ctx);
            case "reorder_columns" -> columnOps.applyReorderColumns(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqStringList(args, "orderedKeys"), ctx);
            case "set_row_height" -> rowHeightOps.applySetRowHeight(working, docId, BatchArgReader.reqString(args, "sheetId"), BatchArgReader.reqString(args, "nodeId"), BatchArgReader.reqPresentValue(args, "heightPx"), ctx);
            default -> throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Unsupported batch operation tool '" + tool + "'.",
                    Map.of("tool", tool),
                    "Supported tools: add_sheet, rename_sheet, delete_sheet, set_cell, insert_node, move_node, swap_nodes, delete_node, add_column, update_column, remove_column, set_column_schema, reorder_columns, set_row_height."
            );
        };
    }

    private List<BatchOpInput> validateBatchShape(String docId, @Nullable List<BatchOpInput> operations) {
        if (operations == null || operations.isEmpty()) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "batch_mutate requires a non-empty 'operations' array.", Map.of("docId", docId), "Provide between 1 and " + MAX_BATCH_SIZE + " operations.");
        }
        if (operations.size() > MAX_BATCH_SIZE) {
            throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Batch size " + operations.size() + " exceeds max allowed " + MAX_BATCH_SIZE + ".", Map.of("docId", docId, "size", operations.size(), "maxBatchSize", MAX_BATCH_SIZE), "Split into batches of at most " + MAX_BATCH_SIZE + " operations.");
        }
        for (int i = 0; i < operations.size(); i++) {
            BatchOpInput item = operations.get(i);
            if (item == null || item.tool() == null || item.tool().isBlank()) {
                throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Operation at index " + i + " is missing 'tool'.", Map.of("index", i), "Provide { \"tool\": \"<name>\", \"args\": { ... } }.");
            }
            if ("batch_mutate".equals(item.tool())) {
                throw new DocServiceException(ErrorCode.INVALID_ARGUMENT, "Nested batch_mutate is not permitted (index " + i + ").", Map.of("index", i), "Flatten nested operations into the top-level operations[] array.");
            }
        }
        return operations;
    }
}

package com.yggdrasil.document.mutation.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.engine.op.LayoutBounds;
import com.yggdrasil.document.model.batch.BatchContext;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.model.result.MutationOutcome;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.mutation.node.guard.NodeRefValidator;
import com.yggdrasil.document.state.DocRoomCoordinator;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sparse per-row height override mutations ({@code set_row_height}, SPEC-TVM-001).
 */
@Service
public class RowHeightMutationOps {
    private final DocRoomCoordinator coordinator;
    private final DocRoomEngine engine;
    private final ObjectMapper mapper;

    public RowHeightMutationOps(DocRoomCoordinator coordinator, DocRoomEngine engine, ObjectMapper mapper) {
        this.coordinator = coordinator;
        this.engine = engine;
        this.mapper = mapper;
    }

    public ServiceResult setRowHeight(
            String docId,
            String sheetId,
            String nodeId,
            @Nullable Object heightPx,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "set_row_height", expectedRevision, actor,
                doc -> applySetRowHeight(doc, docId, sheetId, nodeId, heightPx, BatchContext.empty()));
    }

    public MutationOutcome applySetRowHeight(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeId,
            @Nullable Object heightPx,
            BatchContext ctx
    ) {
        ObjectNode sheet = NodeRefValidator.requireExistingSheet(coordinator, working, docId, sheetId, ctx);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        NodeRefValidator.ensureNodeExists(coordinator, engine, docId, sheetId, nodes, nodeId, ctx);
        @Nullable Integer cleanHeight = LayoutBounds.validateMcpRowHeight(heightPx);

        ObjectNode opMsg = mapper.createObjectNode()
                .put("op", "SET_ROW_HEIGHT")
                .put("sheetId", sheetId)
                .put("nodeId", nodeId);
        if (cleanHeight == null) {
            opMsg.putNull("heightPx");
        } else {
            opMsg.put("heightPx", cleanHeight);
        }
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeId", nodeId);
        result.put("heightPx", cleanHeight);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }
}

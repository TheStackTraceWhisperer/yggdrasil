package com.yggdrasil.document.mutation.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.document.model.batch.BatchContext;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.model.result.MutationOutcome;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.mutation.node.guard.NodeRefValidator;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.validation.SheetSchemaValidator;
import com.yggdrasil.document.validation.ValidationWarning;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cell and tree-hierarchy mutations (US-08, US-10, US-11, US-12).
 */
@Service
public class NodeMutationOps {
    private final DocRoomCoordinator coordinator;
    private final DocRoomEngine engine;
    private final TreeHierarchyAnalyzer hierarchy;
    private final SheetSchemaValidator validator;
    private final ObjectMapper mapper;

    public NodeMutationOps(
            DocRoomCoordinator coordinator,
            DocRoomEngine engine,
            TreeHierarchyAnalyzer hierarchy,
            SheetSchemaValidator validator,
            ObjectMapper mapper
    ) {
        this.coordinator = coordinator;
        this.engine = engine;
        this.hierarchy = hierarchy;
        this.validator = validator;
        this.mapper = mapper;
    }

    public ServiceResult setCell(
            String docId,
            String sheetId,
            String nodeId,
            String col,
            @Nullable Object rawValue,
            boolean strictValidation,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "set_cell", expectedRevision, actor,
                doc -> applySetCell(doc, docId, sheetId, nodeId, col, rawValue, strictValidation, BatchContext.empty()));
    }

    public ServiceResult insertNode(
            String docId,
            String sheetId,
            String name,
            @Nullable String parentId,
            @Nullable String afterNodeId,
            @Nullable Map<String, @Nullable Object> cells,
            boolean strictValidation,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "insert_node", expectedRevision, actor,
                doc -> applyInsertNode(doc, docId, sheetId, name, parentId, afterNodeId, cells, strictValidation, BatchContext.empty()));
    }

    public ServiceResult moveNode(
            String docId,
            String sheetId,
            String nodeId,
            @Nullable String parentId,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "move_node", expectedRevision, actor,
                doc -> applyMoveNode(doc, docId, sheetId, nodeId, parentId, BatchContext.empty()));
    }

    public ServiceResult swapNodes(
            String docId,
            String sheetId,
            String nodeIdA,
            String nodeIdB,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "swap_nodes", expectedRevision, actor,
                doc -> applySwapNodes(doc, docId, sheetId, nodeIdA, nodeIdB, BatchContext.empty()));
    }

    public ServiceResult deleteNode(
            String docId,
            String sheetId,
            String nodeId,
            boolean cascade,
            @Nullable String orphanPolicy,
            @Nullable Long expectedRevision,
            PresenceActor actor
    ) {
        return coordinator.executeSingleMutation(docId, "delete_node", expectedRevision, actor,
                doc -> applyDeleteNode(doc, docId, sheetId, nodeId, cascade, orphanPolicy, BatchContext.empty()));
    }

    public MutationOutcome applySetCell(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeId,
            String col,
            @Nullable Object rawValue,
            boolean strictValidation,
            BatchContext ctx
    ) {
        ObjectNode sheet = NodeRefValidator.requireExistingSheet(coordinator, working, docId, sheetId, ctx);
        NodeRefValidator.validateCellColumn(coordinator, engine, docId, sheetId, sheet, col, ctx);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        NodeRefValidator.ensureNodeExists(coordinator, engine, docId, sheetId, nodes, nodeId, ctx);

        String value = validator.normalizeCellValue(rawValue);
        List<ValidationWarning> warnings = new ArrayList<>();
        NodeRefValidator.checkCellSchema(validator, docId, sheetId, nodeId, col, value, sheet.path("columnSchemas").get(col), strictValidation, warnings);

        ObjectNode opMsg = mapper.createObjectNode()
                .put("op", "SET_CELL")
                .put("sheetId", sheetId)
                .put("nodeId", nodeId)
                .put("col", col)
                .put("value", value);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeId", nodeId);
        result.put("col", col);
        result.put("value", value);
        return new MutationOutcome(result, warnings, List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyInsertNode(
            ObjectNode working,
            String docId,
            String sheetId,
            @Nullable String name,
            @Nullable String parentId,
            @Nullable String afterNodeId,
            @Nullable Map<String, @Nullable Object> cells,
            boolean strictValidation,
            BatchContext ctx
    ) {
        ObjectNode sheet = NodeRefValidator.requireExistingSheet(coordinator, working, docId, sheetId, ctx);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        String cleanParentId = NodeRefValidator.validateParentRef(engine, docId, sheetId, nodes, parentId, ctx);
        String cleanAfterId = validateAfterRef(docId, sheetId, nodes, afterNodeId, ctx);

        String newId = coordinator.mintUniqueId(nodes, "nodeId");
        ObjectNode newNode = buildNewNode(sheet, newId, name, cleanParentId, docId, sheetId, cells, ctx);
        List<ValidationWarning> warnings = validateNewNodeCells(docId, sheetId, sheet, newNode, newId, strictValidation);

        ObjectNode opMsg = mapper.createObjectNode().put("op", "INSERT_NODE").put("sheetId", sheetId);
        opMsg.set("node", newNode.deepCopy());
        NodeRefValidator.putNullableString(opMsg, "afterNodeId", cleanAfterId);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeId", newId);
        result.put("node", newNode);
        return new MutationOutcome(result, warnings, List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyMoveNode(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeId,
            @Nullable String parentId,
            BatchContext ctx
    ) {
        ObjectNode sheet = NodeRefValidator.requireExistingSheet(coordinator, working, docId, sheetId, ctx);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        NodeRefValidator.ensureNodeExists(coordinator, engine, docId, sheetId, nodes, nodeId, ctx);
        String cleanParentId = NodeRefValidator.validateParentRef(engine, docId, sheetId, nodes, parentId, ctx);
        if (cleanParentId != null && hierarchy.wouldCreateCycle(nodes, nodeId, cleanParentId)) {
            throw new DocServiceException(
                    ErrorCode.CYCLE_DETECTED,
                    "Cannot move node '" + nodeId + "' under '" + cleanParentId + "' because it would create a cycle.",
                    Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId, "parentId", cleanParentId),
                    "Choose a parentId that is not equal to nodeId or any descendant of nodeId."
            );
        }

        ObjectNode opMsg = mapper.createObjectNode().put("op", "SET_PARENT").put("sheetId", sheetId).put("nodeId", nodeId);
        NodeRefValidator.putNullableString(opMsg, "parentId", cleanParentId);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeId", nodeId);
        result.put("parentId", cleanParentId);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applySwapNodes(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeIdA,
            String nodeIdB,
            BatchContext ctx
    ) {
        ObjectNode sheet = NodeRefValidator.requireExistingSheet(coordinator, working, docId, sheetId, ctx);
        if (nodeIdA.equals(nodeIdB)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Cannot swap node '" + nodeIdA + "' with itself.",
                    Map.of("docId", docId, "sheetId", sheetId, "nodeIdA", nodeIdA, "nodeIdB", nodeIdB),
                    "Provide two distinct node IDs."
            );
        }
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        NodeRefValidator.ensureNodeExists(coordinator, engine, docId, sheetId, nodes, nodeIdA, ctx);
        NodeRefValidator.ensureNodeExists(coordinator, engine, docId, sheetId, nodes, nodeIdB, ctx);

        ObjectNode opMsg = mapper.createObjectNode()
                .put("op", "SWAP_NODES")
                .put("sheetId", sheetId)
                .put("nodeIdA", nodeIdA)
                .put("nodeIdB", nodeIdB);
        engine.applyOperation(working, opMsg);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("nodeIdA", nodeIdA);
        result.put("nodeIdB", nodeIdB);
        return new MutationOutcome(result, List.of(), List.of(coordinator.writeJson(opMsg)));
    }

    public MutationOutcome applyDeleteNode(
            ObjectNode working,
            String docId,
            String sheetId,
            String nodeId,
            boolean cascade,
            @Nullable String orphanPolicy,
            BatchContext ctx
    ) {
        ObjectNode sheet = NodeRefValidator.requireExistingSheet(coordinator, working, docId, sheetId, ctx);
        ArrayNode nodes = engine.ensureArray(sheet, "nodes");
        ObjectNode target = ctx.newNodeIds().contains(nodeId)
                ? null
                : engine.findNode(nodes, nodeId).orElse(null);
        if (target == null) {
            throw coordinator.nodeNotFound(docId, sheetId, nodeId, ctx.newNodeIds().contains(nodeId));
        }

        List<String> broadcasts = new ArrayList<>();
        List<String> reparentedIds = new ArrayList<>();
        List<String> deletedIds = cascade
                ? hierarchy.collectDescendants(nodes, nodeId)
                : handleNonCascadeDelete(working, docId, sheetId, nodes, target, nodeId, orphanPolicy, broadcasts, reparentedIds);

        ObjectNode delMsg = mapper.createObjectNode().put("op", "DELETE_NODES").put("sheetId", sheetId);
        ArrayNode idsArr = delMsg.putArray("nodeIds");
        deletedIds.forEach(idsArr::add);
        engine.applyOperation(working, delMsg);
        broadcasts.add(coordinator.writeJson(delMsg));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sheetId", sheetId);
        result.put("deletedNodeIds", deletedIds);
        if (!reparentedIds.isEmpty()) {
            result.put("reparentedChildIds", reparentedIds);
        }
        return new MutationOutcome(result, List.of(), broadcasts);
    }

    private List<String> handleNonCascadeDelete(
            ObjectNode working,
            String docId,
            String sheetId,
            ArrayNode nodes,
            ObjectNode target,
            String nodeId,
            @Nullable String orphanPolicy,
            List<String> broadcasts,
            List<String> reparentedIds
    ) {
        String policy = (orphanPolicy == null || orphanPolicy.isBlank()) ? "reject" : orphanPolicy.trim().toLowerCase(Locale.ROOT);
        if (!"reject".equals(policy) && !"reparent".equals(policy)) {
            throw new DocServiceException(
                    ErrorCode.INVALID_ARGUMENT,
                    "Invalid orphanPolicy '" + orphanPolicy + "'. Expected 'reject' or 'reparent'.",
                    Map.of("orphanPolicy", orphanPolicy == null ? "" : orphanPolicy),
                    "Use orphanPolicy='reject' or orphanPolicy='reparent'."
            );
        }
        List<String> children = hierarchy.findDirectChildren(nodes, nodeId);
        if (!children.isEmpty()) {
            if ("reject".equals(policy)) {
                throw new DocServiceException(
                        ErrorCode.INVALID_ARGUMENT,
                        "Node '" + nodeId + "' has " + children.size() + " child node(s) and cascade=false with orphanPolicy='reject'.",
                        Map.of("docId", docId, "sheetId", sheetId, "nodeId", nodeId, "childIds", children),
                        "Use cascade=true to delete the subtree, or cascade=false with orphanPolicy='reparent'."
                );
            }
            String newParent = hierarchy.nullableParentId(target);
            for (String childId : children) {
                ObjectNode reparentMsg = mapper.createObjectNode().put("op", "SET_PARENT").put("sheetId", sheetId).put("nodeId", childId);
                NodeRefValidator.putNullableString(reparentMsg, "parentId", newParent);
                engine.applyOperation(working, reparentMsg);
                broadcasts.add(coordinator.writeJson(reparentMsg));
                reparentedIds.add(childId);
            }
        }
        return List.of(nodeId);
    }

    private ObjectNode buildNewNode(
            ObjectNode sheet,
            String newId,
            @Nullable String name,
            @Nullable String cleanParentId,
            String docId,
            String sheetId,
            @Nullable Map<String, @Nullable Object> cells,
            BatchContext ctx
    ) {
        ObjectNode newNode = mapper.createObjectNode().put("id", newId);
        NodeRefValidator.putNullableString(newNode, "parentId", cleanParentId);
        for (JsonNode c : engine.ensureArray(sheet, "columns")) {
            String key = c.path("key").asText("");
            if (!key.isEmpty()) {
                newNode.put(key, "");
            }
        }
        newNode.put("name", name == null ? "" : name);
        applyInitialCells(newNode, docId, sheetId, sheet, cells, ctx);
        return newNode;
    }

    private void applyInitialCells(
            ObjectNode newNode,
            String docId,
            String sheetId,
            ObjectNode sheet,
            @Nullable Map<String, @Nullable Object> cells,
            BatchContext ctx
    ) {
        if (cells == null) {
            return;
        }
        for (Map.Entry<String, @Nullable Object> entry : cells.entrySet()) {
            NodeRefValidator.validateCellColumn(coordinator, engine, docId, sheetId, sheet, entry.getKey(), ctx);
            newNode.put(entry.getKey(), validator.normalizeCellValue(entry.getValue()));
        }
    }

    private List<ValidationWarning> validateNewNodeCells(
            String docId,
            String sheetId,
            ObjectNode sheet,
            ObjectNode newNode,
            String newId,
            boolean strictValidation
    ) {
        List<ValidationWarning> warnings = new ArrayList<>();
        if (!(sheet.get("columnSchemas") instanceof ObjectNode schemasObj)) {
            return warnings;
        }
        for (JsonNode c : engine.ensureArray(sheet, "columns")) {
            String colKey = c.path("key").asText("");
            if (!colKey.isEmpty()) {
                NodeRefValidator.checkCellSchema(validator, docId, sheetId, newId, colKey, newNode.path(colKey).asText(""),
                        schemasObj.get(colKey), strictValidation, warnings);
            }
        }
        return warnings;
    }

    private @Nullable String validateAfterRef(String docId, String sheetId, ArrayNode nodes, @Nullable String afterNodeId, BatchContext ctx) {
        String clean = (afterNodeId == null || afterNodeId.isEmpty()) ? null : afterNodeId;
        if (clean != null) {
            NodeRefValidator.ensureNodeExists(coordinator, engine, docId, sheetId, nodes, clean, ctx);
        }
        return clean;
    }
}

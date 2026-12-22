package com.yggdrasil.document.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.op.LayoutBounds;
import com.yggdrasil.document.engine.op.NodeOpApplier;
import com.yggdrasil.document.engine.op.RowHeightOpApplier;
import com.yggdrasil.document.engine.op.SheetColumnOpApplier;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Core document JSON sanitizer, lookup helper, and operation dispatcher.
 */
@Component
public class DocRoomEngine {
    public static final Pattern DOC_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$");
    public static final Set<String> PROTECTED_CELL_KEYS = Set.of("id", "parentId", "expanded");
    public static final String PRIMARY_COLUMN_KEY = "name";
    public static final int MAX_SHEET_NAME_LENGTH = 100;

    public void validateDocId(@Nullable String docId) {
        if (docId == null || !DOC_ID_PATTERN.matcher(docId).matches()) {
            String safeId = docId == null ? "" : docId;
            throw new DocServiceException(
                    ErrorCode.INVALID_DOC_ID,
                    "Invalid docId '" + safeId + "'.",
                    Map.of("docId", safeId),
                    "Use 1-128 characters matching ^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$."
            );
        }
    }

    public ObjectNode sanitizeFullState(@Nullable JsonNode rawState, ObjectMapper mapper) {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode cleanSheets = root.putArray("sheets");
        if (rawState != null && rawState.path("sheets").isArray()) {
            for (JsonNode sheetNode : rawState.path("sheets")) {
                if (sheetNode instanceof ObjectNode sheetObj) {
                    cleanSheets.add(sanitizeSheet(sheetObj));
                }
            }
        }
        return root;
    }

    public boolean applyOperation(ObjectNode docRoot, JsonNode msg) {
        return switch (msg.path("op").asText("")) {
            case "SET_CELL" -> NodeOpApplier.applySetCell(this, docRoot, msg);
            case "INSERT_NODE" -> NodeOpApplier.applyInsertNode(this, docRoot, msg);
            case "SET_PARENT" -> NodeOpApplier.applySetParent(this, docRoot, msg);
            case "SWAP_NODES" -> NodeOpApplier.applySwapNodes(this, docRoot, msg);
            case "DELETE_NODES" -> NodeOpApplier.applyDeleteNodes(this, docRoot, msg);
            case "SYNC_COLUMNS" -> SheetColumnOpApplier.applySyncColumns(this, docRoot, msg);
            case "REORDER_COLUMNS" -> SheetColumnOpApplier.applyReorderColumns(this, docRoot, msg);
            case "SET_ROW_HEIGHT" -> RowHeightOpApplier.applySetRowHeight(this, docRoot, msg);
            case "CLEAR_ROW_HEIGHTS" -> RowHeightOpApplier.applyClearRowHeights(this, docRoot, msg);
            case "SET_SCHEMA" -> SheetColumnOpApplier.applySetSchema(this, docRoot, msg);
            case "ADD_SHEET" -> SheetColumnOpApplier.applyAddSheet(this, docRoot, msg);
            case "RENAME_SHEET" -> SheetColumnOpApplier.applyRenameSheet(this, docRoot, msg);
            case "DELETE_SHEET" -> SheetColumnOpApplier.applyDeleteSheet(this, docRoot, msg);
            default -> false;
        };
    }

    public ObjectNode sanitizeOperationPayload(@Nullable JsonNode msg, ObjectMapper mapper) {
        if (!(msg instanceof ObjectNode obj)) {
            return mapper.createObjectNode();
        }
        ObjectNode copy = obj.deepCopy();
        String op = copy.path("op").asText("");
        if ("SYNC_COLUMNS".equals(op) && copy.get("columns") instanceof ArrayNode colsArr) {
            stripHiddenFromColumns(colsArr);
            LayoutBounds.sanitizeColumnWidths(colsArr);
        } else if ("ADD_SHEET".equals(op) && copy.get("sheet") instanceof ObjectNode sheetObj) {
            copy.set("sheet", sanitizeSheet(sheetObj));
        } else if ("INSERT_NODE".equals(op) && copy.get("node") instanceof ObjectNode nodeObj) {
            nodeObj.remove("expanded");
        }
        return copy;
    }

    public ObjectNode buildBroadcastPayload(ObjectNode workingDoc, JsonNode msg, ObjectMapper mapper) {
        return switch (msg.path("op").asText("")) {
            case "REORDER_COLUMNS" -> buildReorderBroadcast(workingDoc, msg, mapper);
            case "SET_ROW_HEIGHT" -> buildSetRowHeightBroadcast(workingDoc, msg, mapper);
            case "CLEAR_ROW_HEIGHTS" -> mapper.createObjectNode()
                    .put("op", "CLEAR_ROW_HEIGHTS")
                    .put("sheetId", msg.path("sheetId").asText(""));
            default -> sanitizeOperationPayload(msg, mapper);
        };
    }

    public ObjectNode sanitizeSheet(ObjectNode sheetObj) {
        ObjectNode copy = sheetObj.deepCopy();
        if (copy.get("columns") instanceof ArrayNode colsArr) {
            stripHiddenFromColumns(colsArr);
            LayoutBounds.sanitizeColumnWidths(colsArr);
        }
        for (JsonNode n : ensureArray(copy, "nodes")) {
            if (n instanceof ObjectNode nodeObj) {
                nodeObj.remove("expanded");
            }
        }
        RowHeightOpApplier.sanitizeRowHeights(copy);
        return copy;
    }

    public static void stripHiddenFromColumns(ArrayNode colsArr) {
        for (JsonNode col : colsArr) {
            if (col instanceof ObjectNode colObj) {
                colObj.remove("hidden");
            }
        }
    }

    public Optional<ObjectNode> findSheet(ObjectNode docRoot, String sheetId) {
        for (JsonNode s : ensureArray(docRoot, "sheets")) {
            if (s instanceof ObjectNode sheetObj && sheetId.equals(sheetObj.path("id").asText())) {
                return Optional.of(sheetObj);
            }
        }
        return Optional.empty();
    }

    public Optional<ObjectNode> findNode(ArrayNode nodes, String nodeId) {
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj && nodeId.equals(nodeObj.path("id").asText())) {
                return Optional.of(nodeObj);
            }
        }
        return Optional.empty();
    }

    public Optional<ObjectNode> findColumn(ObjectNode sheet, String colKey) {
        if (sheet.get("columns") instanceof ArrayNode colsArr) {
            for (JsonNode c : colsArr) {
                if (c instanceof ObjectNode colObj && colKey.equals(colObj.path("key").asText())) {
                    return Optional.of(colObj);
                }
            }
        }
        return Optional.empty();
    }

    public boolean hasColumn(ObjectNode sheet, String colKey) {
        return findColumn(sheet, colKey).isPresent();
    }

    public ArrayNode ensureArray(ObjectNode parent, String field) {
        JsonNode existing = parent.get(field);
        return existing instanceof ArrayNode arr ? arr : parent.putArray(field);
    }

    public ObjectNode ensureObject(ObjectNode parent, String field) {
        JsonNode existing = parent.get(field);
        return existing instanceof ObjectNode obj ? obj : parent.putObject(field);
    }

    private ObjectNode buildReorderBroadcast(ObjectNode workingDoc, JsonNode msg, ObjectMapper mapper) {
        String sheetId = msg.path("sheetId").asText("");
        ObjectNode out = mapper.createObjectNode().put("op", "REORDER_COLUMNS").put("sheetId", sheetId);
        ArrayNode keys = out.putArray("orderedKeys");
        Optional<ObjectNode> sheetOpt = findSheet(workingDoc, sheetId);
        if (sheetOpt.isPresent() && sheetOpt.get().get("columns") instanceof ArrayNode cols) {
            for (JsonNode col : cols) {
                String key = col.path("key").asText("");
                if (!key.isEmpty()) {
                    keys.add(key);
                }
            }
        }
        return out;
    }

    private ObjectNode buildSetRowHeightBroadcast(ObjectNode workingDoc, JsonNode msg, ObjectMapper mapper) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        ObjectNode out = mapper.createObjectNode()
                .put("op", "SET_ROW_HEIGHT")
                .put("sheetId", sheetId)
                .put("nodeId", nodeId);
        JsonNode stored = findSheet(workingDoc, sheetId)
                .map(sheet -> sheet.path(RowHeightOpApplier.FIELD_ROW_HEIGHTS).get(nodeId))
                .orElse(null);
        if (stored != null && stored.isIntegralNumber()) {
            out.put("heightPx", stored.intValue());
        } else {
            out.putNull("heightPx");
        }
        return out;
    }
}

package com.treegrid.collab.document.engine;

import com.treegrid.collab.error.code.ErrorCode;
import com.treegrid.collab.error.exception.DocServiceException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class DocRoomEngine {
    public static final Pattern DOC_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$");
    public static final Set<String> PROTECTED_CELL_KEYS = Set.of("id", "parentId", "expanded");
    public static final String PRIMARY_COLUMN_KEY = "name";
    public static final int MAX_SHEET_NAME_LENGTH = 100;

    public void validateDocId(String docId) {
        if (docId == null || !DOC_ID_PATTERN.matcher(docId).matches()) {
            throw new DocServiceException(
                    ErrorCode.INVALID_DOC_ID,
                    "Invalid docId '" + (docId == null ? "" : docId) + "'.",
                    Map.of("docId", docId == null ? "" : docId),
                    "Use 1-128 characters matching ^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$."
            );
        }
    }

    public ObjectNode sanitizeFullState(JsonNode rawState, ObjectMapper mapper) {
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

    public ObjectNode createDefaultDocument(
            ObjectMapper mapper,
            String sheetId,
            String initialSheetName,
            boolean includeDefaultColumns
    ) {
        ObjectNode doc = mapper.createObjectNode();
        ArrayNode sheets = doc.putArray("sheets");
        sheets.add(createDefaultSheet(mapper, sheetId, initialSheetName, includeDefaultColumns));
        return doc;
    }

    public ObjectNode createDefaultSheet(
            ObjectMapper mapper,
            String sheetId,
            String name,
            boolean includeDefaultColumns
    ) {
        ObjectNode sheet = mapper.createObjectNode();
        sheet.put("id", sheetId);
        sheet.put("name", name);
        ArrayNode columns = sheet.putArray("columns");
        ObjectNode schemas = sheet.putObject("columnSchemas");

        if (includeDefaultColumns) {
            addColumnDef(columns, "name", "Item (Tree)", "34%");
            addColumnDef(columns, "env", "Env", "12%");
            addColumnDef(columns, "status", "Status", "13%");
            addColumnDef(columns, "owner", "Owner", "14%");
            addColumnDef(columns, "notes", "Notes", "27%");

            schemas.set("name", defaultSchema(mapper, "freeform", List.of()));
            schemas.set("env", defaultSchema(mapper, "enum", List.of("NON-PROD", "PROD")));
            schemas.set("status", defaultSchema(mapper, "enum", List.of("Active", "Draft", "Deprecated", "Blocked")));
            schemas.set("owner", defaultSchema(mapper, "freeform", List.of()));
            schemas.set("notes", defaultSchema(mapper, "freeform", List.of()));
        } else {
            addColumnDef(columns, "name", "Item (Tree)", "100%");
            schemas.set("name", defaultSchema(mapper, "freeform", List.of()));
        }

        sheet.putArray("nodes");
        return sheet;
    }

    public ObjectNode createSheetFromTemplate(
            ObjectMapper mapper,
            String sheetId,
            String name,
            ObjectNode templateSheet
    ) {
        ObjectNode sheet = mapper.createObjectNode();
        sheet.put("id", sheetId);
        sheet.put("name", name);
        ArrayNode colsCopy = mapper.createArrayNode();
        JsonNode srcCols = templateSheet.get("columns");
        if (srcCols instanceof ArrayNode arr) {
            for (JsonNode c : arr) {
                if (c instanceof ObjectNode colObj) {
                    ObjectNode cleanCol = colObj.deepCopy();
                    cleanCol.remove("hidden");
                    colsCopy.add(cleanCol);
                }
            }
        }
        if (colsCopy.isEmpty()) {
            addColumnDef(colsCopy, "name", "Item (Tree)", "100%");
        }
        sheet.set("columns", colsCopy);
        JsonNode srcSchemas = templateSheet.get("columnSchemas");
        sheet.set("columnSchemas", srcSchemas instanceof ObjectNode obj ? obj.deepCopy() : mapper.createObjectNode());
        sheet.putArray("nodes");
        return sheet;
    }

    public boolean applyOperation(ObjectNode docRoot, JsonNode msg) {
        String op = msg.path("op").asText("");
        return switch (op) {
            case "SET_CELL" -> applySetCell(docRoot, msg);
            case "INSERT_NODE" -> applyInsertNode(docRoot, msg);
            case "SET_PARENT" -> applySetParent(docRoot, msg);
            case "SWAP_NODES" -> applySwapNodes(docRoot, msg);
            case "DELETE_NODES" -> applyDeleteNodes(docRoot, msg);
            case "SYNC_COLUMNS" -> applySyncColumns(docRoot, msg);
            case "SET_SCHEMA" -> applySetSchema(docRoot, msg);
            case "ADD_SHEET" -> applyAddSheet(docRoot, msg);
            case "RENAME_SHEET" -> applyRenameSheet(docRoot, msg);
            case "DELETE_SHEET" -> applyDeleteSheet(docRoot, msg);
            default -> false;
        };
    }

    /**
     * Strips local-only properties (node.expanded, column.hidden) from an outbound WS operation payload.
     */
    public ObjectNode sanitizeOperationPayload(JsonNode msg, ObjectMapper mapper) {
        if (!(msg instanceof ObjectNode obj)) {
            return mapper.createObjectNode();
        }
        ObjectNode copy = obj.deepCopy();
        String op = copy.path("op").asText("");
        if ("SYNC_COLUMNS".equals(op) && copy.get("columns") instanceof ArrayNode colsArr) {
            stripHiddenFromColumns(colsArr);
        } else if ("ADD_SHEET".equals(op) && copy.get("sheet") instanceof ObjectNode sheetObj) {
            copy.set("sheet", sanitizeSheet(sheetObj));
        } else if ("INSERT_NODE".equals(op) && copy.get("node") instanceof ObjectNode nodeObj) {
            nodeObj.remove("expanded");
        }
        return copy;
    }

    private boolean applySetCell(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        String col = msg.path("col").asText("");
        String value = msg.path("value").asText("");
        if (sheetId.isEmpty() || nodeId.isEmpty() || col.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj && nodeId.equals(nodeObj.path("id").asText())) {
                nodeObj.put(col, value);
                return true;
            }
        }
        return false;
    }

    private boolean applyInsertNode(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        JsonNode rawNode = msg.get("node");
        if (sheetId.isEmpty() || !(rawNode instanceof ObjectNode incoming)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode cleanNode = incoming.deepCopy();
        cleanNode.remove("expanded");
        String newId = cleanNode.path("id").asText("");
        if (newId.isEmpty()) {
            return false;
        }

        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        for (JsonNode existing : nodes) {
            if (newId.equals(existing.path("id").asText())) {
                return false;
            }
        }

        JsonNode afterField = msg.get("afterNodeId");
        String afterId = (afterField == null || afterField.isNull()) ? null : afterField.asText(null);
        if (afterId == null || afterId.isEmpty()) {
            nodes.add(cleanNode);
            return true;
        }

        int idx = findNodeIndex(nodes, afterId);
        if (idx >= 0) {
            nodes.insert(idx + 1, cleanNode);
        } else {
            nodes.add(cleanNode);
        }
        return true;
    }

    private boolean applySetParent(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String nodeId = msg.path("nodeId").asText("");
        if (sheetId.isEmpty() || nodeId.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        JsonNode parentField = msg.get("parentId");
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj && nodeId.equals(nodeObj.path("id").asText())) {
                if (parentField == null || parentField.isNull()) {
                    nodeObj.putNull("parentId");
                } else {
                    nodeObj.put("parentId", parentField.asText());
                }
                return true;
            }
        }
        return false;
    }

    private boolean applySwapNodes(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String idA = msg.path("nodeIdA").asText("");
        String idB = msg.path("nodeIdB").asText("");
        if (sheetId.isEmpty() || idA.isEmpty() || idB.isEmpty() || idA.equals(idB)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        int idxA = findNodeIndex(nodes, idA);
        int idxB = findNodeIndex(nodes, idB);
        if (idxA < 0 || idxB < 0) {
            return false;
        }
        JsonNode copyA = nodes.get(idxA).deepCopy();
        JsonNode copyB = nodes.get(idxB).deepCopy();
        nodes.set(idxA, copyB);
        nodes.set(idxB, copyA);
        return true;
    }

    private boolean applyDeleteNodes(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        JsonNode idsNode = msg.get("nodeIds");
        if (sheetId.isEmpty() || !(idsNode instanceof ArrayNode idsArr) || idsArr.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        Set<String> toRemove = new HashSet<>();
        for (JsonNode idItem : idsArr) {
            toRemove.add(idItem.asText());
        }
        ArrayNode nodes = ensureArray(sheetOpt.get(), "nodes");
        boolean removedAny = false;
        for (int i = nodes.size() - 1; i >= 0; i--) {
            if (toRemove.contains(nodes.get(i).path("id").asText())) {
                nodes.remove(i);
                removedAny = true;
            }
        }
        return removedAny;
    }

    private boolean applySyncColumns(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode sheet = sheetOpt.get();
        if (msg.get("columns") instanceof ArrayNode colsArr) {
            ArrayNode cleanCols = colsArr.deepCopy();
            stripHiddenFromColumns(cleanCols);
            sheet.set("columns", cleanCols);
            ArrayNode nodes = ensureArray(sheet, "nodes");
            for (JsonNode col : cleanCols) {
                String key = col.path("key").asText("");
                if (!key.isEmpty()) {
                    for (JsonNode n : nodes) {
                        if (n instanceof ObjectNode nodeObj && !nodeObj.has(key)) {
                            nodeObj.put(key, "");
                        }
                    }
                }
            }
        }
        if (msg.get("columnSchemas") instanceof ObjectNode schemasObj) {
            sheet.set("columnSchemas", schemasObj.deepCopy());
        }
        return true;
    }

    private boolean applySetSchema(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String colKey = msg.path("colKey").asText("");
        JsonNode schemaNode = msg.get("schema");
        if (sheetId.isEmpty() || colKey.isEmpty() || !(schemaNode instanceof ObjectNode)) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        ObjectNode schemas = ensureObject(sheetOpt.get(), "columnSchemas");
        schemas.set(colKey, schemaNode.deepCopy());
        return true;
    }

    private boolean applyAddSheet(ObjectNode docRoot, JsonNode msg) {
        JsonNode rawSheet = msg.get("sheet");
        if (!(rawSheet instanceof ObjectNode sheetObj)) {
            return false;
        }
        String sheetId = sheetObj.path("id").asText("");
        if (sheetId.isEmpty() || findSheet(docRoot, sheetId).isPresent()) {
            return false;
        }
        ensureArray(docRoot, "sheets").add(sanitizeSheet(sheetObj));
        return true;
    }

    private boolean applyRenameSheet(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        String name = msg.path("name").asText("").trim();
        if (sheetId.isEmpty() || name.isEmpty()) {
            return false;
        }
        Optional<ObjectNode> sheetOpt = findSheet(docRoot, sheetId);
        if (sheetOpt.isEmpty()) {
            return false;
        }
        sheetOpt.get().put("name", name);
        return true;
    }

    private boolean applyDeleteSheet(ObjectNode docRoot, JsonNode msg) {
        String sheetId = msg.path("sheetId").asText("");
        ArrayNode sheets = ensureArray(docRoot, "sheets");
        if (sheetId.isEmpty() || sheets.size() <= 1) {
            return false;
        }
        for (int i = 0; i < sheets.size(); i++) {
            if (sheetId.equals(sheets.get(i).path("id").asText())) {
                sheets.remove(i);
                return true;
            }
        }
        return false;
    }

    public ObjectNode sanitizeSheet(ObjectNode sheetObj) {
        ObjectNode copy = sheetObj.deepCopy();
        JsonNode colsNode = copy.get("columns");
        if (colsNode instanceof ArrayNode colsArr) {
            stripHiddenFromColumns(colsArr);
        }
        ArrayNode nodes = ensureArray(copy, "nodes");
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                nodeObj.remove("expanded");
            }
        }
        return copy;
    }

    private void stripHiddenFromColumns(ArrayNode colsArr) {
        for (JsonNode col : colsArr) {
            if (col instanceof ObjectNode colObj) {
                colObj.remove("hidden");
            }
        }
    }

    public Optional<ObjectNode> findSheet(ObjectNode docRoot, String sheetId) {
        ArrayNode sheets = ensureArray(docRoot, "sheets");
        for (JsonNode s : sheets) {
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
        JsonNode colsNode = sheet.get("columns");
        if (colsNode instanceof ArrayNode colsArr) {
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

    /**
     * Checks whether moving {@code nodeId} under {@code newParentId} would create a cycle (EC-06, EC-07).
     * Uses a visited set to stay safe even on pre-existing corrupt cyclic graphs.
     */
    public boolean wouldCreateCycle(ArrayNode nodes, String nodeId, String newParentId) {
        if (newParentId == null || newParentId.isEmpty()) {
            return false;
        }
        if (nodeId.equals(newParentId)) {
            return true;
        }
        Map<String, String> parentMap = buildParentMap(nodes);
        Set<String> visited = new HashSet<>();
        String current = newParentId;
        while (current != null && !current.isEmpty()) {
            if (nodeId.equals(current)) {
                return true;
            }
            if (!visited.add(current)) {
                // Pre-existing cycle above newParentId; stop without looping forever
                return false;
            }
            current = parentMap.get(current);
        }
        return false;
    }

    /**
     * Collects {@code rootId} followed by all descendants in BFS order (EC-08).
     */
    public List<String> collectDescendants(ArrayNode nodes, String rootId) {
        Map<String, List<String>> childrenMap = buildChildrenMap(nodes);
        List<String> result = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(rootId);
        visited.add(rootId);

        while (!queue.isEmpty()) {
            String current = queue.poll();
            result.add(current);
            for (String childId : childrenMap.getOrDefault(current, List.of())) {
                if (visited.add(childId)) {
                    queue.add(childId);
                }
            }
        }
        return result;
    }

    public List<String> findDirectChildren(ArrayNode nodes, String parentId) {
        List<String> children = new ArrayList<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String p = nullableParentId(nodeObj);
                if (parentId.equals(p)) {
                    children.add(nodeObj.path("id").asText(""));
                }
            }
        }
        return children;
    }

    public Map<String, Integer> computeDepths(ArrayNode nodes) {
        Map<String, String> parentMap = buildParentMap(nodes);
        Map<String, Integer> depths = new HashMap<>();
        for (String id : parentMap.keySet()) {
            depths.put(id, computeSingleDepth(id, parentMap, depths, new HashSet<>()));
        }
        return depths;
    }

    private int computeSingleDepth(String id, Map<String, String> parentMap, Map<String, Integer> memo, Set<String> visiting) {
        Integer cached = memo.get(id);
        if (cached != null) {
            return cached;
        }
        if (!visiting.add(id)) {
            return 0;
        }
        String parent = parentMap.get(id);
        int depth;
        if (parent == null || parent.isEmpty() || !parentMap.containsKey(parent)) {
            depth = 0;
        } else {
            depth = 1 + computeSingleDepth(parent, parentMap, memo, visiting);
        }
        visiting.remove(id);
        memo.put(id, depth);
        return depth;
    }

    public int countRootNodes(ArrayNode nodes) {
        Set<String> ids = new HashSet<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                ids.add(nodeObj.path("id").asText(""));
            }
        }
        int roots = 0;
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String parent = nullableParentId(nodeObj);
                if (parent == null || !ids.contains(parent)) {
                    roots++;
                }
            }
        }
        return roots;
    }

    public int computeMaxDepth(ArrayNode nodes) {
        if (nodes.isEmpty()) {
            return 0;
        }
        int max = 0;
        for (int d : computeDepths(nodes).values()) {
            if (d > max) {
                max = d;
            }
        }
        return max;
    }

    public Map<String, String> buildParentMap(ArrayNode nodes) {
        Map<String, String> map = new HashMap<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String id = nodeObj.path("id").asText("");
                if (!id.isEmpty()) {
                    map.put(id, nullableParentId(nodeObj));
                }
            }
        }
        return map;
    }

    public Map<String, List<String>> buildChildrenMap(ArrayNode nodes) {
        Map<String, List<String>> map = new HashMap<>();
        for (JsonNode n : nodes) {
            if (n instanceof ObjectNode nodeObj) {
                String id = nodeObj.path("id").asText("");
                String parent = nullableParentId(nodeObj);
                if (!id.isEmpty() && parent != null) {
                    map.computeIfAbsent(parent, k -> new ArrayList<>()).add(id);
                }
            }
        }
        return map;
    }

    public String nullableParentId(ObjectNode nodeObj) {
        JsonNode p = nodeObj.get("parentId");
        if (p == null || p.isNull()) {
            return null;
        }
        String text = p.asText("");
        return text.isEmpty() ? null : text;
    }

    private void addColumnDef(ArrayNode columns, String key, String label, String width) {
        ObjectNode col = columns.addObject();
        col.put("key", key);
        col.put("label", label);
        col.put("width", width);
    }

    public ObjectNode defaultSchema(ObjectMapper mapper, String type, List<String> enumOptions) {
        ObjectNode s = mapper.createObjectNode();
        s.put("type", type);
        s.put("minNum", "");
        s.put("maxNum", "");
        s.put("integerOnly", false);
        ArrayNode arr = s.putArray("enumOptions");
        for (String opt : enumOptions) {
            arr.add(opt);
        }
        s.put("minDate", "");
        s.put("maxDate", "");
        return s;
    }

    private int findNodeIndex(ArrayNode nodes, String nodeId) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodeId.equals(nodes.get(i).path("id").asText())) {
                return i;
            }
        }
        return -1;
    }

    public ArrayNode ensureArray(ObjectNode parent, String field) {
        JsonNode existing = parent.get(field);
        if (existing instanceof ArrayNode arr) {
            return arr;
        }
        return parent.putArray(field);
    }

    public ObjectNode ensureObject(ObjectNode parent, String field) {
        JsonNode existing = parent.get(field);
        if (existing instanceof ObjectNode obj) {
            return obj;
        }
        return parent.putObject(field);
    }
}

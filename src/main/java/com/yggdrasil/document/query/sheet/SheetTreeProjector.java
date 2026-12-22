package com.yggdrasil.document.query.sheet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.engine.op.RowHeightOpApplier;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.query.sheet.support.SheetProjectionSupport;
import com.yggdrasil.document.query.sheet.support.SheetProjectionSupport.SheetIndex;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.state.DocRoomCoordinator.CachedDoc;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Projects a sheet into a nested tree or paginated flat row list with optional depth cap and column filtering.
 */
@Service
public class SheetTreeProjector {
    private static final Logger log = LoggerFactory.getLogger(SheetTreeProjector.class);
    public static final int MAX_SHEET_LIST_LIMIT = 1000;

    private final DocRoomCoordinator coordinator;
    private final DocRoomEngine engine;
    private final TreeHierarchyAnalyzer hierarchy;
    private final ObjectMapper mapper;

    public SheetTreeProjector(
            DocRoomCoordinator coordinator,
            DocRoomEngine engine,
            TreeHierarchyAnalyzer hierarchy,
            ObjectMapper mapper
    ) {
        this.coordinator = coordinator;
        this.engine = engine;
        this.hierarchy = hierarchy;
        this.mapper = mapper;
    }

    public ServiceResult getSheet(
            String docId,
            String sheetId,
            @Nullable String format,
            @Nullable String rootNodeId,
            @Nullable Integer maxDepth,
            @Nullable List<String> columns,
            int limit,
            int offset
    ) {
        long start = System.currentTimeMillis();
        engine.validateDocId(docId);
        String resolvedFormat = SheetProjectionSupport.resolveFormat(format);
        SheetProjectionSupport.validateArgs(maxDepth, limit, offset, MAX_SHEET_LIST_LIMIT);

        ReentrantLock lock = coordinator.lockFor(docId);
        lock.lock();
        try {
            CachedDoc doc = coordinator.getOrLoadDocRequired(docId);
            ObjectNode sheet = coordinator.requireSheet(doc.state(), docId, sheetId);
            ArrayNode nodes = engine.ensureArray(sheet, "nodes");
            SheetIndex index = SheetProjectionSupport.indexSheet(hierarchy, nodes);
            SheetProjectionSupport.ensureRootExists(docId, sheetId, rootNodeId, index.byId());

            @Nullable Set<String> projection = SheetProjectionSupport.buildProjection(columns, "tree".equals(resolvedFormat));
            Map<String, Object> data = baseSheetData(sheetId, sheet, resolvedFormat, nodes.size());
            if ("flat".equals(resolvedFormat)) {
                populateFlat(data, nodes, index.byId(), rootNodeId, maxDepth, projection, limit, offset);
            } else {
                populateTree(data, nodes, index, rootNodeId, maxDepth, projection, limit);
            }
            log.info("op=get_sheet docId={} sheetId={} format={} revision={} totalNodes={} durationMs={}",
                    docId, sheetId, resolvedFormat, doc.revision(), nodes.size(), System.currentTimeMillis() - start);
            return new ServiceResult(docId, doc.revision(), data, List.of());
        } finally {
            lock.unlock();
        }
    }

    private void populateFlat(
            Map<String, Object> data,
            ArrayNode nodes,
            Map<String, ObjectNode> byId,
            @Nullable String rootNodeId,
            @Nullable Integer maxDepth,
            @Nullable Set<String> projection,
            int limit,
            int offset
    ) {
        List<ObjectNode> sourceList = collectFlatSource(nodes, byId, rootNodeId);
        if (maxDepth != null) {
            Map<String, Integer> depths = hierarchy.computeDepths(nodes);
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
            page.add(SheetProjectionSupport.projectNode(mapper, sourceList.get(i), projection));
        }
        boolean hasMore = to < total;
        data.put("total", total);
        data.put("offset", offset);
        data.put("limit", limit);
        data.put("hasMore", hasMore);
        data.put("truncated", hasMore);
        data.put("nextOffset", hasMore ? to : null);
        data.put("nodes", page);
    }

    private List<ObjectNode> collectFlatSource(
            ArrayNode nodes,
            Map<String, ObjectNode> byId,
            @Nullable String rootNodeId
    ) {
        if (rootNodeId == null || rootNodeId.isBlank()) {
            return new ArrayList<>(byId.values());
        }
        Set<String> subtreeIds = new LinkedHashSet<>(hierarchy.collectDescendants(nodes, rootNodeId));
        List<ObjectNode> result = new ArrayList<>();
        for (ObjectNode n : byId.values()) {
            if (subtreeIds.contains(n.path("id").asText(""))) {
                result.add(n);
            }
        }
        return result;
    }

    private void populateTree(
            Map<String, Object> data,
            ArrayNode nodes,
            SheetIndex index,
            @Nullable String rootNodeId,
            @Nullable Integer maxDepth,
            @Nullable Set<String> projection,
            int limit
    ) {
        List<ObjectNode> roots = selectRoots(index.byId(), rootNodeId);
        int[] remaining = new int[]{limit};
        boolean[] truncated = new boolean[]{false};
        List<ObjectNode> tree = new ArrayList<>();
        for (ObjectNode r : roots) {
            if (remaining[0] <= 0) {
                truncated[0] = true;
                break;
            }
            tree.add(buildTreeNode(r, index.childrenByParent(), 0, maxDepth, projection, remaining, truncated, new HashSet<>()));
        }
        data.put("total", nodes.size());
        data.put("truncated", truncated[0]);
        data.put("hasMore", truncated[0]);
        data.put("nextOffset", null);
        data.put("nodes", tree);
    }

    private List<ObjectNode> selectRoots(Map<String, ObjectNode> byId, @Nullable String rootNodeId) {
        if (rootNodeId != null && !rootNodeId.isBlank()) {
            ObjectNode root = byId.get(rootNodeId);
            return root == null ? List.of() : List.of(root);
        }
        List<ObjectNode> roots = new ArrayList<>();
        for (ObjectNode n : byId.values()) {
            String p = hierarchy.nullableParentId(n);
            if (p == null || !byId.containsKey(p)) {
                roots.add(n);
            }
        }
        return roots;
    }

    private ObjectNode buildTreeNode(
            ObjectNode source,
            Map<String, List<ObjectNode>> childrenByParent,
            int depth,
            @Nullable Integer maxDepth,
            @Nullable Set<String> projection,
            int[] remaining,
            boolean[] truncated,
            Set<String> ancestors
    ) {
        remaining[0]--;
        ObjectNode out = SheetProjectionSupport.projectNode(mapper, source, projection);
        ArrayNode childrenArr = out.putArray("children");
        String id = source.path("id").asText("");
        if (!ancestors.add(id)) {
            return out;
        }
        List<ObjectNode> children = childrenByParent.getOrDefault(id, List.of());
        if (maxDepth != null && depth >= maxDepth) {
            truncated[0] = truncated[0] || !children.isEmpty();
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

    private Map<String, Object> baseSheetData(String sheetId, ObjectNode sheet, String format, int totalNodes) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sheetId", sheetId);
        data.put("name", sheet.path("name").asText(""));
        data.put("format", format);
        data.put("columns", sheet.path("columns").deepCopy());
        data.put("columnSchemas", sheet.path("columnSchemas").deepCopy());
        if (sheet.get(RowHeightOpApplier.FIELD_ROW_HEIGHTS) instanceof ObjectNode rh && !rh.isEmpty()) {
            data.put(RowHeightOpApplier.FIELD_ROW_HEIGHTS, rh.deepCopy());
        }
        data.put("totalNodes", totalNodes);
        return data;
    }
}

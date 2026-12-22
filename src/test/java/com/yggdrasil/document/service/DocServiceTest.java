package com.yggdrasil.document.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.document.model.batch.BatchOpInput;
import com.yggdrasil.document.model.presence.PresenceActor;
import com.yggdrasil.document.mutation.batch.BatchMutationService;
import com.yggdrasil.document.mutation.column.ColumnMutationOps;
import com.yggdrasil.document.mutation.node.NodeMutationOps;
import com.yggdrasil.document.mutation.node.RowHeightMutationOps;
import com.yggdrasil.document.mutation.sheet.SheetMutationOps;
import com.yggdrasil.document.persistence.SqliteDocStore;
import com.yggdrasil.document.presence.PresenceEmitter;
import com.yggdrasil.document.presence.PresenceFrameFactory;
import com.yggdrasil.document.query.DocQueryService;
import com.yggdrasil.document.query.sheet.SheetTreeProjector;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.template.DocTemplateFactory;
import com.yggdrasil.document.validation.SheetSchemaValidator;
import com.yggdrasil.document.ws.DocWsSyncService;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.CorruptDocumentException;
import com.yggdrasil.error.exception.DocServiceException;
import com.yggdrasil.websocket.broadcast.DocRoomBroadcaster;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocServiceTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper mapper = new ObjectMapper();
    private JdbcTemplate jdbc;
    private SqliteDocStore store;
    private SheetMutationOps sheetOps;
    private NodeMutationOps nodeOps;
    private RowHeightMutationOps rowHeightOps;
    private ColumnMutationOps columnOps;
    private BatchMutationService batchService;
    private DocQueryService queryService;
    private SheetTreeProjector sheetProjector;
    private DocWsSyncService wsSyncService;
    private static final PresenceActor TEST_MCP = PresenceActor.fromLegacyActor("mcp:test");
    private static final PresenceActor WORKER_MCP = PresenceActor.fromLegacyActor("mcp:worker");

    private RecordingBroadcaster broadcaster;

    @BeforeEach
    void setUp() {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("doc-service-test.sqlite").toAbsolutePath();
        DriverManagerDataSource ds = new DriverManagerDataSource(dbUrl);
        ds.setDriverClassName("org.sqlite.JDBC");
        jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        store = new SqliteDocStore(jdbc, tx);
        store.init();

        DocRoomEngine engine = new DocRoomEngine();
        TreeHierarchyAnalyzer hierarchy = new TreeHierarchyAnalyzer();
        DocTemplateFactory templates = new DocTemplateFactory();
        SheetSchemaValidator validator = new SheetSchemaValidator();
        broadcaster = new RecordingBroadcaster();
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("broadcaster", broadcaster);
        var bp = bf.getBeanProvider(DocRoomBroadcaster.class);
        PresenceFrameFactory presenceFrames = new PresenceFrameFactory(mapper);
        PresenceEmitter presenceEmitter = new PresenceEmitter(bp, presenceFrames);
        DocRoomCoordinator coordinator = new DocRoomCoordinator(store, engine, mapper, bp, presenceFrames, presenceEmitter);

        sheetOps = new SheetMutationOps(coordinator, store, engine, templates, mapper);
        nodeOps = new NodeMutationOps(coordinator, engine, hierarchy, validator, mapper);
        rowHeightOps = new RowHeightMutationOps(coordinator, engine, mapper);
        columnOps = new ColumnMutationOps(coordinator, engine, templates, validator, mapper);
        batchService = new BatchMutationService(coordinator, engine, sheetOps, nodeOps, rowHeightOps, columnOps, mapper, presenceFrames, presenceEmitter);
        queryService = new DocQueryService(coordinator, store, engine, hierarchy, mapper);
        sheetProjector = new SheetTreeProjector(coordinator, engine, hierarchy, mapper);
        wsSyncService = new DocWsSyncService(coordinator, store, engine, mapper, presenceFrames);
    }

    @Test
    void createDocumentBatchAtomicityRollbackAndNoIntraBatchRefs() {
        var created = sheetOps.createDocument("batch-doc", "Plan", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        assertThat(created.revision()).isEqualTo(1L);

        var n1 = nodeOps.insertNode("batch-doc", sheetId, "Root A", null, null, Map.of("status", "Active"), false, 1L, TEST_MCP);
        String nodeA = (String) n1.data().get("nodeId");
        var n2 = nodeOps.insertNode("batch-doc", sheetId, "Root B", null, nodeA, Map.of("status", "Draft"), false, 2L, TEST_MCP);
        String nodeB = (String) n2.data().get("nodeId");

        assertThatThrownBy(() -> nodeOps.setCell("batch-doc", sheetId, nodeA, "owner", "Alice", false, 1L, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.REVISION_CONFLICT);

        broadcaster.sent.clear();
        var batchOk = batchService.batchMutate(
                "batch-doc",
                List.of(
                        new BatchOpInput("set_cell", Map.of("sheetId", sheetId, "nodeId", nodeA, "col", "owner", "value", "Alice")),
                        new BatchOpInput("set_cell", Map.of("sheetId", sheetId, "nodeId", nodeB, "col", "status", "value", "BogusStatus"))
                ),
                false, 3L, TEST_MCP
        );
        assertThat(batchOk.revision()).isEqualTo(4L);
        assertThat(batchOk.warnings()).hasSize(1);
        assertThat(batchOk.warnings().getFirst().opIndex()).isEqualTo(1);
        assertThat(broadcaster.sent).hasSize(3);
        assertThat(broadcaster.sent.get(0)).contains("\"meta\"").contains("\"batchSize\":2");
        assertThat(broadcaster.sent.get(2)).contains("\"op\":\"CURSOR\"").contains("\"action\":\"batch_mutate\"").contains("\"ttlMs\":4000");
        assertThat(store.getOpHistory("batch-doc", 5, null, "mcp").getFirst().payloadJson()).doesNotContain("\"meta\"");

        broadcaster.sent.clear();
        assertThatThrownBy(() -> batchService.batchMutate(
                "batch-doc",
                List.of(
                        new BatchOpInput("set_cell", Map.of("sheetId", sheetId, "nodeId", nodeA, "col", "owner", "value", "SHOULD_ROLLBACK")),
                        new BatchOpInput("move_node", Map.of("sheetId", sheetId, "nodeId", "does-not-exist", "parentId", nodeA))
                ),
                false, 4L, TEST_MCP
        ))
                .isInstanceOf(DocServiceException.class)
                .satisfies(e -> {
                    DocServiceException ex = (DocServiceException) e;
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.BATCH_FAILED);
                    assertThat(ex.getDetails().get("failedIndex")).isEqualTo(1);
                });
        assertThat(broadcaster.sent).isEmpty();
        assertThat(queryService.getDocumentSummary("batch-doc").revision()).isEqualTo(4L);
        assertThat(store.loadSnapshot("batch-doc").orElseThrow()).doesNotContain("SHOULD_ROLLBACK");

        var addedSheet = sheetOps.addSheet("batch-doc", "TempSheet", null, 4L, TEST_MCP);
        String tempSheetId = (String) addedSheet.data().get("sheetId");
        var colCheck = nodeOps.insertNode("batch-doc", tempSheetId, "Host", null, null, null, false, 5L, TEST_MCP);
        String hostNodeId = (String) colCheck.data().get("nodeId");

        batchService.batchMutate(
                "batch-doc",
                List.of(
                        new BatchOpInput("add_sheet", Map.of("name", "BrandNew")),
                        new BatchOpInput("insert_node", Map.of("sheetId", tempSheetId, "name", "Child", "parentId", hostNodeId)),
                        new BatchOpInput("set_cell", Map.of("sheetId", tempSheetId, "nodeId", hostNodeId, "col", "owner", "value", "Ok"))
                ),
                false, 6L, TEST_MCP
        );

        assertThatThrownBy(() -> batchService.batchMutate(
                "batch-doc",
                List.of(
                        new BatchOpInput("add_column", Map.of("sheetId", tempSheetId, "label", "TempCol")),
                        new BatchOpInput("set_cell", Map.of("sheetId", tempSheetId, "nodeId", hostNodeId, "col", "col_placeholder", "value", "x"))
                ),
                false, 7L, TEST_MCP
        ))
                .isInstanceOf(DocServiceException.class)
                .satisfies(e -> {
                    DocServiceException ex = (DocServiceException) e;
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.BATCH_FAILED);
                    assertThat(ex.getDetails().get("failedIndex")).isEqualTo(1);
                });
    }

    @Test
    void deleteNodeCascadeAndOrphanPolicyAndColumnProtection() {
        var created = sheetOps.createDocument("tree-doc", "Tree", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        String root = (String) nodeOps.insertNode("tree-doc", sheetId, "Root", null, null, null, false, null, TEST_MCP).data().get("nodeId");
        String child = (String) nodeOps.insertNode("tree-doc", sheetId, "Child", root, null, null, false, null, TEST_MCP).data().get("nodeId");
        String grand = (String) nodeOps.insertNode("tree-doc", sheetId, "Grand", child, null, null, false, null, TEST_MCP).data().get("nodeId");

        assertThatThrownBy(() -> nodeOps.deleteNode("tree-doc", sheetId, child, false, null, null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);

        var rep = nodeOps.deleteNode("tree-doc", sheetId, child, false, "reparent", null, TEST_MCP);
        assertThat(rep.data().get("reparentedChildIds")).isEqualTo(List.of(grand));
        assertThat(rep.data().get("deletedNodeIds")).isEqualTo(List.of(child));

        var casc = nodeOps.deleteNode("tree-doc", sheetId, root, true, null, null, TEST_MCP);
        assertThat((List<?>) casc.data().get("deletedNodeIds")).hasSize(2);

        assertThatThrownBy(() -> columnOps.removeColumn("tree-doc", sheetId, "name", false, null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.PROTECTED_COLUMN);
    }

    @Test
    void concurrentMcpAndWsMutationsSerializeSafelyWithNoLostUpdates() throws Exception {
        var created = sheetOps.createDocument("conc-doc", "Conc", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                try {
                    start.await();
                    if (idx % 2 == 0) {
                        nodeOps.insertNode("conc-doc", sheetId, "MCP-" + idx, null, null, null, false, null, WORKER_MCP);
                    } else {
                        String payload = "{\"op\":\"INSERT_NODE\",\"sheetId\":\"" + sheetId + "\",\"node\":{\"id\":\"ws-" + idx + "\",\"parentId\":null,\"name\":\"WS-" + idx + "\"}}";
                        JsonNode msg = mapper.readTree(payload);
                        wsSyncService.handleWsOperation("conc-doc", "sess-" + idx, PresenceActor.forWs("sess-" + idx, "User-" + idx), msg);
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    done.countDown();
                }
            }));
        }
        start.countDown();
        assertThat(done.await(15, TimeUnit.SECONDS)).isTrue();
        for (var future : futures) {
            future.get(5, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        var summary = queryService.getDocumentSummary("conc-doc");
        assertThat(summary.revision()).isEqualTo(1L + threads);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sheets = (List<Map<String, Object>>) summary.data().get("sheets");
        assertThat(sheets.getFirst().get("nodeCount")).isEqualTo(threads);
    }

    @Test
    void payloadTooLargeRejectedAndCorruptDocumentSurfaced() {
        var created = sheetOps.createDocument("big-doc", "Big", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        String root = (String) nodeOps.insertNode("big-doc", sheetId, "Root", null, null, null, false, null, TEST_MCP).data().get("nodeId");

        String huge = "x".repeat(DocRoomCoordinator.MAX_WS_PAYLOAD_BYTES + 100);
        assertThatThrownBy(() -> nodeOps.setCell("big-doc", sheetId, root, "notes", huge, false, null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE);

        jdbc.update("INSERT INTO documents (id, snapshot_json, updated_at, version) VALUES (?, ?, ?, ?)",
                "corrupt-mcp", "{not-json", 1L, 1L);
        assertThatThrownBy(() -> queryService.getDocumentSummary("corrupt-mcp"))
                .isInstanceOf(CorruptDocumentException.class);
    }

    @Test
    void reorderColumnsSetRowHeightWidthValidationAndBatchRollback() {
        var created = sheetOps.createDocument("tvm-doc", "TVM", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        String nodeId = (String) nodeOps.insertNode("tvm-doc", sheetId, "Alpha", null, null, null, false, null, TEST_MCP).data().get("nodeId");

        // Column width validation on add/update
        assertThatThrownBy(() -> columnOps.addColumn("tvm-doc", sheetId, "Bad", "30px", null, null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        String newColKey = (String) columnOps.addColumn("tvm-doc", sheetId, "Priority", "200px", null, null, TEST_MCP).data().get("colKey");
        assertThatThrownBy(() -> columnOps.updateColumn("tvm-doc", sheetId, newColKey, null, "900px", null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        columnOps.updateColumn("tvm-doc", sheetId, newColKey, null, "25%", null, TEST_MCP);

        // reorder_columns validation and success
        long revBeforeReorder = queryService.getDocumentSummary("tvm-doc").revision();
        assertThatThrownBy(() -> columnOps.reorderColumns("tvm-doc", sheetId, List.of("name", "unknown"), null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.COLUMN_NOT_FOUND);
        assertThatThrownBy(() -> columnOps.reorderColumns("tvm-doc", sheetId, List.of("name", "status"), null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        assertThatThrownBy(() -> columnOps.reorderColumns("tvm-doc", sheetId, List.of("name", "env", "env", "status", "owner", "notes", newColKey), null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        assertThatThrownBy(() -> columnOps.reorderColumns("tvm-doc", sheetId, List.of("env", "name", "status", "owner", "notes", newColKey), null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        assertThatThrownBy(() -> columnOps.reorderColumns("tvm-doc", sheetId, List.of("name", newColKey, "status", "env", "owner", "notes"), revBeforeReorder - 1, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.REVISION_CONFLICT);

        var reordered = columnOps.reorderColumns("tvm-doc", sheetId, List.of("name", newColKey, "status", "env", "owner", "notes"), revBeforeReorder, TEST_MCP);
        assertThat(reordered.revision()).isEqualTo(revBeforeReorder + 1);

        // set_row_height set, clear, validation, and SheetTreeProjector projection
        assertThatThrownBy(() -> rowHeightOps.setRowHeight("tvm-doc", sheetId, "missing", 120, null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.NODE_NOT_FOUND);
        assertThatThrownBy(() -> rowHeightOps.setRowHeight("tvm-doc", sheetId, nodeId, 23, null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        assertThatThrownBy(() -> rowHeightOps.setRowHeight("tvm-doc", sheetId, nodeId, 120.5, null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        assertThatThrownBy(() -> rowHeightOps.setRowHeight("tvm-doc", sheetId, nodeId, "120", null, TEST_MCP))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);

        rowHeightOps.setRowHeight("tvm-doc", sheetId, nodeId, 120, null, TEST_MCP);
        var projectedWithHeight = sheetProjector.getSheet("tvm-doc", sheetId, "flat", null, null, null, 50, 0);
        assertThat(projectedWithHeight.data().get("rowHeights")).isNotNull();
        assertThat(((JsonNode) projectedWithHeight.data().get("rowHeights")).path(nodeId).asInt()).isEqualTo(120);

        rowHeightOps.setRowHeight("tvm-doc", sheetId, nodeId, null, null, TEST_MCP);
        var projectedCleared = sheetProjector.getSheet("tvm-doc", sheetId, "flat", null, null, null, 50, 0);
        assertThat(projectedCleared.data()).doesNotContainKey("rowHeights");

        // batch_mutate commit + rollback with reorder_columns & set_row_height
        long revBeforeBatch = queryService.getDocumentSummary("tvm-doc").revision();
        var batchOk = batchService.batchMutate(
                "tvm-doc",
                List.of(
                        new BatchOpInput("reorder_columns", Map.of("sheetId", sheetId, "orderedKeys", List.of("name", "notes", newColKey, "status", "env", "owner"))),
                        new BatchOpInput("set_row_height", Map.of("sheetId", sheetId, "nodeId", nodeId, "heightPx", 96))
                ),
                false, revBeforeBatch, TEST_MCP
        );
        assertThat(batchOk.revision()).isEqualTo(revBeforeBatch + 1);

        assertThatThrownBy(() -> batchService.batchMutate(
                "tvm-doc",
                List.of(
                        new BatchOpInput("set_row_height", Map.of("sheetId", sheetId, "nodeId", nodeId, "heightPx", 250)),
                        new BatchOpInput("reorder_columns", Map.of("sheetId", sheetId, "orderedKeys", List.of("status", "name")))
                ),
                false, batchOk.revision(), TEST_MCP
        ))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.BATCH_FAILED);
        var afterRollback = sheetProjector.getSheet("tvm-doc", sheetId, "flat", null, null, null, 50, 0);
        assertThat(((JsonNode) afterRollback.data().get("rowHeights")).path(nodeId).asInt()).isEqualTo(96);

        // Missing heightPx key in batch_mutate rejected
        assertThatThrownBy(() -> batchService.batchMutate(
                "tvm-doc",
                List.of(new BatchOpInput("set_row_height", Map.of("sheetId", sheetId, "nodeId", nodeId))),
                false, batchOk.revision(), TEST_MCP
        ))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.BATCH_FAILED);
    }

    private static final class RecordingBroadcaster implements DocRoomBroadcaster {
        final List<String> sent = new CopyOnWriteArrayList<>();

        @Override
        public void broadcastToRoom(String docId, String excludeSessionId, String payloadJson) {
            sent.add(payloadJson);
        }

        @Override
        public void sendToSession(String docId, String sessionId, String payloadJson) {
            sent.add(payloadJson);
        }

        @Override
        public boolean hasConnectedPeers(String docId) {
            return true;
        }
    }
}

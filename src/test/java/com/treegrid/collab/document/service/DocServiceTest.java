package com.treegrid.collab.document.service;

import com.treegrid.collab.document.engine.DocRoomEngine;
import com.treegrid.collab.document.persistence.SqliteDocStore;
import com.treegrid.collab.document.validation.SheetSchemaValidator;
import com.treegrid.collab.error.code.ErrorCode;
import com.treegrid.collab.error.exception.CorruptDocumentException;
import com.treegrid.collab.error.exception.DocServiceException;
import com.treegrid.collab.websocket.broadcast.DocRoomBroadcaster;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    private DocService docService;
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

        broadcaster = new RecordingBroadcaster();
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("broadcaster", broadcaster);
        docService = new DocService(
                store,
                new DocRoomEngine(),
                new SheetSchemaValidator(),
                mapper,
                bf.getBeanProvider(DocRoomBroadcaster.class)
        );
    }

    @Test
    void createDocumentBatchAtomicityRollbackAndNoIntraBatchRefs() {
        var created = docService.createDocument("batch-doc", "Plan", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        assertThat(created.revision()).isEqualTo(1L);

        // First seed 2 nodes sequentially
        var n1 = docService.insertNode("batch-doc", sheetId, "Root A", null, null, Map.of("status", "Active"), false, 1L, "mcp:test");
        String nodeA = (String) n1.data().get("nodeId");
        var n2 = docService.insertNode("batch-doc", sheetId, "Root B", null, nodeA, Map.of("status", "Draft"), false, 2L, "mcp:test");
        String nodeB = (String) n2.data().get("nodeId");

        // Stale expectedRevision rejected
        assertThatThrownBy(() -> docService.setCell("batch-doc", sheetId, nodeA, "owner", "Alice", false, 1L, "mcp:test"))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.REVISION_CONFLICT);

        // Batch with non-strict warnings aggregates with opIndex and increments revision once
        broadcaster.sent.clear();
        var batchOk = docService.batchMutate(
                "batch-doc",
                List.of(
                        new DocService.BatchOpInput("set_cell", Map.of("sheetId", sheetId, "nodeId", nodeA, "col", "owner", "value", "Alice")),
                        new DocService.BatchOpInput("set_cell", Map.of("sheetId", sheetId, "nodeId", nodeB, "col", "status", "value", "BogusStatus"))
                ),
                false,
                3L,
                "mcp:test"
        );
        assertThat(batchOk.revision()).isEqualTo(4L);
        assertThat(batchOk.warnings()).hasSize(1);
        assertThat(batchOk.warnings().getFirst().opIndex()).isEqualTo(1);
        assertThat(broadcaster.sent).hasSize(2);

        // Batch failing at index 1 rolls back index 0 and broadcasts nothing
        broadcaster.sent.clear();
        assertThatThrownBy(() -> docService.batchMutate(
                "batch-doc",
                List.of(
                        new DocService.BatchOpInput("set_cell", Map.of("sheetId", sheetId, "nodeId", nodeA, "col", "owner", "value", "SHOULD_ROLLBACK")),
                        new DocService.BatchOpInput("move_node", Map.of("sheetId", sheetId, "nodeId", "does-not-exist", "parentId", nodeA))
                ),
                false,
                4L,
                "mcp:test"
        ))
                .isInstanceOf(DocServiceException.class)
                .satisfies(e -> {
                    DocServiceException ex = (DocServiceException) e;
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.BATCH_FAILED);
                    assertThat(ex.getDetails().get("failedIndex")).isEqualTo(1);
                });
        assertThat(broadcaster.sent).isEmpty();
        var summaryAfterRollback = docService.getDocumentSummary("batch-doc");
        assertThat(summaryAfterRollback.revision()).isEqualTo(4L);
        assertThat(store.loadSnapshot("batch-doc").orElseThrow()).doesNotContain("SHOULD_ROLLBACK");

        // Intra-batch cross-reference is rejected (EC-11)
        var addedSheet = docService.addSheet("batch-doc", "TempSheet", null, 4L, "mcp:test");
        String tempSheetId = (String) addedSheet.data().get("sheetId");
        var colCheck = docService.insertNode("batch-doc", tempSheetId, "Host", null, null, null, false, 5L, "mcp:test");
        String hostNodeId = (String) colCheck.data().get("nodeId");

        // Independent batch ops targeting pre-existing IDs succeed atomically
        docService.batchMutate(
                "batch-doc",
                List.of(
                        new DocService.BatchOpInput("add_sheet", Map.of("name", "BrandNew")),
                        new DocService.BatchOpInput("insert_node", Map.of("sheetId", tempSheetId, "name", "Child", "parentId", hostNodeId)),
                        new DocService.BatchOpInput("set_cell", Map.of("sheetId", tempSheetId, "nodeId", hostNodeId, "col", "owner", "value", "Ok"))
                ),
                false,
                6L,
                "mcp:test"
        );

        // Trying to reference a newly-created column key or non-existent ID fails atomically
        assertThatThrownBy(() -> docService.batchMutate(
                "batch-doc",
                List.of(
                        new DocService.BatchOpInput("add_column", Map.of("sheetId", tempSheetId, "label", "TempCol")),
                        new DocService.BatchOpInput("set_cell", Map.of("sheetId", tempSheetId, "nodeId", hostNodeId, "col", "col_placeholder", "value", "x"))
                ),
                false,
                7L,
                "mcp:test"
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
        var created = docService.createDocument("tree-doc", "Tree", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        String root = (String) docService.insertNode("tree-doc", sheetId, "Root", null, null, null, false, null, "mcp:test").data().get("nodeId");
        String child = (String) docService.insertNode("tree-doc", sheetId, "Child", root, null, null, false, null, "mcp:test").data().get("nodeId");
        String grand = (String) docService.insertNode("tree-doc", sheetId, "Grand", child, null, null, false, null, "mcp:test").data().get("nodeId");

        // cascade=false default orphanPolicy='reject' rejects
        assertThatThrownBy(() -> docService.deleteNode("tree-doc", sheetId, child, false, null, null, "mcp:test"))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);

        // cascade=false orphanPolicy='reparent' reparents grand to root and deletes child
        var rep = docService.deleteNode("tree-doc", sheetId, child, false, "reparent", null, "mcp:test");
        assertThat(rep.data().get("reparentedChildIds")).isEqualTo(List.of(grand));
        assertThat(rep.data().get("deletedNodeIds")).isEqualTo(List.of(child));

        // Cascade delete root removes both root and grand
        var casc = docService.deleteNode("tree-doc", sheetId, root, true, null, null, "mcp:test");
        assertThat((List<?>) casc.data().get("deletedNodeIds")).hasSize(2);

        // Protected 'name' column cannot be removed
        assertThatThrownBy(() -> docService.removeColumn("tree-doc", sheetId, "name", false, null, "mcp:test"))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.PROTECTED_COLUMN);
    }

    @Test
    void concurrentMcpAndWsMutationsSerializeSafelyWithNoLostUpdates() throws Exception {
        var created = docService.createDocument("conc-doc", "Conc", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    start.await();
                    if (idx % 2 == 0) {
                        docService.insertNode("conc-doc", sheetId, "MCP-" + idx, null, null, null, false, null, "mcp:worker");
                    } else {
                        String payload = "{\"op\":\"INSERT_NODE\",\"sheetId\":\"" + sheetId + "\",\"node\":{\"id\":\"ws-" + idx + "\",\"parentId\":null,\"name\":\"WS-" + idx + "\"}}";
                        JsonNode msg = mapper.readTree(payload);
                        docService.handleWsOperation("conc-doc", "sess-" + idx, msg, payload);
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertThat(done.await(15, TimeUnit.SECONDS)).isTrue();
        pool.shutdownNow();

        var summary = docService.getDocumentSummary("conc-doc");
        assertThat(summary.revision()).isEqualTo(1L + threads);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sheets = (List<Map<String, Object>>) summary.data().get("sheets");
        assertThat(sheets.getFirst().get("nodeCount")).isEqualTo(threads);
    }

    @Test
    void payloadTooLargeRejectedAndCorruptDocumentSurfaced() {
        var created = docService.createDocument("big-doc", "Big", true, false, "mcp:test");
        String sheetId = (String) created.data().get("sheetId");
        String root = (String) docService.insertNode("big-doc", sheetId, "Root", null, null, null, false, null, "mcp:test").data().get("nodeId");

        String huge = "x".repeat(DocService.MAX_WS_PAYLOAD_BYTES + 100);
        assertThatThrownBy(() -> docService.setCell("big-doc", sheetId, root, "notes", huge, false, null, "mcp:test"))
                .isInstanceOf(DocServiceException.class)
                .extracting(e -> ((DocServiceException) e).getCode())
                .isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE);

        jdbc.update("INSERT INTO documents (id, snapshot_json, updated_at, version) VALUES (?, ?, ?, ?)",
                "corrupt-mcp", "{not-json", 1L, 1L);
        assertThatThrownBy(() -> docService.getDocumentSummary("corrupt-mcp"))
                .isInstanceOf(CorruptDocumentException.class);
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

package com.yggdrasil.web.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yggdrasil.document.engine.DocRoomEngine;
import com.yggdrasil.document.hierarchy.TreeHierarchyAnalyzer;
import com.yggdrasil.document.mutation.sheet.SheetMutationOps;
import com.yggdrasil.document.persistence.SqliteDocStore;
import com.yggdrasil.document.presence.PresenceEmitter;
import com.yggdrasil.document.presence.PresenceFrameFactory;
import com.yggdrasil.document.query.DocQueryService;
import com.yggdrasil.document.state.DocRoomCoordinator;
import com.yggdrasil.document.template.DocTemplateFactory;
import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.CorruptDocumentException;
import com.yggdrasil.error.exception.DocServiceException;
import com.yggdrasil.websocket.broadcast.DocRoomBroadcaster;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DocApiControllerTest {

    @TempDir
    Path tempDir;

    private DocApiController controller;

    @BeforeEach
    void setUp() {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("doc-api-test.sqlite").toAbsolutePath();
        DriverManagerDataSource ds = new DriverManagerDataSource(dbUrl);
        ds.setDriverClassName("org.sqlite.JDBC");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        SqliteDocStore store = new SqliteDocStore(jdbc, tx);
        store.init();

        ObjectMapper mapper = new ObjectMapper();
        DocRoomEngine engine = new DocRoomEngine();
        TreeHierarchyAnalyzer hierarchy = new TreeHierarchyAnalyzer();
        DocTemplateFactory templates = new DocTemplateFactory();
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        var broadcasterProvider = bf.getBeanProvider(DocRoomBroadcaster.class);
        PresenceFrameFactory presenceFrames = new PresenceFrameFactory(mapper);
        PresenceEmitter presenceEmitter = new PresenceEmitter(broadcasterProvider, presenceFrames);
        DocRoomCoordinator coordinator = new DocRoomCoordinator(store, engine, mapper, broadcasterProvider, presenceFrames, presenceEmitter);
        DocQueryService queryService = new DocQueryService(coordinator, store, engine, hierarchy, mapper);
        SheetMutationOps sheetMutationOps = new SheetMutationOps(coordinator, store, engine, templates, mapper);
        controller = new DocApiController(queryService, sheetMutationOps);
    }

    @Test
    void createAndListDocumentsTrimIdAndDefaultColumns() {
        ResponseEntity<Map<String, Object>> response = controller.createDocument(
                new CreateDocumentRequest("  my-roadmap  ", "Plan", null)
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull()
                .containsEntry("docId", "my-roadmap")
                .containsEntry("revision", 1L)
                .containsEntry("url", "/doc/my-roadmap")
                .containsEntry("created", true)
                .containsEntry("sheetName", "Plan")
                .containsEntry("includeDefaultColumns", true);

        Map<String, Object> listed = controller.listDocuments(25, 0);
        assertThat(listed)
                .containsEntry("total", 1)
                .containsEntry("limit", 25)
                .containsEntry("offset", 0)
                .containsEntry("hasMore", false);
        assertThat((List<?>) listed.get("documents")).hasSize(1);
    }

    @Test
    void handleDocServiceExceptionMapsErrorCodesToHttpStatuses() {
        assertThat(controller.handleDocServiceException(new DocServiceException(ErrorCode.INVALID_DOC_ID, "bad id")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(controller.handleDocServiceException(new DocServiceException(ErrorCode.DOC_ALREADY_EXISTS, "exists")).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(controller.handleDocServiceException(new DocServiceException(ErrorCode.DOC_NOT_FOUND, "missing")).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.handleCorruptDocument(new CorruptDocumentException("bad", "corrupt", null)).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }
}

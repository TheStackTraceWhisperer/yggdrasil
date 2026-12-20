package com.yggdrasil.document.persistence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SqliteDocStoreIT {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:sqlite:" + tempDir.resolve("store-it.sqlite").toAbsolutePath());
    }

    @Autowired
    private SqliteDocStore store;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void schemaInitializedWithWalModeTablesAndIndex() {
        String journalMode = jdbc.queryForObject("PRAGMA journal_mode", String.class);
        assertThat(journalMode).isEqualToIgnoringCase("wal");

        List<String> tables = jdbc.queryForList(
                "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('documents','doc_ops')",
                String.class
        );
        assertThat(tables).containsExactlyInAnyOrder("documents", "doc_ops");

        List<String> indexes = jdbc.queryForList(
                "SELECT name FROM sqlite_master WHERE type='index' AND name='idx_doc_ops_doc_id'",
                String.class
        );
        assertThat(indexes).containsExactly("idx_doc_ops_doc_id");
    }

    @Test
    void saveSnapshotAndAppendOpInsertsUpdatesAndLogsOps() {
        assertThat(store.loadSnapshot("missing-doc")).isEmpty();

        store.saveSnapshotAndAppendOp("it-doc", "{\"sheets\":[{\"id\":\"s1\"}]}", "{\"op\":\"INIT_SEED\"}");
        assertThat(store.loadSnapshot("it-doc")).contains("{\"sheets\":[{\"id\":\"s1\"}]}");

        store.saveSnapshotAndAppendOp("it-doc", "{\"sheets\":[{\"id\":\"s1\",\"name\":\"Updated\"}]}", "{\"op\":\"RENAME_SHEET\"}");
        assertThat(store.loadSnapshot("it-doc")).contains("{\"sheets\":[{\"id\":\"s1\",\"name\":\"Updated\"}]}");

        List<Map<String, Object>> ops = jdbc.queryForList(
                "SELECT seq, doc_id, payload_json FROM doc_ops WHERE doc_id = ? ORDER BY seq",
                "it-doc"
        );
        assertThat(ops).hasSize(2);
        assertThat(ops.get(0).get("payload_json")).isEqualTo("{\"op\":\"INIT_SEED\"}");
        assertThat(ops.get(1).get("payload_json")).isEqualTo("{\"op\":\"RENAME_SHEET\"}");
        Number seq0 = java.util.Objects.requireNonNull((Number) ops.get(0).get("seq"), "seq[0]");
        Number seq1 = java.util.Objects.requireNonNull((Number) ops.get(1).get("seq"), "seq[1]");
        assertThat(seq1.longValue()).isGreaterThan(seq0.longValue());
    }
}

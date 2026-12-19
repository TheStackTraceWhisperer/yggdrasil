package com.treegrid.collab;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class SqliteDocStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate txTemplate;

    public SqliteDocStore(JdbcTemplate jdbc, TransactionTemplate txTemplate) {
        this.jdbc = jdbc;
        this.txTemplate = txTemplate;
    }

    @PostConstruct
    public void init() {
        jdbc.execute("PRAGMA journal_mode=WAL");
        jdbc.execute("PRAGMA synchronous=NORMAL");
        jdbc.execute("PRAGMA busy_timeout=5000");
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS documents (" +
                        "  id TEXT PRIMARY KEY," +
                        "  snapshot_json TEXT NOT NULL," +
                        "  updated_at INTEGER NOT NULL" +
                        ")"
        );
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS doc_ops (" +
                        "  seq INTEGER PRIMARY KEY AUTOINCREMENT," +
                        "  doc_id TEXT NOT NULL," +
                        "  payload_json TEXT NOT NULL," +
                        "  ts INTEGER NOT NULL" +
                        ")"
        );
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_doc_ops_doc_id ON doc_ops(doc_id)");
    }

    public Optional<String> loadSnapshot(String docId) {
        List<String> rows = jdbc.query(
                "SELECT snapshot_json FROM documents WHERE id = ?",
                (rs, rowNum) -> rs.getString("snapshot_json"),
                docId
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void saveSnapshotAndAppendOp(String docId, String snapshotJson, String opPayloadJson) {
        long now = Instant.now().toEpochMilli();
        txTemplate.executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO documents (id, snapshot_json, updated_at) VALUES (?, ?, ?) " +
                            "ON CONFLICT(id) DO UPDATE SET snapshot_json = excluded.snapshot_json, updated_at = excluded.updated_at",
                    docId, snapshotJson, now
            );
            jdbc.update(
                    "INSERT INTO doc_ops (doc_id, payload_json, ts) VALUES (?, ?, ?)",
                    docId, opPayloadJson, now
            );
        });
    }
}
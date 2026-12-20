package com.yggdrasil.document.persistence;

import com.yggdrasil.error.code.ErrorCode;
import com.yggdrasil.error.exception.DocServiceException;
import jakarta.annotation.PostConstruct;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Repository
public class SqliteDocStore {
    public record DocumentRecord(String docId, String snapshotJson, long updatedAt, long revision) {}

    public record OpHistoryRow(long seq, String docId, String payloadJson, long ts, String actor, String source) {}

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
                        "  updated_at INTEGER NOT NULL," +
                        "  version INTEGER NOT NULL DEFAULT 1" +
                        ")"
        );
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS doc_ops (" +
                        "  seq INTEGER PRIMARY KEY AUTOINCREMENT," +
                        "  doc_id TEXT NOT NULL," +
                        "  payload_json TEXT NOT NULL," +
                        "  ts INTEGER NOT NULL," +
                        "  actor TEXT," +
                        "  source TEXT" +
                        ")"
        );
        applyAdditiveMigrations();
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_doc_ops_doc_id ON doc_ops(doc_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_doc_ops_doc_seq ON doc_ops(doc_id, seq DESC)");
    }

    private void applyAdditiveMigrations() {
        Set<String> docCols = getTableColumns("documents");
        if (!docCols.contains("version")) {
            jdbc.execute("ALTER TABLE documents ADD COLUMN version INTEGER NOT NULL DEFAULT 1");
        }
        Set<String> opCols = getTableColumns("doc_ops");
        if (!opCols.contains("actor")) {
            jdbc.execute("ALTER TABLE doc_ops ADD COLUMN actor TEXT");
        }
        if (!opCols.contains("source")) {
            jdbc.execute("ALTER TABLE doc_ops ADD COLUMN source TEXT");
        }
    }

    private Set<String> getTableColumns(String tableName) {
        Set<String> cols = new HashSet<>();
        jdbc.query("PRAGMA table_info(" + tableName + ")", rs -> {
            cols.add(rs.getString("name"));
        });
        return cols;
    }

    public Optional<String> loadSnapshot(String docId) {
        return loadDocument(docId).map(DocumentRecord::snapshotJson);
    }

    public Optional<DocumentRecord> loadDocument(String docId) {
        try {
            List<DocumentRecord> rows = jdbc.query(
                    "SELECT id, snapshot_json, updated_at, version FROM documents WHERE id = ?",
                    (rs, rowNum) -> new DocumentRecord(
                            rs.getString("id"),
                            rs.getString("snapshot_json"),
                            rs.getLong("updated_at"),
                            rs.getLong("version")
                    ),
                    docId
            );
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
        } catch (DataAccessException e) {
            throw translateBusy(e);
        }
    }

    public boolean exists(String docId) {
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM documents WHERE id = ?",
                    Integer.class,
                    docId
            );
            return count != null && count > 0;
        } catch (DataAccessException e) {
            throw translateBusy(e);
        }
    }

    public List<DocumentRecord> listDocuments(int limit, int offset) {
        try {
            return jdbc.query(
                    "SELECT id, snapshot_json, updated_at, version FROM documents " +
                            "ORDER BY updated_at DESC, id ASC LIMIT ? OFFSET ?",
                    (rs, rowNum) -> new DocumentRecord(
                            rs.getString("id"),
                            rs.getString("snapshot_json"),
                            rs.getLong("updated_at"),
                            rs.getLong("version")
                    ),
                    limit,
                    offset
            );
        } catch (DataAccessException e) {
            throw translateBusy(e);
        }
    }

    public int countDocuments() {
        try {
            Integer count = jdbc.queryForObject("SELECT COUNT(1) FROM documents", Integer.class);
            return count == null ? 0 : count;
        } catch (DataAccessException e) {
            throw translateBusy(e);
        }
    }

    public void saveSnapshotAndAppendOp(String docId, String snapshotJson, String opPayloadJson) {
        saveSnapshotAndAppendOps(docId, snapshotJson, List.of(opPayloadJson), null, null);
    }

    public long createDocument(String docId, String snapshotJson, String opPayloadJson, @Nullable String actor, @Nullable String source) {
        long now = Instant.now().toEpochMilli();
        try {
            Long version = txTemplate.execute(status -> {
                jdbc.update(
                        "INSERT INTO documents (id, snapshot_json, updated_at, version) VALUES (?, ?, ?, 1)",
                        docId, snapshotJson, now
                );
                jdbc.update(
                        "INSERT INTO doc_ops (doc_id, payload_json, ts, actor, source) VALUES (?, ?, ?, ?, ?)",
                        docId, opPayloadJson, now, actor, source
                );
                return 1L;
            });
            return version == null ? 1L : version;
        } catch (DataAccessException e) {
            throw translateBusy(e);
        }
    }

    public long saveSnapshotAndAppendOps(
            String docId,
            String snapshotJson,
            List<String> opPayloadsJson,
            @Nullable String actor,
            @Nullable String source
    ) {
        long now = Instant.now().toEpochMilli();
        try {
            Long version = txTemplate.execute(status -> {
                jdbc.update(
                        "INSERT INTO documents (id, snapshot_json, updated_at, version) VALUES (?, ?, ?, 1) " +
                                "ON CONFLICT(id) DO UPDATE SET " +
                                "snapshot_json = excluded.snapshot_json, " +
                                "updated_at = excluded.updated_at, " +
                                "version = documents.version + 1",
                        docId, snapshotJson, now
                );
                Long newVersion = jdbc.queryForObject(
                        "SELECT version FROM documents WHERE id = ?",
                        Long.class,
                        docId
                );
                for (String opPayload : opPayloadsJson) {
                    jdbc.update(
                            "INSERT INTO doc_ops (doc_id, payload_json, ts, actor, source) VALUES (?, ?, ?, ?, ?)",
                            docId, opPayload, now, actor, source
                    );
                }
                return newVersion == null ? Long.valueOf(1L) : newVersion;
            });
            return version == null ? 1L : version;
        } catch (DataAccessException e) {
            throw translateBusy(e);
        }
    }

    public List<OpHistoryRow> getOpHistory(String docId, int limit, @Nullable Long beforeSeq, @Nullable String sourceFilter) {
        StringBuilder sql = new StringBuilder(
                "SELECT seq, doc_id, payload_json, ts, actor, source FROM doc_ops WHERE doc_id = ?"
        );
        List<Object> params = new ArrayList<>();
        params.add(docId);
        if (beforeSeq != null) {
            sql.append(" AND seq < ?");
            params.add(beforeSeq);
        }
        if (sourceFilter != null && !sourceFilter.isEmpty()) {
            sql.append(" AND source = ?");
            params.add(sourceFilter);
        }
        sql.append(" ORDER BY seq DESC LIMIT ?");
        params.add(limit);

        try {
            return jdbc.query(
                    sql.toString(),
                    (rs, rowNum) -> {
                        String actor = rs.getString("actor");
                        String source = rs.getString("source");
                        return new OpHistoryRow(
                                rs.getLong("seq"),
                                rs.getString("doc_id"),
                                rs.getString("payload_json"),
                                rs.getLong("ts"),
                                actor == null ? "legacy" : actor,
                                source == null ? "unknown" : source
                        );
                    },
                    params.toArray()
            );
        } catch (DataAccessException e) {
            throw translateBusy(e);
        }
    }

    private RuntimeException translateBusy(DataAccessException e) {
        Throwable cursor = e;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx) {
                int code = sqlEx.getErrorCode();
                String msg = sqlEx.getMessage() == null ? "" : sqlEx.getMessage();
                if (code == 5 || code == 6 || msg.contains("SQLITE_BUSY") || msg.contains("database is locked")) {
                    return new DocServiceException(
                            ErrorCode.STORAGE_BUSY,
                            "SQLite database is temporarily busy; please retry.",
                            Map.of("sqliteErrorCode", code),
                            true,
                            "Retry the request after a short backoff."
                    );
                }
            }
            cursor = cursor.getCause();
        }
        return e;
    }
}

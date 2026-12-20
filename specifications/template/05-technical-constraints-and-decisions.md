# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-{{AREA}}-{{NNN}}`, `0.1.0-draft`). *(Rename to `05-technical-constraints-and-poc-delta.md` at Gate 2 if preferred, keeping relative links in `README.md` in sync.)*

---

## 1. Technical Constraints

- **Platform & Runtime:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC (no WebFlux), Maven (`pom.xml`).
- **Database:** Embedded SQLite WAL (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`, `busy_timeout=5000`).
- **Frontend:** Single-file vanilla HTML/CSS/JS (`src/main/resources/static/index.html`) — zero build step.
- **Limits:** WebSocket frame buffer `2 MB` (`MAX_WS_BUFFER_BYTES`), send timeout `5000 ms`, MCP resource cap `1 MB`.
- **Backward Compatibility:** {{EXPLICIT_CONTRACT_WITH_EXISTING_WS_OPS_MCP_TOOLS_AND_LOCAL_UI_STATE}}

---

## 2. Design / Trade-Off Matrix *(Remove if no competing options exist)*

| Concern / Option | Option A | Option B | Recommendation / Status |
| :--- | :--- | :--- | :--- |
| **{{CONCERN_1}}** | {{PROS_CONS}} | {{PROS_CONS}} | Open (`D1`) \| Selected (`D1`) |
| **{{CONCERN_2}}** | {{PROS_CONS}} | {{PROS_CONS}} | Open (`D2`) \| Selected (`D2`) |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State | Target State | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. {{LAYER_1}}** | {{CURRENT}} | {{TARGET}} | {{FILES}} | Trivial \| Small \| Medium \| Large |
| **2. {{LAYER_2}}** | {{CURRENT}} | {{TARGET}} | {{FILES}} | Trivial \| Small \| Medium \| Large |
| **3. Testing** | {{CURRENT_TEST_COVERAGE}} | {{NEW_UNIT_IT_AND_LIVE_TESTS}} | {{TEST_FILES}} | Small \| Medium |

---

## 4. Additive Schema / Wire Changes *(Remove if none)*

Document any idempotent SQLite migrations or optional JSON fields added to `documents.snapshot_json`, `doc_ops`, or WS frames. Existing rows **must** stay readable without manual migration.

```sql
-- Example additive migration (checked via PRAGMA table_info first):
-- ALTER TABLE ... ADD COLUMN ...;
```

---

## 5. Phased Implementation Roadmap

### Phase 1 — {{MVP_SLICE_TITLE}}
1. {{STEP_1}}
2. {{STEP_2}}
3. {{TESTS_AND_VERIFICATION}}

### Phase 2 — {{SECOND_SLICE_TITLE}}
1. {{STEP_1}}
2. {{STEP_2}}

### Phase 3 — {{HARDENING_AND_POLISH_TITLE}}
1. {{STEP_1}}
2. {{STEP_2}}

---

## 6. Architectural & Grooming Decisions Checklist

Track unresolved design choices as `[ ] Open` during grooming, then flip to `[x] **D<N> — Title (Decided):** ...` before passing Gate 2.

- [ ] **D1 — {{DECISION_TITLE}}:** {{OPTIONS_AND_QUESTION}}
- [ ] **D2 — {{DECISION_TITLE}}:** {{OPTIONS_AND_QUESTION}}
- [ ] **D3 — {{DECISION_TITLE}}:** {{OPTIONS_AND_QUESTION}}

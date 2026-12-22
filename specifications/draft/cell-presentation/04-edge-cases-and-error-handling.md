# 04 — Edge Cases & Error Handling

> **Status:** Draft — Grooming (`SPEC-UI-CELL-001`, `0.1.0-draft`). Exact responses for choices marked `D1`–`D5` will be finalized during grooming. *(Migrated and expanded from `SPEC-CDT-001` `EC-CDT-24`–`EC-CDT-26`.)*

---

## 1. Error & Validation Contract

This specification reuses the canonical error contract from [`SPEC-MCP-001`](../../completed/mcp-integration/04-edge-cases-and-error-handling.md):

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `INVALID_ARGUMENT` | Tool (`isError`) + inline UI error | No | Unknown `badgeStyle`, `optionColors` token, `iconDisplay`, or `viewMask` *(if shared per `D5`)*; raw `<svg>`, HTML, URL, or script payload inside `optionIcons`. |

- **Graceful browser fallback:** If an already-persisted snapshot contains an unrecognized/deprecated icon slug (e.g., after an icon registry rename), the browser degrades silently to `"label-only"` without rendering broken boxes or internal slug text.
- **No cell write rejection:** Presentation metadata never causes `SCHEMA_VALIDATION_FAILED` on cell values.

---

## 2. Edge Case Matrix (`EC-CELL-01`–`EC-CELL-08`)

### Category A: Lozenges & Theme Palette Compatibility

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Proposed Draft Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CELL-01** | **Legacy `status` / `env` columns omit explicit `badgeStyle` or `optionColors`** | Hardcoded branches in `index.html:5254–5272, 5900–5920` currently drive their look. | Preserve default lozenge/color fallbacks for legacy `status` and `env` keys when schema omits explicit styling **and** `type` remains `"enum"` (stop applying badge chrome if changed to `"freeform"`). | Existing docs stay visually identical with zero migration. |
| **EC-CELL-02** | **Invalid `badgeStyle`, `optionColors`, `iconDisplay`, or `viewMask` token saved** | No server-side validation exists for presentation fields. | Validate every presentation field against its strict allowlist in `SchemaConfigValidator`. | `INVALID_ARGUMENT` (and inline UI error). |
| **EC-CELL-03** | **Uncolored enum options & stale/unlisted cell values** | Random color assignment would flicker across reloads; unlisted values need neutral fallback. | If auto-palette assignment is enabled (`D2`), derive it deterministically (e.g., stable hash or option index across `SPEC-UI-THEME-001` `--palette-*` tokens). Render stale/unlisted values with neutral style (`slate`) + amber warning dot. | Deterministic colors; clear warning indicator for unlisted values. |

### Category B: Icons & Fontmoji Safety & Accessibility

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Proposed Draft Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CELL-04** | **Unknown/deprecated icon slug or malicious raw `<svg>` / HTML / URL in `optionIcons`** | No icon registry or validation exists. | Reject raw `<svg>`, HTML tags, URLs (`http:`, `javascript:`, `data:`), or strings outside allowlisted slugs / single-grapheme Unicode fontmoji on schema write. Gracefully degrade unknown persisted slugs to `"label-only"` at render time. | `INVALID_ARGUMENT` on write; safe plain label fallback on read. |
| **EC-CELL-05** | **`icon-only` accessibility, search, copy, CSV export & MCP stability** | Pure icon rendering hides text from screen readers and could leak markup if serialized carelessly. | Require `icon-only` cells to expose the canonical option label via `aria-label` and hover tooltip (`title`). Keep filtering, sorting, search, CSV export, and MCP reads/writes strictly on the canonical option string (never SVG/HTML markup). | Accessible glyphs with intact canonical data everywhere. |

### Category C: Visual-Only View Masking

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Proposed Draft Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CELL-06** | **Blank cells or short strings (`"123"` in `last4`, `"a@b.co"` in partial email mask)** | Naive masking could draw fake dots on empty cells or reveal the entire string in `last4`. | Keep blank/missing cells visually blank (no mask placeholder). Fully mask values shorter than 4 chars in `last4` (and 1-char email local-parts) rather than leaking the full value. | Consistent visual masking with zero accidental short-value leaks. |
| **EC-CELL-07** | **Reveal UX, `editingCell`, tooltips, filter popover, CSV export, and false-security risk** | Users may misunderstand visual masking as encryption or wonder why tooltips/filters show raw text. | Local reveal operates strictly in browser memory (zero WS/MCP ops; respects `editingCell` without tearing down inputs). Clearly label the control **display-only (not encrypted / not masked in storage or MCP)**. Finalize filter popover / tooltip / CSV visibility behavior in `D5`. | Honest visual-only UX with zero misleading security claims. |

### Category D: Layout & Cross-Spec Harmony

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Proposed Draft Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CELL-08** | **Narrow/resized columns (`SPEC-TVM-001`), multi-chip `+N` overflow, and Light/High-Contrast themes (`SPEC-UI-THEME-001`)** | Hardcoded dark badge colors lose contrast on light/high-contrast themes; overflowing icons/pills clip awkwardly. | Resolve all colors via `--palette-*-{fg,bg,border}` and `currentColor`; coordinate multi-chip `+N` overflow and tall-row wrapping with [`SPEC-CDT-001`](../expanded-column-data-types/04-edge-cases-and-error-handling.md) `EC-CDT-22` and [`SPEC-TVM-001`](../../completed/table-view-model/04-edge-cases-and-error-handling.md) `EC-TVM-14`. | Legible lozenges, icons, and masks across every width and theme. |

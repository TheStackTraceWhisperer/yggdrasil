package com.yggdrasil.web.api;

import com.yggdrasil.document.model.result.ServiceResult;
import com.yggdrasil.document.mutation.sheet.SheetMutationOps;
import com.yggdrasil.document.query.DocQueryService;
import com.yggdrasil.error.exception.CorruptDocumentException;
import com.yggdrasil.error.exception.DocServiceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * REST endpoints backing the document index page ({@code /}).
 */
@RestController
@RequestMapping("/api/documents")
public class DocApiController {
    private final DocQueryService docQueryService;
    private final SheetMutationOps sheetMutationOps;

    public DocApiController(DocQueryService docQueryService, SheetMutationOps sheetMutationOps) {
        this.docQueryService = docQueryService;
        this.sheetMutationOps = sheetMutationOps;
    }

    @GetMapping
    public Map<String, Object> listDocuments(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset
    ) {
        return docQueryService.listDocuments(limit, offset);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createDocument(@RequestBody CreateDocumentRequest request) {
        String rawDocId = request.docId();
        String docId = rawDocId == null ? "" : rawDocId.trim();
        Boolean includeDefaultCols = request.includeDefaultColumns();
        boolean includeDefaults = includeDefaultCols == null || includeDefaultCols;
        ServiceResult result = sheetMutationOps.createDocument(
                docId,
                request.initialSheetName(),
                includeDefaults,
                false,
                "web-ui"
        );
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("docId", result.docId());
        body.put("revision", result.revision());
        body.put("url", "/doc/" + UriUtils.encodePathSegment(result.docId(), StandardCharsets.UTF_8));
        body.putAll(result.data());
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    @ExceptionHandler(DocServiceException.class)
    public ResponseEntity<Map<String, Object>> handleDocServiceException(DocServiceException ex) {
        HttpStatus status = switch (ex.getCode()) {
            case INVALID_ARGUMENT, INVALID_DOC_ID -> HttpStatus.BAD_REQUEST;
            case DOC_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case DOC_ALREADY_EXISTS -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", ex.getCode().name());
        body.put("message", ex.getMessage());
        if (ex.getSuggestion() != null) {
            body.put("suggestion", ex.getSuggestion());
        }
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(CorruptDocumentException.class)
    public ResponseEntity<Map<String, Object>> handleCorruptDocument(CorruptDocumentException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "CORRUPT_DOCUMENT");
        body.put("message", ex.getMessage() == null ? "Document snapshot is corrupt." : ex.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }
}

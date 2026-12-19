package com.treegrid.collab.error.exception;

import com.treegrid.collab.error.code.ErrorCode;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Domain exception mapped to MCP tool error envelopes ({@code isError: true}).
 */
public class DocServiceException extends RuntimeException {
    private final ErrorCode code;
    private final Map<String, Object> details;
    private final boolean retryable;
    private final String suggestion;

    public DocServiceException(ErrorCode code, String message) {
        this(code, message, Map.of(), code.isDefaultRetryable(), null);
    }

    public DocServiceException(ErrorCode code, String message, Map<String, Object> details, String suggestion) {
        this(code, message, details, code.isDefaultRetryable(), suggestion);
    }

    public DocServiceException(
            ErrorCode code,
            String message,
            Map<String, Object> details,
            boolean retryable,
            String suggestion
    ) {
        super(message);
        this.code = code;
        this.details = details == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(details));
        this.retryable = retryable;
        this.suggestion = suggestion;
    }

    public ErrorCode getCode() {
        return code;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public String getSuggestion() {
        return suggestion;
    }
}

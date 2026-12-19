package com.treegrid.collab.error.exception;
/**
 * Thrown when persisted {@code documents.snapshot_json} cannot be parsed as a valid JSON object.
 * Never swallowed into empty state so corrupt rows cannot be silently overwritten (EC-24).
 */
public class CorruptDocumentException extends RuntimeException {
    private final String docId;

    public CorruptDocumentException(String docId, String message, Throwable cause) {
        super(message, cause);
        this.docId = docId;
    }

    public String getDocId() {
        return docId;
    }
}

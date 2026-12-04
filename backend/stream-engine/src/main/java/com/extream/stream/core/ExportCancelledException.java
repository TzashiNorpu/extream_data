package com.extream.stream.core;

/**
 * Internal flow-control exception thrown when client disconnects or cancels an active streaming export.
 */
public class ExportCancelledException extends RuntimeException {

    public ExportCancelledException(String message) {
        super(message, null, false, false);
    }

    public ExportCancelledException(String message, Throwable cause) {
        super(message, cause);
    }
}

package com.codetrailforgeai.exception;

import java.io.IOException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Central translation of exceptions from {@link com.codetrailforgeai.controller.RepoController} into JSON error responses.
 *
 * <p>Every body has the shape {@code {"error": "<message>"}}, as before. Messages are either written by the
 * application for the client or fixed text; raw exception messages from I/O, the AI provider or the framework
 * are never returned. Unexpected failures are logged with the exception class only (no stack trace, message,
 * prompt, path or repository content) and answered with a generic 500.
 *
 * <p>Stateless and thread-safe.
 */
@RestControllerAdvice
public class ApiExceptionHandler {
    /** Logger for unexpected failures. */
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** Creates the stateless handler; Spring instantiates it as a controller advice. */
    public ApiExceptionHandler() {
    }

    /**
     * Maps invalid input, such as a blank question or an unindexed repository, to HTTP 400.
     *
     * @param ex the validation failure; its message is written by this application and is returned to the client
     * @return a 400 response with an {@code error} message
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> invalid(IllegalArgumentException ex) {
        return body(HttpStatus.BAD_REQUEST, ex.getMessage() == null ? "Invalid request" : ex.getMessage());
    }

    /**
     * Maps filesystem failures to HTTP 400 with a generic message; the underlying cause is not exposed.
     *
     * @param ex the I/O failure; only its class is logged
     * @return a 400 response with an {@code error} message
     */
    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, String>> unreadableFolder(IOException ex) {
        log.warn("Repository folder could not be read: {}", ex.getClass().getSimpleName());
        return body(HttpStatus.BAD_REQUEST, "Repository folder could not be read. Verify the path and permissions.");
    }

    /**
     * Maps an unparseable or missing JSON request body to HTTP 400.
     *
     * @param ex the parse failure; its message may quote the input and is therefore not returned
     * @return a 400 response with a fixed message
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> malformedBody(HttpMessageNotReadableException ex) {
        return body(HttpStatus.BAD_REQUEST, "Request body is missing or not valid JSON.");
    }

    /**
     * Catch-all for unexpected failures. Framework exceptions that carry their own status (for example 404 or
     * 405) keep that status; everything else becomes HTTP 500.
     *
     * @param ex the failure; only its class is logged
     * @return a response with a fixed message
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> unexpected(Exception ex) {
        if (ex instanceof ErrorResponse framework) {
            HttpStatus status = HttpStatus.resolve(framework.getStatusCode().value());
            if (status != null && status.is4xxClientError()) {
                return body(status, status.getReasonPhrase());
            }
        }
        log.error("Unexpected failure: {}", ex.getClass().getName());
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error.");
    }

    /**
     * Builds the common error body.
     *
     * @param status  HTTP status
     * @param message client-safe message
     * @return the response entity
     */
    private static ResponseEntity<Map<String, String>> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}

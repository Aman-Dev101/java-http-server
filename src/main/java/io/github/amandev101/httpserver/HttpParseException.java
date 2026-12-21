package io.github.amandev101.httpserver;

/** Thrown when a request is malformed or violates a limit. Carries the status to reply with. */
public class HttpParseException extends Exception {
    private final HttpStatus status;

    public HttpParseException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() { return status; }
}
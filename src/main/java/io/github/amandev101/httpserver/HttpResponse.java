package io.github.amandev101.httpserver;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Builds an HTTP/1.1 response and writes it to a stream. */
public final class HttpResponse {

    private static final DateTimeFormatter HTTP_DATE =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
                    .withZone(ZoneOffset.UTC);

    private final HttpStatus status;
    private final Map<String, String> headers = new LinkedHashMap<>();
    private byte[] body = new byte[0];

    public HttpResponse(HttpStatus status) {
        this.status = Objects.requireNonNull(status);
    }

    // ---------- convenient factories ----------

    public static HttpResponse text(HttpStatus status, String text) {
        return new HttpResponse(status).body(text, "text/plain; charset=utf-8");
    }

    public static HttpResponse json(HttpStatus status, String json) {
        return new HttpResponse(status).body(json, "application/json; charset=utf-8");
    }

    /** A plain-text error page such as "404 Not Found". */
    public static HttpResponse error(HttpStatus status) {
        return text(status, status.code() + " " + status.reason() + "\n");
    }

    // ---------- builder methods ----------

    public HttpResponse header(String name, String value) {
        requireSafe(name);
        requireSafe(value);
        if (name.equalsIgnoreCase("Content-Length") || name.equalsIgnoreCase("Connection")) {
            throw new IllegalArgumentException(name + " is set automatically");
        }
        headers.put(name, value);
        return this;
    }

    public HttpResponse body(byte[] body) {
        this.body = Objects.requireNonNull(body);
        return this;
    }

    public HttpResponse body(String text, String contentType) {
        header("Content-Type", contentType);
        return body(text.getBytes(StandardCharsets.UTF_8));
    }

    public HttpStatus status() { return status; }
    public String getHeader(String name) { return headers.get(name); }

    public byte[] bodyBytes() { return body.clone(); }

    // ---------- writing ----------

    /**
     * @param keepAlive   value for the Connection header
     * @param includeBody false for HEAD requests: headers (with the real Content-Length) but no body
     */
    public void writeTo(OutputStream out, boolean keepAlive, boolean includeBody) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status.code()).append(' ').append(status.reason()).append("\r\n");
        headers.forEach((k, v) -> head.append(k).append(": ").append(v).append("\r\n"));
        head.append("Date: ").append(HTTP_DATE.format(Instant.now())).append("\r\n");
        head.append("Server: java-http-server\r\n");
        head.append("Content-Length: ").append(body.length).append("\r\n");
        head.append("Connection: ").append(keepAlive ? "keep-alive" : "close").append("\r\n");
        head.append("\r\n");

        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (includeBody) {
            out.write(body);
        }
        out.flush();
    }

    /** Blocks header injection: a CR or LF in a value would let an attacker forge extra headers. */
    private static void requireSafe(String s) {
        if (s == null || s.indexOf('\r') >= 0 || s.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Illegal header text");
        }
    }
}
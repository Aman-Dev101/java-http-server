package io.github.amandev101.httpserver;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * An immutable, parsed HTTP request.
 * Header lookups are case-insensitive: header("content-type") == header("Content-Type").
 */
public record HttpRequest(
        String method,
        String path,
        Map<String, String> queryParams,
        String version,
        Map<String, String> headers,
        byte[] body) {

    public String header(String name) {
        return headers.get(name);
    }

    public String bodyAsString() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /** HTTP/1.1 defaults to keep-alive; HTTP/1.0 defaults to close. */
    public boolean keepAlive() {
        String connection = headers.get("Connection");
        boolean close = false;
        boolean keepAlive = false;
        if (connection != null) {
            for (String token : connection.split(",")) {
                String t = token.trim().toLowerCase();
                if (t.equals("close")) close = true;
                if (t.equals("keep-alive")) keepAlive = true;
            }
        }
        if (close) return false;
        return version.equals("HTTP/1.1") || keepAlive;
    }
}

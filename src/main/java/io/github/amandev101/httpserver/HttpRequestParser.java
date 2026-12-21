package io.github.amandev101.httpserver;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Parses HTTP/1.1 requests from a byte stream.
 *
 * Two design points:
 *  1. It reads byte by byte with hard limits, so a malicious client cannot make us
 *     buffer unlimited data (unlike BufferedReader.readLine, which has no limit).
 *  2. It reads exactly one request and never over-reads, so the same stream can be
 *     reused for the next request on a keep-alive connection. Pass a BufferedInputStream.
 */
public final class HttpRequestParser {

    public static final int DEFAULT_MAX_REQUEST_LINE_BYTES = 8 * 1024;
    public static final int DEFAULT_MAX_HEADER_BYTES = 16 * 1024;
    public static final int DEFAULT_MAX_BODY_BYTES = 1024 * 1024;

    private final int maxRequestLineBytes;
    private final int maxHeaderBytes;
    private final int maxBodyBytes;

    public HttpRequestParser() {
        this(DEFAULT_MAX_REQUEST_LINE_BYTES, DEFAULT_MAX_HEADER_BYTES, DEFAULT_MAX_BODY_BYTES);
    }

    public HttpRequestParser(int maxRequestLineBytes, int maxHeaderBytes, int maxBodyBytes) {
        this.maxRequestLineBytes = maxRequestLineBytes;
        this.maxHeaderBytes = maxHeaderBytes;
        this.maxBodyBytes = maxBodyBytes;
    }

    /**
     * @return the parsed request, or null if the client closed the connection
     *         cleanly before sending anything (normal at the end of a keep-alive session).
     * @throws HttpParseException for malformed or oversized requests
     * @throws IOException        for I/O problems, including SocketTimeoutException
     */
    public HttpRequest parse(InputStream in) throws IOException, HttpParseException {
        String requestLine = readLine(in, maxRequestLineBytes, HttpStatus.URI_TOO_LONG);
        if (requestLine == null) {
            return null;
        }

        String[] parts = requestLine.split(" ", -1);
        if (parts.length != 3) {
            throw bad("Malformed request line");
        }
        String method = parts[0];
        String target = parts[1];
        String version = parts[2];

        if (!method.matches("[A-Z]+")) {
            throw bad("Invalid method");
        }
        if (!version.equals("HTTP/1.1") && !version.equals("HTTP/1.0")) {
            throw bad("Unsupported HTTP version");
        }
        if (!target.startsWith("/")) {
            throw bad("Request target must start with /");
        }

        int q = target.indexOf('?');
        String rawPath = q < 0 ? target : target.substring(0, q);
        String rawQuery = q < 0 ? "" : target.substring(q + 1);

        String path = decodePath(rawPath);
        Map<String, String> query = parseQuery(rawQuery);
        Map<String, String> headers = readHeaders(in);
        byte[] body = readBody(in, headers);

        return new HttpRequest(method, path, Collections.unmodifiableMap(query),
                version, Collections.unmodifiableMap(headers), body);
    }

    // ---------- request target ----------

    private static String decodePath(String rawPath) throws HttpParseException {
        try {
            // In a path, '+' is a literal plus (not a space), so protect it from URLDecoder.
            String decoded = URLDecoder.decode(rawPath.replace("+", "%2B"), StandardCharsets.UTF_8);
            if (decoded.indexOf('\0') >= 0) {
                throw bad("Null byte in path");
            }
            return decoded;
        } catch (IllegalArgumentException e) {
            throw bad("Invalid percent-encoding in path");
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) throws HttpParseException {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQuery.isEmpty()) {
            return params;
        }
        try {
            for (String pair : rawQuery.split("&")) {
                if (pair.isEmpty()) continue;
                int eq = pair.indexOf('=');
                String key = eq < 0 ? pair : pair.substring(0, eq);
                String value = eq < 0 ? "" : pair.substring(eq + 1);
                // In a query string, '+' means space.
                params.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                           URLDecoder.decode(value, StandardCharsets.UTF_8));
            }
        } catch (IllegalArgumentException e) {
            throw bad("Invalid percent-encoding in query");
        }
        return params;
    }

    // ---------- headers and body ----------

    private Map<String, String> readHeaders(InputStream in) throws IOException, HttpParseException {
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        int remaining = maxHeaderBytes;

        while (true) {
            String line = readLine(in, remaining, HttpStatus.HEADER_FIELDS_TOO_LARGE);
            if (line == null) {
                throw bad("Unexpected end of stream in headers");
            }
            if (line.isEmpty()) {
                return headers; // blank line = end of headers
            }
            remaining -= line.length() + 2;
            if (remaining < 0) {
                throw new HttpParseException(HttpStatus.HEADER_FIELDS_TOO_LARGE, "Headers too large");
            }

            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw bad("Malformed header line");
            }
            String name = line.substring(0, colon);
            if (!name.equals(name.trim()) || name.indexOf(' ') >= 0) {
                throw bad("Whitespace in header name");
            }
            String value = line.substring(colon + 1).trim();
            headers.merge(name, value, (a, b) -> a + ", " + b);
        }
    }

    private byte[] readBody(InputStream in, Map<String, String> headers)
            throws IOException, HttpParseException {
        if (headers.containsKey("Transfer-Encoding")) {
            throw new HttpParseException(HttpStatus.NOT_IMPLEMENTED, "Chunked encoding not supported");
        }
        String contentLength = headers.get("Content-Length");
        if (contentLength == null) {
            return new byte[0];
        }

        long length;
        try {
            length = Long.parseLong(contentLength);
        } catch (NumberFormatException e) {
            throw bad("Invalid Content-Length");
        }
        if (length < 0) {
            throw bad("Negative Content-Length");
        }
        if (length > maxBodyBytes) {
            throw new HttpParseException(HttpStatus.PAYLOAD_TOO_LARGE, "Body too large");
        }

        byte[] body = in.readNBytes((int) length);
        if (body.length < length) {
            throw bad("Body shorter than Content-Length");
        }
        return body;
    }

    // ---------- low-level line reading ----------

    /**
     * Reads one line (ending in \n or \r\n) with a hard byte limit.
     * @return the line without its terminator, or null if the stream ended before any byte.
     */
    private static String readLine(InputStream in, int maxBytes, HttpStatus tooLongStatus)
            throws IOException, HttpParseException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                byte[] bytes = buf.toByteArray();
                int len = bytes.length;
                if (len > 0 && bytes[len - 1] == '\r') {
                    len--;
                }
                return new String(bytes, 0, len, StandardCharsets.ISO_8859_1);
            }
            if (buf.size() >= maxBytes) {
                throw new HttpParseException(tooLongStatus, "Line too long");
            }
            buf.write(b);
        }
        if (buf.size() == 0) {
            return null;
        }
        throw bad("Unexpected end of stream");
    }

    private static HttpParseException bad(String message) {
        return new HttpParseException(HttpStatus.BAD_REQUEST, message);
    }
}
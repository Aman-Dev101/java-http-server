package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HttpResponseTest {

    private static String render(HttpResponse response, boolean keepAlive, boolean includeBody) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.writeTo(out, keepAlive, includeBody);
        return out.toString(StandardCharsets.ISO_8859_1);
    }

    @Test
    void writesStatusLineHeadersAndBody() throws Exception {
        String raw = render(HttpResponse.text(HttpStatus.OK, "hi"), false, true);
        assertTrue(raw.startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(raw.contains("Content-Type: text/plain; charset=utf-8\r\n"));
        assertTrue(raw.contains("Content-Length: 2\r\n"));
        assertTrue(raw.contains("Connection: close\r\n"));
        assertTrue(raw.contains("Date: "));
        assertTrue(raw.endsWith("\r\n\r\nhi"));
    }

    @Test
    void keepAliveSetsConnectionHeader() throws Exception {
        String raw = render(HttpResponse.text(HttpStatus.OK, "hi"), true, true);
        assertTrue(raw.contains("Connection: keep-alive\r\n"));
    }

    @Test
    void headResponseHasLengthButNoBody() throws Exception {
        String raw = render(HttpResponse.text(HttpStatus.OK, "hi"), false, false);
        assertTrue(raw.contains("Content-Length: 2\r\n"));
        assertTrue(raw.endsWith("\r\n\r\n"));
    }

    @Test
    void errorResponseContainsCodeAndReason() throws Exception {
        String raw = render(HttpResponse.error(HttpStatus.NOT_FOUND), false, true);
        assertTrue(raw.startsWith("HTTP/1.1 404 Not Found\r\n"));
        assertTrue(raw.contains("404 Not Found"));
    }

    @Test
    void rejectsHeaderInjection() {
        HttpResponse r = new HttpResponse(HttpStatus.OK);
        assertThrows(IllegalArgumentException.class, () -> r.header("X-Test", "a\r\nSet-Cookie: evil=1"));
    }

    @Test
    void rejectsManualContentLength() {
        HttpResponse r = new HttpResponse(HttpStatus.OK);
        assertThrows(IllegalArgumentException.class, () -> r.header("Content-Length", "5"));
    }
}
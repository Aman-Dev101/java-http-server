package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HttpRequestParserTest {

    private static InputStream stream(String raw) {
        return new ByteArrayInputStream(raw.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static HttpRequest parse(String raw) throws Exception {
        return new HttpRequestParser().parse(stream(raw));
    }

    private static HttpStatus statusOfFailure(HttpRequestParser parser, String raw) {
        HttpParseException e = assertThrows(HttpParseException.class, () -> parser.parse(stream(raw)));
        return e.getStatus();
    }

    @Test
    void parsesSimpleGet() throws Exception {
        HttpRequest r = parse("GET /hello HTTP/1.1\r\nHost: localhost\r\n\r\n");
        assertEquals("GET", r.method());
        assertEquals("/hello", r.path());
        assertEquals("HTTP/1.1", r.version());
        assertEquals("localhost", r.header("Host"));
        assertTrue(r.queryParams().isEmpty());
        assertEquals(0, r.body().length);
    }

    @Test
    void parsesQueryString() throws Exception {
        HttpRequest r = parse("GET /search?q=java+server&page=2&empty=&flag HTTP/1.1\r\n\r\n");
        assertEquals("/search", r.path());
        assertEquals("java server", r.queryParams().get("q"));
        assertEquals("2", r.queryParams().get("page"));
        assertEquals("", r.queryParams().get("empty"));
        assertEquals("", r.queryParams().get("flag"));
    }

    @Test
    void decodesPercentEncodingInPath() throws Exception {
        assertEquals("/a b/café", parse("GET /a%20b/caf%C3%A9 HTTP/1.1\r\n\r\n").path());
        assertEquals("/a+b", parse("GET /a+b HTTP/1.1\r\n\r\n").path());
    }

    @Test
    void headerLookupIsCaseInsensitive() throws Exception {
        HttpRequest r = parse("GET / HTTP/1.1\r\ncontent-type: text/plain\r\n\r\n");
        assertEquals("text/plain", r.header("Content-Type"));
        assertEquals("text/plain", r.header("CONTENT-TYPE"));
    }

    @Test
    void parsesPostBody() throws Exception {
        HttpRequest r = parse("POST /echo HTTP/1.1\r\nContent-Length: 5\r\n\r\nhello");
        assertEquals("POST", r.method());
        assertEquals("hello", r.bodyAsString());
    }

    @Test
    void keepAliveRules() throws Exception {
        assertTrue(parse("GET / HTTP/1.1\r\n\r\n").keepAlive());
        assertFalse(parse("GET / HTTP/1.1\r\nConnection: close\r\n\r\n").keepAlive());
        assertFalse(parse("GET / HTTP/1.0\r\n\r\n").keepAlive());
        assertTrue(parse("GET / HTTP/1.0\r\nConnection: keep-alive\r\n\r\n").keepAlive());
    }

    @Test
    void returnsNullWhenClientClosesBeforeSendingAnything() throws Exception {
        assertNull(parse(""));
    }

    @Test
    void parsesTwoRequestsFromOneStreamWithoutOverReading() throws Exception {
        // This is what keep-alive connections look like on the wire.
        InputStream in = stream(
                "GET /one HTTP/1.1\r\n\r\n"
              + "POST /two HTTP/1.1\r\nContent-Length: 2\r\n\r\nab");
        HttpRequestParser parser = new HttpRequestParser();

        assertEquals("/one", parser.parse(in).path());
        HttpRequest second = parser.parse(in);
        assertEquals("/two", second.path());
        assertEquals("ab", second.bodyAsString());
        assertNull(parser.parse(in));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "GET /\r\n\r\n",                       // missing version
            "GET / HTTP/1.1 extra\r\n\r\n",        // too many parts
            "get / HTTP/1.1\r\n\r\n",              // lowercase method
            "GET hello HTTP/1.1\r\n\r\n",          // target must start with /
            "GET / HTTP/2.0\r\n\r\n",              // unsupported version
            "GET /a%ZZ HTTP/1.1\r\n\r\n",          // bad percent-encoding
            "GET /a%00b HTTP/1.1\r\n\r\n"          // null byte
    })
    void rejectsMalformedRequestLines(String raw) {
        assertEquals(HttpStatus.BAD_REQUEST, statusOfFailure(new HttpRequestParser(), raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "GET / HTTP/1.1\r\nBadHeader\r\n\r\n",      // no colon
            "GET / HTTP/1.1\r\nHost : x\r\n\r\n",       // space before colon
            "GET / HTTP/1.1\r\n folded: x\r\n\r\n",     // obsolete line folding
            "GET / HTTP/1.1\r\nHost: x\r\n"             // stream ends before blank line
    })
    void rejectsMalformedHeaders(String raw) {
        assertEquals(HttpStatus.BAD_REQUEST, statusOfFailure(new HttpRequestParser(), raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "-1", "1.5"})
    void rejectsInvalidContentLength(String value) {
        String raw = "POST / HTTP/1.1\r\nContent-Length: " + value + "\r\n\r\n";
        assertEquals(HttpStatus.BAD_REQUEST, statusOfFailure(new HttpRequestParser(), raw));
    }

    @Test
    void rejectsTruncatedBody() {
        String raw = "POST / HTTP/1.1\r\nContent-Length: 10\r\n\r\nabc";
        assertEquals(HttpStatus.BAD_REQUEST, statusOfFailure(new HttpRequestParser(), raw));
    }

    @Test
    void rejectsChunkedEncoding() {
        String raw = "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n";
        assertEquals(HttpStatus.NOT_IMPLEMENTED, statusOfFailure(new HttpRequestParser(), raw));
    }

    @Test
    void enforcesBodyLimit() {
        HttpRequestParser parser = new HttpRequestParser(8192, 16384, 10);
        String raw = "POST / HTTP/1.1\r\nContent-Length: 11\r\n\r\n01234567890";
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, statusOfFailure(parser, raw));
    }

    @Test
    void enforcesRequestLineLimit() {
        HttpRequestParser parser = new HttpRequestParser(20, 16384, 1024);
        String raw = "GET /" + "a".repeat(50) + " HTTP/1.1\r\n\r\n";
        assertEquals(HttpStatus.URI_TOO_LONG, statusOfFailure(parser, raw));
    }

    @Test
    void enforcesHeaderLimit() {
        HttpRequestParser parser = new HttpRequestParser(8192, 30, 1024);
        String raw = "GET / HTTP/1.1\r\nX-Big: " + "a".repeat(100) + "\r\n\r\n";
        assertEquals(HttpStatus.HEADER_FIELDS_TOO_LARGE, statusOfFailure(parser, raw));
    }
}
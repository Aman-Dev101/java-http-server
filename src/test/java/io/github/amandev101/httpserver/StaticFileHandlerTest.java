package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StaticFileHandlerTest {

    @TempDir Path tempDir;
    private Path site;
    private StaticFileHandler handler;

    @BeforeEach
    void setUp() throws IOException {
        site = Files.createDirectory(tempDir.resolve("site"));
        Files.writeString(site.resolve("index.html"), "<h1>home</h1>");
        Files.writeString(site.resolve("style.css"), "body{}");
        Files.writeString(site.resolve(".env"), "SECRET=1");
        Files.createDirectory(site.resolve("docs"));
        Files.writeString(site.resolve("docs/readme.txt"), "docs");
        Files.createDirectory(site.resolve("empty"));
        Files.writeString(tempDir.resolve("secret.txt"), "TOP SECRET"); // OUTSIDE the site root
        handler = new StaticFileHandler(site);
    }

    private HttpResponse request(String method, String path) throws IOException {
        return handler.handle(new HttpRequest(method, path, Map.of(), "HTTP/1.1", Map.of(), new byte[0]));
    }

    private static String body(HttpResponse r) {
        return new String(r.bodyBytes(), StandardCharsets.UTF_8);
    }

    @Test
    void servesFileWithCorrectMimeType() throws Exception {
        HttpResponse r = request("GET", "/style.css");
        assertEquals(HttpStatus.OK, r.status());
        assertEquals("text/css; charset=utf-8", r.getHeader("Content-Type"));
        assertEquals("nosniff", r.getHeader("X-Content-Type-Options"));
        assertEquals("body{}", body(r));
    }

    @Test
    void servesNestedFile() throws Exception {
        assertEquals("docs", body(request("GET", "/docs/readme.txt")));
    }

    @Test
    void rootServesIndexHtml() throws Exception {
        HttpResponse r = request("GET", "/");
        assertEquals(HttpStatus.OK, r.status());
        assertEquals("<h1>home</h1>", body(r));
    }

    @Test
    void missingFileAndDirectoryWithoutIndexAre404() throws Exception {
        assertEquals(HttpStatus.NOT_FOUND, request("GET", "/nope.txt").status());
        assertEquals(HttpStatus.NOT_FOUND, request("GET", "/empty/").status()); // no directory listing
        assertEquals(HttpStatus.NOT_FOUND, request("GET", "/index.html/extra").status());
    }

    @Test
    void hiddenFilesAreNeverServed() throws Exception {
        assertEquals(HttpStatus.NOT_FOUND, request("GET", "/.env").status());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/../secret.txt",
            "/docs/../../secret.txt",
            "/../site/../secret.txt",
            "/..",
            "//etc/passwd"
    })
    void pathTraversalIsBlocked(String path) throws Exception {
        HttpResponse r = request("GET", path);
        assertEquals(HttpStatus.NOT_FOUND, r.status());
        assertFalse(body(r).contains("TOP SECRET"));
    }

    @Test
    void absolutePathOutsideRootIsBlocked() throws Exception {
        String absolute = "/" + tempDir.resolve("secret.txt");
        assertEquals(HttpStatus.NOT_FOUND, request("GET", absolute).status());
    }

    @Test
    void symlinkPointingOutsideRootIsBlocked() throws Exception {
        try {
            Files.createSymbolicLink(site.resolve("link.txt"), tempDir.resolve("secret.txt"));
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            assumeTrue(false, "Symlinks not available here (on Windows they need special rights)");
        }
        assertEquals(HttpStatus.NOT_FOUND, request("GET", "/link.txt").status());
    }

    @Test
    void onlyGetAndHeadAreAllowed() throws Exception {
        HttpResponse r = request("POST", "/index.html");
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, r.status());
        assertEquals("GET, HEAD", r.getHeader("Allow"));
        assertEquals(HttpStatus.OK, request("HEAD", "/index.html").status());
    }
}
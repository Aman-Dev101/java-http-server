package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RouterTest {

    private static HttpRequest req(String method, String path) {
        return new HttpRequest(method, path, Map.of(), "HTTP/1.1", Map.of(), new byte[0]);
    }

    private static String body(HttpResponse r) {
        return new String(r.bodyBytes(), StandardCharsets.UTF_8);
    }

    @Test
    void dispatchesByMethodAndPath() throws Exception {
        Router router = new Router()
                .get("/a", r -> HttpResponse.text(HttpStatus.OK, "get-a"))
                .post("/a", r -> HttpResponse.text(HttpStatus.OK, "post-a"))
                .get("/b", r -> HttpResponse.text(HttpStatus.OK, "get-b"));

        assertEquals("get-a", body(router.route(req("GET", "/a"))));
        assertEquals("post-a", body(router.route(req("POST", "/a"))));
        assertEquals("get-b", body(router.route(req("GET", "/b"))));
    }

    @Test
    void unknownPathIs404WhenThereIsNoFallback() throws Exception {
        Router router = new Router().get("/a", r -> HttpResponse.text(HttpStatus.OK, "x"));
        assertEquals(HttpStatus.NOT_FOUND, router.route(req("GET", "/missing")).status());
    }

    @Test
    void wrongMethodIs405WithAllowHeader() throws Exception {
        Router router = new Router()
                .get("/a", r -> HttpResponse.text(HttpStatus.OK, "x"))
                .post("/a", r -> HttpResponse.text(HttpStatus.OK, "y"));

        HttpResponse response = router.route(req("DELETE", "/a"));
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, response.status());
        assertEquals("GET, HEAD, POST", response.getHeader("Allow"));
    }

    @Test
    void headUsesTheGetHandler() throws Exception {
        Router router = new Router().get("/a", r -> HttpResponse.text(HttpStatus.OK, "x"));
        assertEquals(HttpStatus.OK, router.route(req("HEAD", "/a")).status());
    }

    @Test
    void fallbackHandlesUnknownPaths() throws Exception {
        Router router = new Router()
                .get("/a", r -> HttpResponse.text(HttpStatus.OK, "route"))
                .fallback(r -> HttpResponse.text(HttpStatus.OK, "fallback"));

        assertEquals("route", body(router.route(req("GET", "/a"))));
        assertEquals("fallback", body(router.route(req("GET", "/anything"))));
    }

    @Test
    void duplicateRouteIsRejected() {
        Router router = new Router().get("/a", r -> HttpResponse.text(HttpStatus.OK, "x"));
        assertThrows(IllegalStateException.class,
                () -> router.get("/a", r -> HttpResponse.text(HttpStatus.OK, "y")));
    }
}
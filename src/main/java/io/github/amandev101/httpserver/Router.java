package io.github.amandev101.httpserver;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Maps (method, path) to a Handler.
 *
 * Register all routes BEFORE starting the server. After that the router is only read,
 * which makes it safe to share between threads without locking.
 *
 * Semantics follow the HTTP spec:
 *   - path unknown                    -> fallback handler (e.g. static files), else 404
 *   - path known, method not allowed  -> 405 with an Allow header
 *   - HEAD automatically uses the GET handler
 */
public final class Router {

    private final Map<String, Map<String, Handler>> routes = new HashMap<>();
    private Handler fallback;

    public Router get(String path, Handler handler) { return add("GET", path, handler); }

    public Router post(String path, Handler handler) { return add("POST", path, handler); }

    public Router add(String method, String path, Handler handler) {
        if (!path.startsWith("/")) {
            throw new IllegalArgumentException("Route path must start with /");
        }
        Handler previous = routes.computeIfAbsent(path, p -> new TreeMap<>()).put(method, handler);
        if (previous != null) {
            throw new IllegalStateException("Duplicate route: " + method + " " + path);
        }
        return this;
    }

    /** Handles every request whose path matches no registered route. */
    public Router fallback(Handler handler) {
        this.fallback = handler;
        return this;
    }

    public HttpResponse route(HttpRequest request) throws Exception {
        Map<String, Handler> byMethod = routes.get(request.path());
        if (byMethod != null) {
            Handler handler = byMethod.get(request.method());
            if (handler == null && request.method().equals("HEAD")) {
                handler = byMethod.get("GET");
            }
            if (handler != null) {
                return handler.handle(request);
            }
            return HttpResponse.error(HttpStatus.METHOD_NOT_ALLOWED)
                    .header("Allow", allowHeader(byMethod.keySet()));
        }
        if (fallback != null) {
            return fallback.handle(request);
        }
        return HttpResponse.error(HttpStatus.NOT_FOUND);
    }

    private static String allowHeader(Set<String> methods) {
        Set<String> allowed = new TreeSet<>(methods);
        if (allowed.contains("GET")) {
            allowed.add("HEAD");
        }
        return String.join(", ", allowed);
    }
}
package io.github.amandev101.httpserver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public final class Main {

    private Main() {}

    /** The routes of the demo app. Package-private so tests can use the real routes. */
    static Router buildRouter(Path root) throws IOException {
        return new Router()
                .get("/hello", req -> {
                    String name = req.queryParams().get("name");
                    return HttpResponse.text(HttpStatus.OK, name == null ? "Hello, World!" : "Hello, " + name + "!");
                })
                // Content type is fixed to text/plain ON PURPOSE. Echoing a client-chosen type
                // such as text/html would be a reflected-XSS hole.
                .post("/echo", req -> new HttpResponse(HttpStatus.OK)
                        .header("Content-Type", "text/plain; charset=utf-8")
                        .body(req.body()))
                .get("/health", req -> HttpResponse.json(HttpStatus.OK, "{\"status\":\"UP\"}"))
                .get("/slow", Main::slow)
                .fallback(new StaticFileHandler(root));
    }

    /** Simulates a blocking call (database, remote API). Used by the benchmarks. */
    private static HttpResponse slow(HttpRequest req) throws InterruptedException {
        int ms = 100;
        String raw = req.queryParams().get("ms");
        if (raw != null) {
            try {
                ms = Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                return HttpResponse.text(HttpStatus.BAD_REQUEST, "ms must be an integer\n");
            }
        }
        ms = Math.max(0, Math.min(ms, 5_000)); // clamp so nobody can park a thread for an hour
        Thread.sleep(ms);
        return HttpResponse.text(HttpStatus.OK, "slept " + ms + " ms\n");
    }

    public static void main(String[] args) throws IOException {
        HttpServer.Config config;
        Path root;
        try {
            Map<String, String> opts = parseArgs(args);
            HttpServer.Config d = HttpServer.Config.defaults();
            config = new HttpServer.Config(
                    Integer.parseInt(opts.getOrDefault("port", String.valueOf(d.port()))),
                    HttpServer.Model.valueOf(opts.getOrDefault("model", d.model().name()).toUpperCase()),
                    Integer.parseInt(opts.getOrDefault("threads", String.valueOf(d.poolSize()))),
                    Integer.parseInt(opts.getOrDefault("queue", String.valueOf(d.queueCapacity()))),
                    Integer.parseInt(opts.getOrDefault("timeout", String.valueOf(d.readTimeoutMillis()))));
            root = Path.of(opts.getOrDefault("root", "public"));
            if (!Files.isDirectory(root)) {
                throw new IllegalArgumentException("root is not a directory: " + root);
            }
        } catch (IllegalArgumentException e) {
            System.err.println("Error: " + e.getMessage());
            System.err.println("Usage: Main [--port=8080] [--model=single|pool|virtual] [--threads=16]"
                    + " [--queue=64] [--timeout=5000] [--root=public]");
            System.exit(2);
            return;
        }

              Router router = buildRouter(root);
        try (HttpServer server = new HttpServer(config, router)) {
            router.get("/metrics", req -> HttpResponse.json(HttpStatus.OK, server.metricsJson()));
                        if ("true".equals(parseArgs(args).get("access-log"))) {
                server.enableAccessLog();
            } {
            System.out.printf("java-http-server on http://localhost:%d  model=%s threads=%d queue=%d root=%s%n",
                    server.getPort(), config.model(), config.poolSize(), config.queueCapacity(), root.toAbsolutePath());
                        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                System.out.println("Shutting down...");
                try {
                    server.close();
                    System.out.println("Stopped.");
                } catch (IOException e) {
                    System.err.println("Shutdown failed: " + e.getMessage());
                }
            }));
            server.serve();
            }
        }
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> opts = new HashMap<>();
        for (String arg : args) {
            int eq = arg.indexOf('=');
            if (!arg.startsWith("--") || eq < 3) {
                throw new IllegalArgumentException("expected --key=value but got: " + arg);
            }
            opts.put(arg.substring(2, eq), arg.substring(eq + 1));
        }
        return opts;
    }
}
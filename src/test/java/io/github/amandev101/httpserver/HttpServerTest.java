package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class HttpServerTest {

    @TempDir Path tempDir;
    private Path site;
    private HttpServer server;

    @BeforeEach
    void createSite() throws IOException {
        site = Files.createDirectory(tempDir.resolve("site"));
        Files.writeString(site.resolve("index.html"), "<h1>home</h1>");
        Files.writeString(tempDir.resolve("secret.txt"), "TOP SECRET"); // outside the web root
    }

    @AfterEach
    void stopServer() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    private int start(HttpServer.Config config, Router router) throws IOException {
        server = new HttpServer(config, router);
        Thread acceptThread = new Thread(server::serve, "test-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return server.getPort();
    }

    private static void send(Socket socket, String request) throws IOException {
        socket.getOutputStream().write(request.replaceFirst("\r\n", "\r\nConnection: close\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        socket.getOutputStream().flush();
    }

    private static String readAll(Socket socket) throws IOException {
        socket.setSoTimeout(5_000);
        return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
    }

    private static String exchange(int port, String request) throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            send(socket, request);
            return readAll(socket);
        }
    }

    @ParameterizedTest
    @EnumSource(HttpServer.Model.class)
    @Timeout(15)
    void routesStaticFilesAndErrorsWorkInEveryModel(HttpServer.Model model) throws Exception {
        int port = start(new HttpServer.Config(0, model, 4, 16, 3_000), Main.buildRouter(site));

        String hello = exchange(port, "GET /hello?name=Aman HTTP/1.1\r\nHost: x\r\n\r\n");
        assertTrue(hello.startsWith("HTTP/1.1 200 OK"));
        assertTrue(hello.endsWith("Hello, Aman!"));

        assertTrue(exchange(port, "POST /echo HTTP/1.1\r\nContent-Length: 5\r\n\r\nhello").endsWith("hello"));
        assertTrue(exchange(port, "GET / HTTP/1.1\r\n\r\n").endsWith("<h1>home</h1>"));
        assertTrue(exchange(port, "GET /nope HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 404"));

        String wrongMethod = exchange(port, "POST /hello HTTP/1.1\r\nContent-Length: 0\r\n\r\n");
        assertTrue(wrongMethod.startsWith("HTTP/1.1 405"));
        assertTrue(wrongMethod.contains("Allow: GET, HEAD"));

        assertTrue(exchange(port, "garbage\r\n\r\n").startsWith("HTTP/1.1 400"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/../secret.txt",
            "/%2e%2e/secret.txt",
            "/%2e%2e%2fsecret.txt",
            "/docs/..%2f..%2fsecret.txt"
    })
    @Timeout(10)
    void pathTraversalOverTheWireIsBlocked(String path) throws Exception {
        int port = start(new HttpServer.Config(0, HttpServer.Model.POOL, 2, 4, 3_000), Main.buildRouter(site));
        String response = exchange(port, "GET " + path + " HTTP/1.1\r\n\r\n");
        assertTrue(response.startsWith("HTTP/1.1 404"));
        assertFalse(response.contains("TOP SECRET"));
    }

    @Test
    @Timeout(20)
    void fullQueueGets503InsteadOfCrashing() throws Exception {
        CountDownLatch workerBusy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Router router = new Router().get("/block", req -> {
            workerBusy.countDown();
            release.await();
            return HttpResponse.text(HttpStatus.OK, "done");
        });
        // 1 worker + queue of 1: the third simultaneous connection must be rejected.
        int port = start(new HttpServer.Config(0, HttpServer.Model.POOL, 1, 1, 10_000), router);
        String request = "GET /block HTTP/1.1\r\n\r\n";

        try (Socket first = new Socket("localhost", port); Socket second = new Socket("localhost", port)) {
            send(first, request);
            assertTrue(workerBusy.await(5, TimeUnit.SECONDS), "worker never started the first request");
            send(second, request); // worker is busy, so this one waits in the queue

            String rejected = exchange(port, request); // worker busy + queue full
            assertTrue(rejected.startsWith("HTTP/1.1 503"), "expected 503 but got: " + rejected);
            assertTrue(rejected.contains("Retry-After: 1"));

            release.countDown();
            assertTrue(readAll(first).startsWith("HTTP/1.1 200"));
            assertTrue(readAll(second).startsWith("HTTP/1.1 200"));
        }
    }
        @Test
    @Timeout(15)
    void oneConnectionServesRequestsUpToTheLimit() throws Exception {
        int port = start(new HttpServer.Config(0, HttpServer.Model.POOL, 2, 4, 3_000, 3_000, 2),
                Main.buildRouter(site));
        try (Socket socket = new Socket("localhost", port)) {
            socket.getOutputStream().write(
                    "GET /hello HTTP/1.1\r\n\r\nGET /health HTTP/1.1\r\n\r\n"
                            .getBytes(StandardCharsets.ISO_8859_1));
            String both = readAll(socket);
            assertTrue(both.contains("Connection: keep-alive"));
            assertTrue(both.contains("Connection: close"));
            assertTrue(both.endsWith("{\"status\":\"UP\"}"));
        }
    }

    @Test
    @Timeout(10)
    void idleConnectionIsClosedWithoutError() throws Exception {
        int port = start(new HttpServer.Config(0, HttpServer.Model.VIRTUAL, 1, 1, 3_000, 200, 100),
                Main.buildRouter(site));
        try (Socket socket = new Socket("localhost", port)) {
            socket.getOutputStream().write("GET /hello HTTP/1.1\r\n\r\n"
                    .getBytes(StandardCharsets.ISO_8859_1));
            String response = readAll(socket);
            assertTrue(response.startsWith("HTTP/1.1 200"));
            assertFalse(response.contains("408"));
        }
    }
        @Test
    @Timeout(15)
    void shutdownLetsInFlightRequestsFinish() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        Router router = new Router().get("/work", req -> {
            started.countDown();
            Thread.sleep(500);
            return HttpResponse.text(HttpStatus.OK, "finished");
        });
        int port = start(new HttpServer.Config(0, HttpServer.Model.POOL, 2, 4, 3_000), router);
        try (Socket socket = new Socket("localhost", port)) {
            send(socket, "GET /work HTTP/1.1\r\n\r\n");
            assertTrue(started.await(5, TimeUnit.SECONDS));
            server.close();
            assertTrue(readAll(socket).endsWith("finished"));
        }
    }
}

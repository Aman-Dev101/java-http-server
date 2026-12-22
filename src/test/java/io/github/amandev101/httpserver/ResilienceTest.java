package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class ResilienceTest {

    private static HttpServer start(HttpServer.Config config, Router router) throws IOException {
        HttpServer server = new HttpServer(config, router);
        Thread.ofPlatform().daemon().start(server::serve);
        return server;
    }

    private static Socket open(HttpServer server, String request) throws IOException {
        Socket socket = new Socket("localhost", server.getPort());
        socket.setSoTimeout(10_000);
        socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
        socket.getOutputStream().flush();
        return socket;
    }

    private static String readAll(Socket socket) throws IOException {
        try (socket) {
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    private static final String GET = "GET /work HTTP/1.1\r\nConnection: close\r\n\r\n";

    private static Router workRouter(CountDownLatch started, int millis) {
        return new Router().get("/work", req -> {
            started.countDown();
            Thread.sleep(millis);
            return HttpResponse.text(HttpStatus.OK, "finished");
        });
    }

    @Test
    @Timeout(20)
    void slowClientGets408WhileOthersAreServed() throws Exception {
        try (HttpServer server = start(new HttpServer.Config(0, HttpServer.Model.POOL, 2, 4, 500),
                workRouter(new CountDownLatch(1), 0))) {
            Socket slow = open(server, "GET /work HTTP/1.1\r\n"); // never finishes the headers
            assertTrue(readAll(open(server, GET)).endsWith("finished"));
            assertTrue(readAll(slow).startsWith("HTTP/1.1 408"));
        }
    }

    @Test
    @Timeout(30)
    void overloadGivesOnly200Or503() throws Exception {
        try (HttpServer server = start(new HttpServer.Config(0, HttpServer.Model.POOL, 2, 2, 5_000),
                workRouter(new CountDownLatch(1), 300));
             var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                results.add(clients.submit(() -> readAll(open(server, GET))));
            }
            int ok = 0;
            int rejected = 0;
            for (Future<String> result : results) {
                String response = result.get();
                if (response.startsWith("HTTP/1.1 200")) ok++;
                else if (response.startsWith("HTTP/1.1 503")) rejected++;
            }
            assertEquals(20, ok + rejected);
            assertTrue(ok > 0 && rejected > 0);
        }
    }

    @Test
    @Timeout(20)
    void shutdownUnderLoadFinishesEveryStartedRequest() throws Exception {
        CountDownLatch started = new CountDownLatch(10);
        HttpServer server = start(new HttpServer.Config(0, HttpServer.Model.VIRTUAL, 1, 1, 5_000),
                workRouter(started, 500));
        List<Socket> sockets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            sockets.add(open(server, GET));
        }
        assertTrue(started.await(5, TimeUnit.SECONDS));
        server.close();
        for (Socket socket : sockets) {
            assertTrue(readAll(socket).endsWith("finished"));
        }
    }
        @Test
    @Timeout(20)
    void tricklingClientIsCutOffByRequestDeadline() throws Exception {
        try (HttpServer server = start(new HttpServer.Config(0, HttpServer.Model.POOL, 1, 4, 500),
                workRouter(new CountDownLatch(1), 0));
             Socket slow = open(server, "GET /work HTTP/1.1\r\nX-Slow: ")) {
            for (int i = 0; i < 30 && slow.getInputStream().available() == 0; i++) {
                Thread.sleep(100);
                slow.getOutputStream().write('a');
            }
            assertTrue(slow.getInputStream().available() > 0, "server never gave up");
            assertTrue(readAll(slow).startsWith("HTTP/1.1 408"));
        }
    }
}
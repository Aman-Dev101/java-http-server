package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ConcurrencyTest {

    private static HttpServer start(HttpServer.Model model) throws IOException {
        Router router = new Router().get("/id", req ->
                HttpResponse.text(HttpStatus.OK, "id=" + req.queryParams().get("n") + ";"));
        HttpServer server = new HttpServer(new HttpServer.Config(0, model, 8, 100, 5_000), router);
        Thread.ofPlatform().daemon().start(server::serve);
        return server;
    }

    private static void send(Socket socket, String request) throws IOException {
        socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
        socket.getOutputStream().flush();
    }

    /** Reads exactly one response, so the connection can be used again. */
    private static String readResponse(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            int b = in.read();
            if (b == -1) throw new IOException("closed early: " + head);
            head.append((char) b);
        }
        int from = head.indexOf("Content-Length: ") + "Content-Length: ".length();
        int length = Integer.parseInt(head.substring(from, head.indexOf("\r\n", from)));
        return head + new String(in.readNBytes(length), StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @EnumSource(HttpServer.Model.class)
    @Timeout(30)
    void parallelClientsEachGetTheirOwnAnswer(HttpServer.Model model) throws Exception {
        try (HttpServer server = start(model);
             var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                int n = i;
                results.add(clients.submit(() -> {
                    try (Socket socket = new Socket("localhost", server.getPort())) {
                        socket.setSoTimeout(10_000);
                        send(socket, "GET /id?n=" + n + " HTTP/1.1\r\nConnection: close\r\n\r\n");
                        return readResponse(socket.getInputStream()).endsWith("id=" + n + ";");
                    }
                }));
            }
            for (Future<Boolean> result : results) {
                assertTrue(result.get());
            }
        }
    }

    @Test
    @Timeout(30)
    void keepAliveConnectionsAreReusedInParallel() throws Exception {
        try (HttpServer server = start(HttpServer.Model.VIRTUAL);
             var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int c = 0; c < 20; c++) {
                results.add(clients.submit(() -> {
                    int ok = 0;
                    try (Socket socket = new Socket("localhost", server.getPort())) {
                        socket.setSoTimeout(10_000);
                        for (int i = 0; i < 10; i++) {
                            send(socket, "GET /id?n=" + i + " HTTP/1.1\r\n\r\n");
                            if (readResponse(socket.getInputStream()).endsWith("id=" + i + ";")) ok++;
                        }
                    }
                    return ok;
                }));
            }
            for (Future<Integer> result : results) {
                assertEquals(10, result.get());
            }
        }
    }
}
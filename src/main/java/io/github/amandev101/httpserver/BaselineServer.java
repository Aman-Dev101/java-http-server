package io.github.amandev101.httpserver;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Phase 1: a single-threaded HTTP server.
 *
 * It accepts one connection, handles it completely, then accepts the next.
 * Every other client waits in the OS backlog queue. This is deliberately
 * simple: it is the baseline we benchmark the other concurrency models against.
 */
public class BaselineServer implements AutoCloseable {

    private static final int READ_TIMEOUT_MS = 5_000;

    private final ServerSocket serverSocket;
    private volatile boolean running = true;

    public BaselineServer(int port) throws IOException {
        this.serverSocket = new ServerSocket(port);
    }

    /** The actual port (useful when constructed with port 0 in tests). */
    public int getPort() {
        return serverSocket.getLocalPort();
    }

    /** Blocks the calling thread, serving connections until close() is called. */
    public void serve() {
        while (running) {
            try (Socket client = serverSocket.accept()) {
                client.setSoTimeout(READ_TIMEOUT_MS);
                handle(client);
            } catch (IOException e) {
                if (running) {
                    System.err.println("Connection error: " + e.getMessage());
                }
            }
        }
    }

    private void handle(Socket client) throws IOException {
        BufferedReader in = new BufferedReader(
                new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));

        // Read (and ignore, for now) the request until the blank line that ends the headers.
        String line;
        while ((line = in.readLine()) != null && !line.isEmpty()) {
            // Phase 2 replaces this loop with a real parser.
        }

        byte[] body = "Hello, World!".getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";

        OutputStream out = client.getOutputStream();
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    @Override
    public void close() throws IOException {
        running = false;
        serverSocket.close();
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        try (BaselineServer server = new BaselineServer(port)) {
            System.out.println("Baseline server listening on http://localhost:" + port);
            server.serve();
        }
    }
}

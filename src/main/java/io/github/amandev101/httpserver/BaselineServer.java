package io.github.amandev101.httpserver;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * A single-threaded HTTP server: handles one connection at a time.
 * Deliberately simple; it is the baseline the other concurrency models are benchmarked against.
 */
public class BaselineServer implements AutoCloseable {

    private static final int READ_TIMEOUT_MS = 5_000;

    private final ServerSocket serverSocket;
    private final HttpRequestParser parser = new HttpRequestParser();
    private volatile boolean running = true;

    public BaselineServer(int port) throws IOException {
        this.serverSocket = new ServerSocket(port);
    }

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
        InputStream in = new BufferedInputStream(client.getInputStream());
        OutputStream out = client.getOutputStream();

        HttpResponse response;
        boolean includeBody = true;
        try {
            HttpRequest request = parser.parse(in);
            if (request == null) {
                return; // client connected and left without sending anything
            }
            includeBody = !request.method().equals("HEAD");
            response = HttpResponse.text(HttpStatus.OK, "Hello, World!");
        } catch (HttpParseException e) {
            response = HttpResponse.error(e.getStatus());
        } catch (SocketTimeoutException e) {
            response = HttpResponse.error(HttpStatus.REQUEST_TIMEOUT);
        }
        response.writeTo(out, false, includeBody);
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
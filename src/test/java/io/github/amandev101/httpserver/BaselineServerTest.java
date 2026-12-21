package io.github.amandev101.httpserver;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class BaselineServerTest {

    @Test
    @Timeout(10)
    void returnsHelloWorld() throws Exception {
        try (BaselineServer server = new BaselineServer(0)) { // port 0 = any free port
            Thread thread = new Thread(server::serve);
            thread.setDaemon(true);
            thread.start();

            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + server.getPort() + "/"))
                    .timeout(Duration.ofSeconds(5))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());
            assertEquals("Hello, World!", response.body());
        }
    }
        @Test
    @Timeout(10)
    void malformedRequestGets400() throws Exception {
        try (BaselineServer server = new BaselineServer(0)) {
            Thread thread = new Thread(server::serve);
            thread.setDaemon(true);
            thread.start();

            try (Socket socket = new Socket("localhost", server.getPort())) {
                socket.getOutputStream().write(
                        "NOT A VALID REQUEST\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                socket.getOutputStream().flush();
                String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
                assertTrue(response.startsWith("HTTP/1.1 400 Bad Request"));
            }
        }
    }
}
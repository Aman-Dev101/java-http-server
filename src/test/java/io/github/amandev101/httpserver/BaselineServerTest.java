package io.github.amandev101.httpserver;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
}
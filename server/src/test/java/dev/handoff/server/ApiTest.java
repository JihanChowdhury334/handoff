package dev.handoff.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

class ApiTest extends IntegrationTest {

    private static final String ORDER = """
            {"pickup": {"x": 10, "y": 20}, "dropoff": {"x": 30, "y": 40}}""";

    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void placesOnceAndReplaysTheSameOrder() throws Exception {
        var first = placeOrder("key-1", ORDER);
        var retry = placeOrder("key-1", ORDER);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(retry.body()).isEqualTo(first.body());
        assertThat(placeOrder("key-1", ORDER.replace("10", "11")).statusCode()).isEqualTo(422);
    }

    @Test
    void rejectsBadInputWithAReason() throws Exception {
        var outside = placeOrder("key-2", ORDER.replace("10", "-10"));
        assertThat(outside.statusCode()).isEqualTo(400);
        assertThat(outside.headers().firstValue("content-type")).hasValue("application/problem+json");
        assertThat(placeOrder("key-3", "{}").statusCode()).isEqualTo(400);
        assertThat(placeOrder(null, ORDER).statusCode()).isEqualTo(400);
        assertThat(count("orders", "true")).isZero();
    }

    @Test
    void streamsSnapshotsToTheBrowser() throws Exception {
        orderAt(1, 2);
        var response = http.send(HttpRequest.newBuilder(uri("/api/v1/stream")).build(),
                HttpResponse.BodyHandlers.ofLines());
        try (var lines = response.body()) {
            assertThat(lines.filter(l -> l.startsWith("data:") && l.contains("\"orders\"")).findFirst())
                    .hasValueSatisfying(l -> assertThat(l).contains("\"WAITING\""));
        }
    }

    private HttpResponse<String> placeOrder(String key, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri("/api/v1/orders"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}

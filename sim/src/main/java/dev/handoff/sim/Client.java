package dev.handoff.sim;

import dev.handoff.engine.Point;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import tools.jackson.databind.json.JsonMapper;

/** Calls the Handoff API. A call that fails is tried on the next server, which is safe because every call is repeatable. */
final class Client {

    record Task(UUID offerId, UUID orderId, String orderStatus, Point pickup, Point dropoff) {
    }

    record Heartbeat(String status, Task task) {
    }

    private record Created(UUID id) {
    }

    private static final int ATTEMPTS = 40;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2)).build();
    private final JsonMapper json = JsonMapper.builder()
            .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private final List<String> servers;
    private final AtomicInteger next = new AtomicInteger();
    final AtomicLong retries = new AtomicLong();

    Client(List<String> servers) {
        this.servers = servers;
    }

    UUID signUp(String name, Point position) throws InterruptedException {
        return read(send("POST", "/couriers", Map.of("name", name, "position", position), null), Created.class).id();
    }

    UUID placeOrder(String key, Point pickup, Point dropoff) throws InterruptedException {
        return read(send("POST", "/orders", Map.of("pickup", pickup, "dropoff", dropoff), key), Created.class).id();
    }

    Heartbeat heartbeat(UUID courier, Point position) throws InterruptedException {
        return read(send("PUT", "/couriers/" + courier + "/position", position, null), Heartbeat.class);
    }

    /** @return false if the server refused, for example because the offer had expired */
    boolean act(String path, UUID courier) throws InterruptedException {
        int status = send("POST", path, Map.of("courierId", courier), null).statusCode();
        if (status != 409 && status / 100 != 2) {
            throw new IllegalStateException(path + " returned " + status);
        }
        return status != 409;
    }

    private <T> T read(HttpResponse<String> response, Class<T> type) {
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException(response.uri() + " returned " + response.statusCode() + ": " + response.body());
        }
        return json.readValue(response.body(), type);
    }

    private HttpResponse<String> send(String method, String path, Object body, String key) throws InterruptedException {
        String payload = json.writeValueAsString(body);
        for (int attempt = 1; ; attempt++) {
            String server = servers.get(Math.floorMod(next.getAndIncrement(), servers.size()));
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server + "/api/v1" + path))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(payload));
            if (key != null) {
                request.header("Idempotency-Key", key);
            }
            try {
                HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() < 500 || attempt == ATTEMPTS) {
                    return response;
                }
            } catch (IOException e) {
                if (attempt == ATTEMPTS) {
                    throw new IllegalStateException("No server answered " + path, e);
                }
            }
            retries.incrementAndGet();
            Thread.sleep(Math.min(1_000, 50L * attempt));
        }
    }
}

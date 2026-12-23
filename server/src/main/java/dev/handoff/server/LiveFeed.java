package dev.handoff.server;

import dev.handoff.engine.Point;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Streams the city to browsers: a full snapshot twice a second, and order events as they arrive.
 * A browser that reconnects needs no replay, because the next snapshot is complete.
 */
@Component
class LiveFeed {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Set<Client> clients = ConcurrentHashMap.newKeySet();

    LiveFeed(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    record CourierView(UUID id, String name, CourierService.Status status, double x, double y) {
    }

    record OrderView(UUID id, OrderService.Status status, Point pickup, Point dropoff, UUID courierId, long ageSeconds) {
    }

    record Snapshot(List<CourierView> couriers, List<OrderView> orders) {
    }

    private record Message(String name, String data) {
    }

    /** Each browser has its own queue and thread, so a slow one falls behind alone. */
    private final class Client {
        private final SseEmitter emitter = new SseEmitter(0L);
        private final BlockingQueue<Message> queue = new ArrayBlockingQueue<>(256);
        private final Thread writer = Thread.ofVirtual().name("sse-writer").unstarted(this::write);

        void send(Message message) {
            queue.offer(message);
        }

        private void write() {
            try {
                while (true) {
                    Message message = queue.take();
                    emitter.send(SseEmitter.event().name(message.name()).data(message.data(), MediaType.APPLICATION_JSON));
                }
            } catch (IOException | IllegalStateException | InterruptedException e) {
                clients.remove(this);
            }
        }
    }

    SseEmitter subscribe() {
        Client client = new Client();
        Runnable leave = () -> {
            clients.remove(client);
            client.writer.interrupt();
        };
        client.emitter.onCompletion(leave);
        client.emitter.onError(e -> leave.run());
        clients.add(client);
        client.writer.start();
        return client.emitter;
    }

    @Scheduled(fixedRate = 500)
    void sendSnapshot() {
        if (!clients.isEmpty()) {
            broadcast(new Message("snapshot", json.writeValueAsString(snapshot())));
        }
    }

    /** A random group per server, so every server sees every event and can pass it to its own browsers. */
    @KafkaListener(topics = OrderEvent.TOPIC, groupId = "feed-#{T(java.util.UUID).randomUUID()}",
            properties = "auto.offset.reset=latest")
    void on(String payload) {
        broadcast(new Message("event", payload));
    }

    /** Open streams would otherwise hold up a graceful shutdown until it times out. */
    @EventListener(ContextClosedEvent.class)
    void closeStreams() {
        clients.forEach(client -> client.emitter.complete());
    }

    private void broadcast(Message message) {
        clients.forEach(client -> client.send(message));
    }

    private Snapshot snapshot() {
        List<CourierView> couriers = jdbc.query("""
                select c.id, c.name, c.status, l.x, l.y
                from couriers c join courier_locations l on l.courier_id = c.id
                where c.status <> 'OFFLINE' and l.seen_at > now() - interval '30 seconds'
                order by c.id
                """,
                (rs, i) -> new CourierView(rs.getObject("id", UUID.class), rs.getString("name"),
                        CourierService.Status.valueOf(rs.getString("status")), rs.getDouble("x"), rs.getDouble("y")));
        List<OrderView> orders = jdbc.query("""
                select o.id, o.status, o.pickup_x, o.pickup_y, o.dropoff_x, o.dropoff_y,
                       coalesce(o.courier_id, f.courier_id) as courier_id,
                       extract(epoch from now() - o.created_at)::bigint as age
                from orders o left join offers f on f.order_id = o.id and f.status = 'PENDING'
                where o.status <> 'DELIVERED' order by o.created_at limit 1000
                """,
                (rs, i) -> new OrderView(rs.getObject("id", UUID.class),
                        OrderService.Status.valueOf(rs.getString("status")),
                        new Point(rs.getDouble("pickup_x"), rs.getDouble("pickup_y")),
                        new Point(rs.getDouble("dropoff_x"), rs.getDouble("dropoff_y")),
                        rs.getObject("courier_id", UUID.class), rs.getLong("age")));
        return new Snapshot(couriers, orders);
    }
}

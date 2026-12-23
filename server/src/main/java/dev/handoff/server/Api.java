package dev.handoff.server;

import dev.handoff.engine.Point;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
class Api {

    /** The city is a square this many metres wide. */
    static final String CITY_METRES = "10000";

    private final OrderService orders;
    private final CourierService couriers;
    private final StatsProjection stats;
    private final LiveFeed feed;

    Api(OrderService orders, CourierService couriers, StatsProjection stats, LiveFeed feed) {
        this.orders = orders;
        this.couriers = couriers;
        this.stats = stats;
        this.feed = feed;
    }

    record Position(
            @NotNull @DecimalMin("0") @DecimalMax(CITY_METRES) Double x,
            @NotNull @DecimalMin("0") @DecimalMax(CITY_METRES) Double y) {
        Point toPoint() {
            return new Point(x, y);
        }
    }

    record PlaceOrder(@NotNull @Valid Position pickup, @NotNull @Valid Position dropoff) {
    }

    record SignUp(@NotBlank @Size(max = 80) String name, @NotNull @Valid Position position) {
    }

    record ByCourier(@NotNull UUID courierId) {
    }

    @PostMapping("/orders")
    ResponseEntity<OrderService.Order> placeOrder(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 200) String key,
            @Valid @RequestBody PlaceOrder body) {
        var placed = orders.place(key, body.pickup().toPoint(), body.dropoff().toPoint());
        return ResponseEntity.status(placed.created() ? HttpStatus.CREATED : HttpStatus.OK).body(placed.order());
    }

    @GetMapping("/orders/{id}")
    OrderService.Order order(@PathVariable UUID id) {
        return orders.get(id);
    }

    @PostMapping("/orders/{id}/pickup")
    OrderService.Order pickUp(@PathVariable UUID id, @Valid @RequestBody ByCourier body) {
        return orders.pickUp(id, body.courierId());
    }

    @PostMapping("/orders/{id}/deliver")
    OrderService.Order deliver(@PathVariable UUID id, @Valid @RequestBody ByCourier body) {
        return orders.deliver(id, body.courierId());
    }

    @PostMapping("/couriers")
    @ResponseStatus(HttpStatus.CREATED)
    CourierService.Courier signUp(@Valid @RequestBody SignUp body) {
        return couriers.signUp(body.name(), body.position().toPoint());
    }

    @PutMapping("/couriers/{id}/position")
    CourierService.Heartbeat heartbeat(@PathVariable UUID id, @Valid @RequestBody Position body) {
        return couriers.heartbeat(id, body.toPoint());
    }

    @PostMapping("/couriers/{id}/online")
    CourierService.Courier online(@PathVariable UUID id) {
        return couriers.setOnline(id, true);
    }

    @PostMapping("/couriers/{id}/offline")
    CourierService.Courier offline(@PathVariable UUID id) {
        return couriers.setOnline(id, false);
    }

    @PostMapping("/offers/{id}/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(@PathVariable UUID id, @Valid @RequestBody ByCourier body) {
        couriers.accept(id, body.courierId());
    }

    @PostMapping("/offers/{id}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decline(@PathVariable UUID id, @Valid @RequestBody ByCourier body) {
        couriers.decline(id, body.courierId());
    }

    @GetMapping("/stats")
    List<StatsProjection.Minute> stats() {
        return stats.lastMinutes(30);
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream() {
        return feed.subscribe();
    }
}

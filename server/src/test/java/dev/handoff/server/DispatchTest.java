package dev.handoff.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.server.ResponseStatusException;

class DispatchTest extends IntegrationTest {

    @Test
    void carriesAnOrderFromPlacedToDelivered() {
        UUID courier = courierAt(100, 100);
        UUID order = orderAt(200, 200);
        assertThat(dispatcher.runRound()).isEqualTo(1);

        var offer = taskOf(courier);
        assertThat(offer.orderId()).isEqualTo(order);
        couriers.accept(offer.offerId(), courier);
        couriers.accept(offer.offerId(), courier); // A retry changes nothing.
        orders.pickUp(order, courier);
        orders.pickUp(order, courier);
        assertThat(taskOf(courier).orderStatus()).isEqualTo(OrderService.Status.PICKED_UP);
        orders.deliver(order, courier);
        orders.deliver(order, courier);

        assertThat(orders.get(order).status()).isEqualTo(OrderService.Status.DELIVERED);
        assertThat(taskOf(courier)).isNull();
        assertThat(count("couriers", "status = 'IDLE'")).isEqualTo(1);
        assertThat(jdbc.queryForList("select payload::json ->> 'type' from outbox order by id", String.class))
                .containsExactly("PLACED", "OFFERED", "ASSIGNED", "PICKED_UP", "DELIVERED");
    }

    @Test
    void aDeclinedOrderGoesToSomeoneElse() {
        UUID near = courierAt(100, 100);
        orderAt(100, 100);
        dispatcher.runRound();
        couriers.decline(taskOf(near).offerId(), near);

        assertThat(dispatcher.runRound()).as("not offered straight back").isZero();
        UUID far = courierAt(9_000, 9_000);
        assertThat(dispatcher.runRound()).isEqualTo(1);
        assertThat(taskOf(far)).isNotNull();
    }

    @Test
    void aSilentCourierLosesTheOrderBeforePickupButNotAfter() {
        UUID courier = courierAt(0, 0);
        UUID order = orderAt(0, 0);
        dispatcher.runRound();
        couriers.accept(taskOf(courier).offerId(), courier);
        assertThat(dispatcher.releaseAbandoned()).isZero();

        jdbc.update("update courier_locations set seen_at = now() - interval '10 minutes'");
        assertThat(dispatcher.releaseAbandoned()).isEqualTo(1);
        assertThat(orders.get(order).status()).isEqualTo(OrderService.Status.WAITING);
        assertThatThrownBy(() -> orders.pickUp(order, courier)).isInstanceOf(ResponseStatusException.class);

        UUID second = courierAt(0, 0);
        dispatcher.runRound();
        couriers.accept(taskOf(second).offerId(), second);
        orders.pickUp(order, second);
        jdbc.update("update courier_locations set seen_at = now() - interval '10 minutes'");
        assertThat(dispatcher.releaseAbandoned()).isZero();
    }

    @Test
    void couriersWhoStoppedReportingGetNoOffers() {
        courierAt(0, 0);
        orderAt(0, 0);
        jdbc.update("update courier_locations set seen_at = now() - interval '1 minute'");
        assertThat(dispatcher.runRound()).isZero();
    }

    @Test
    void onlyTheAssignedCourierCanMoveAnOrder() {
        UUID courier = courierAt(0, 0);
        UUID order = orderAt(0, 0);
        dispatcher.runRound();
        UUID stranger = courierAt(50, 50);
        UUID offer = taskOf(courier).offerId();
        assertThatThrownBy(() -> couriers.accept(offer, stranger)).isInstanceOf(ResponseStatusException.class);
        couriers.accept(offer, courier);
        assertThatThrownBy(() -> orders.pickUp(order, stranger)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> orders.deliver(order, courier)).as("not picked up yet")
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void couriersCannotGoOfflineMidJob() {
        UUID courier = courierAt(0, 0);
        assertThat(couriers.setOnline(courier, false).status()).isEqualTo(CourierService.Status.OFFLINE);
        orderAt(0, 0);
        assertThat(dispatcher.runRound()).isZero();
        couriers.setOnline(courier, true);
        assertThat(dispatcher.runRound()).isEqualTo(1);
        assertThatThrownBy(() -> couriers.setOnline(courier, false)).isInstanceOf(ResponseStatusException.class);
    }

    /** The database refuses a double booking even if the application code asks for one. */
    @Test
    void theDatabaseItselfRefusesASecondLiveOffer() {
        UUID courier = courierAt(0, 0);
        orderAt(0, 0);
        dispatcher.runRound();
        UUID other = orderAt(1, 1);
        assertThatThrownBy(() -> jdbc.update("""
                insert into offers (id, order_id, courier_id, status, expires_at)
                values (?, ?, ?, 'PENDING', now())
                """, UUID.randomUUID(), other, courier)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void onlyOldDeliveredOrdersArePurged() {
        UUID courier = courierAt(0, 0);
        UUID delivered = orderAt(0, 0);
        dispatcher.runRound();
        couriers.accept(taskOf(courier).offerId(), courier);
        orders.pickUp(delivered, courier);
        orders.deliver(delivered, courier);
        UUID waiting = orderAt(1, 1);
        jdbc.update("update orders set created_at = now() - interval '30 days'");
        assertThat(dispatcher.purgeDelivered()).isZero();

        jdbc.update("update orders set delivered_at = now() - interval '8 days' where id = ?", delivered);
        assertThat(dispatcher.purgeDelivered()).isEqualTo(1);
        assertThat(orders.get(waiting).status()).isEqualTo(OrderService.Status.WAITING);
        assertThat(count("offers", "true")).isZero();
    }
}

package dev.ciciu.workshop;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the toy-order core: placing, duplicates, limits, and timing.
 */
class ToyOrderTest {

    private static final int LIMIT = 3;

    @Test
    void placeOrderDeductsResources() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 100, 100);
        ToyCatalog.Toy gift = ToyCatalog.byId("gift");
        assertTrue(w.placeOrder(gift, 0, gift.durationTicks(), LIMIT));
        assertEquals(100 - gift.woodCost(), w.wood());
        assertEquals(100 - gift.candyCost(), w.candy());
        assertEquals(1, w.pendingOrders());
    }

    @Test
    void placeOrderRejectedWhenUnaffordable() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 1, 1);
        ToyCatalog.Toy gift = ToyCatalog.byId("gift");
        assertFalse(w.placeOrder(gift, 0, gift.durationTicks(), LIMIT));
        // Resources are not deducted on a rejected order.
        assertEquals(1, w.wood());
        assertEquals(1, w.candy());
        assertEquals(0, w.pendingOrders());
    }

    @Test
    void duplicateOrderRejected() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 100, 100);
        ToyCatalog.Toy wreath = ToyCatalog.byId("wreath");
        assertTrue(w.placeOrder(wreath, 0, wreath.durationTicks(), LIMIT));
        assertFalse(w.placeOrder(wreath, 0, wreath.durationTicks(), LIMIT));
        assertEquals(1, w.pendingOrders());
    }

    @Test
    void orderLimitEnforced() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 1000, 1000, 1000);
        assertTrue(w.placeOrder(ToyCatalog.byId("wreath"), 0, 100, LIMIT));
        assertTrue(w.placeOrder(ToyCatalog.byId("ornament"), 0, 100, LIMIT));
        assertTrue(w.placeOrder(ToyCatalog.byId("gift"), 0, 100, LIMIT));
        // Fourth order of any toy is rejected once the limit is hit.
        assertFalse(w.placeOrder(ToyCatalog.byId("wreath"), 0, 100, LIMIT));
        assertFalse(w.placeOrder(ToyCatalog.byId("ornament"), 0, 100, LIMIT));
        assertFalse(w.placeOrder(ToyCatalog.byId("gift"), 0, 100, LIMIT));
        assertEquals(LIMIT, w.pendingOrders());
    }

    @Test
    void collectFinishedAtBoundaryTick() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 100, 100);
        ToyCatalog.Toy wreath = ToyCatalog.byId("wreath");
        // Order finishes at tick 100 (now=0, duration=100).
        assertTrue(w.placeOrder(wreath, 0, 100, LIMIT));
        // Just before the boundary: not finished.
        assertEquals(0, w.collectFinished(99).size());
        // Exactly at the boundary: finished (<= semantics).
        assertEquals(1, w.collectFinished(100).size());
    }

    @Test
    void finishedOrderRemovedAndNotCollectibleTwice() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 100, 100);
        ToyCatalog.Toy wreath = ToyCatalog.byId("wreath");
        assertTrue(w.placeOrder(wreath, 0, 100, LIMIT));
        w.collectFinished(100);
        // A second call at a later clock must not re-collect the same order.
        assertEquals(0, w.collectFinished(5000).size());
        assertEquals(0, w.pendingOrders());
    }

    @Test
    void unknownToyRejected() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 100, 100);
        ToyCatalog.Toy unknown = ToyCatalog.byId("nonexistent");
        assertNull(unknown);
        assertFalse(w.placeOrder(unknown, 0, 100, LIMIT));
    }

    @Test
    void negativeProductionTicksRejected() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 100, 100);
        ToyCatalog.Toy wreath = ToyCatalog.byId("wreath");
        assertFalse(w.placeOrder(wreath, 0, -1, LIMIT));
    }

    @Test
    void ticksRemainingNeverNegative() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100, 100, 100);
        ToyCatalog.Toy wreath = ToyCatalog.byId("wreath");
        assertTrue(w.placeOrder(wreath, 0, 100, LIMIT));
        PlayerWorkshop.PendingOrder o = w.pendingFor(wreath);
        assertEquals(100, o.ticksRemaining(0));
        assertEquals(0, o.ticksRemaining(100));
        assertEquals(0, o.ticksRemaining(999999));
    }
}

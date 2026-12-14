package dev.ciciu.workshop;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for gift collection, duplicate collection, elf upgrades and yield.
 */
class GiftAndElfTest {

    @Test
    void collectGiftPaysCoins() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 0, 0, 0);
        int earned = w.collectGift("wreath-100", 10);
        assertEquals(10, earned);
        assertEquals(10, w.coins());
    }

    @Test
    void duplicateCollectGiftPaysNothing() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 0, 0, 0);
        w.collectGift("wreath-100", 10);
        int second = w.collectGift("wreath-100", 10);
        assertEquals(0, second);
        assertEquals(10, w.coins());
    }

    @Test
    void upgradeElfCappedAtMaxLevel() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 100000, 0, 0);
        // Upgrade from level 1 up to level 10 (9 upgrades).
        for (int i = 0; i < 9; i++) {
            assertTrue(w.upgradeElf(10));
        }
        assertEquals(PlayerWorkshop.MAX_ELF_LEVEL, w.elfLevel());
        // Further upgrades are rejected.
        assertFalse(w.upgradeElf(10));
        assertEquals(PlayerWorkshop.MAX_ELF_LEVEL, w.elfLevel());
    }

    @Test
    void upgradeElfRejectedWhenUnaffordable() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 5, 0, 0);
        assertFalse(w.upgradeElf(10));
        assertEquals(1, w.elfLevel());
        assertEquals(5, w.coins());
    }

    @Test
    void applyYieldAddsResourcesForElapsedTicks() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 0, 0, 0);
        w.setYieldBaseline(1000);
        w.applyYield(1100); // 100 ticks, level 1 -> yield 1/tick
        assertEquals(100, w.wood());
        assertEquals(100, w.candy());
        // No double counting.
        w.applyYield(1100);
        assertEquals(100, w.wood());
        assertEquals(100, w.candy());
    }

    @Test
    void applyYieldScalesWithElfLevel() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 0, 0, 0, 3);
        w.setYieldBaseline(0);
        w.applyYield(10); // 10 ticks, level 3 -> yield 3/tick
        assertEquals(30, w.wood());
        assertEquals(30, w.candy());
    }

    @Test
    void applyYieldIgnoresNonPositiveDelta() {
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 0, 0, 0);
        w.setYieldBaseline(100);
        w.applyYield(100);
        w.applyYield(50);
        assertEquals(0, w.wood());
        assertEquals(0, w.candy());
    }

    @Test
    void yieldDoesNotOverflowToNegative() {
        // Very large elapsed tick count should not underflow the resource count.
        PlayerWorkshop w = new PlayerWorkshop(UUID.randomUUID(), 0, 0, 0);
        w.setYieldBaseline(0);
        w.applyYield(2_000_000_000L);
        assertTrue(w.wood() >= 0);
        assertTrue(w.candy() >= 0);
    }
}

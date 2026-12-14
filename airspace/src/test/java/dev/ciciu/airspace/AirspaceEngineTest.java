package dev.ciciu.airspace;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link AirspaceEngine} gameplay rules. The engine is
 * deliberately free of Bukkit types, so these run against plain Java.
 */
class AirspaceEngineTest {

    private static AirspaceEngine.Config config() {
        return new AirspaceEngine.Config(
                List.of(
                        new AirspaceEngine.Ring("Ring 1", 0, 100, 0),
                        new AirspaceEngine.Ring("Ring 2", 40, 100, 30),
                        new AirspaceEngine.Ring("Ring 3", 80, 100, 60)),
                5.0,   // ringRadius
                1.0f,  // flySpeed (Player#setFlySpeed multiplier, -1 to 1)
                1.0f,  // walkSpeed (Player#setWalkSpeed multiplier, -1 to 1)
                300L   // maxRunTicks
        );
    }

    @Test
    void fullRunDeliversAllRingsAndRecordsBest() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");

        // Start the run at tick 100.
        AirspaceEngine.Run run = engine.startRun(uuid, 100);
        assertNotNull(run);
        assertEquals(3, engine.ringsRemaining(uuid));

        // Fly through each ring in order at its center.
        assertEquals(0, engine.deliverRing(uuid, 0, 100, 0, 110));   // ring 1
        assertEquals(2, engine.ringsRemaining(uuid));
        assertEquals(1, engine.deliverRing(uuid, 40, 100, 30, 120));  // ring 2
        assertEquals(1, engine.ringsRemaining(uuid));
        assertEquals(2, engine.deliverRing(uuid, 80, 100, 60, 130));  // ring 3 (final)

        // The run is finished and the best is recorded.
        assertTrue(run.finished());
        // Elapsed = (130 - 100) * 50ms = 1500ms.
        assertEquals(1500L, run.elapsedMs());
        assertEquals(1500L, engine.bestMs(uuid));
    }

    @Test
    void outOfOrderRingIsNotDelivered() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 100);

        // Fly straight to ring 2's center, but ring 1 is still next.
        // Ring 2 is at (40,100,30); it is not within ringRadius of ring 1's
        // center (0,100,0), so no delivery should happen.
        int delivered = engine.deliverRing(uuid, 40, 100, 30, 110);
        assertEquals(-1, delivered, "ring 2 should not count while ring 1 is still next");
        assertEquals(3, engine.ringsRemaining(uuid));
    }

    @Test
    void ringWithinRadiusButBeyondIsDelivered() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 100);

        // Ring 1 is at (0,100,0) with radius 5.0. A point 3 blocks away is a
        // hit; 6 blocks away is not.
        assertEquals(0, engine.deliverRing(uuid, 3, 100, 0, 110), "3 blocks away is within radius");
        // Now the next ring is ring 2 at (40,100,30). Check ring 2's radius.
        // A point 6 blocks from ring 2's center should NOT deliver.
        int delivered = engine.deliverRing(uuid, 40, 100, 36, 120); // 6 blocks from (40,100,30)
        assertEquals(-1, delivered, "6 blocks away is beyond radius");
    }

    @Test
    void exactlyAtRingRadiusDeliversJustBeyondDoesNot() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 100);

        // Ring 1 is at (0,100,0) with radius 5.0. Exactly 5.0 away is a hit,
        // 5.1 away is not.
        assertEquals(0, engine.deliverRing(uuid, 5.0, 100, 0, 110),
                "distance == radius counts as passing through");
        // After the hit, the next ring is ring 2 at (40,100,30). A point 5.1
        // away from it must not deliver, so only ring 1 was delivered and two
        // rings (2 and 3) remain.
        int delivered = engine.deliverRing(uuid, 45.1, 100, 30, 120);
        assertEquals(-1, delivered, "distance 5.1 > radius must not deliver");
        assertEquals(2, engine.ringsRemaining(uuid), "only ring 1 delivered, so 2 remain");
    }

    @Test
    void timeoutAtExactlyMaxRunTicksIsForceFinished() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 0);

        // Tick up to exactly maxRunTicks (300). The cap is ">= maxRunTicks",
        // so the run finishes at tick 300 and the tick 301 loop adds nothing.
        for (long t = 1; t <= 300; t++) {
            engine.tick(t);
        }
        assertTrue(engine.run(uuid).finished(), "run should be force-finished at exactly maxRunTicks");
        assertEquals(15000L, engine.run(uuid).elapsedMs());
        // Incomplete runs never set a personal best.
        assertEquals(0L, engine.bestMs(uuid));
        // One more tick keeps the run finished (no double handling).
        List<UUID> timedOut = engine.tick(301);
        assertTrue(timedOut.isEmpty(), "only one force-finish per run");
    }

    @Test
    void speedMultipliersAreClampedToPlayerRange() {
        // Player#setFlySpeed/setWalkSpeed only accept -1 to 1; out-of-range
        // config values must be clamped so the plugin never throws.
        AirspaceEngine engine = new AirspaceEngine(new AirspaceEngine.Config(
                List.of(), 5.0, 6.0f, 4.0f, 300L));
        assertEquals(1.0f, engine.config().flySpeed, "flySpeed > 1 clamps to 1.0");
        assertEquals(1.0f, engine.config().walkSpeed, "walkSpeed > 1 clamps to 1.0");
        engine = new AirspaceEngine(new AirspaceEngine.Config(
                List.of(), 5.0, 0.01f, 0.01f, 300L));
        assertEquals(0.1f, engine.config().flySpeed, "flySpeed < 0.1 clamps to 0.1");
        assertEquals(0.1f, engine.config().walkSpeed, "walkSpeed < 0.1 clamps to 0.1");
    }

    @Test
    void slowerRunClearsStaleNewBestFlag() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");

        // First run sets a new best.
        engine.startRun(uuid, 0);
        engine.deliverRing(uuid, 0, 100, 0, 10);
        engine.deliverRing(uuid, 40, 100, 30, 20);
        engine.deliverRing(uuid, 80, 100, 60, 30);
        assertTrue(engine.lastRunSetBest(uuid), "first run sets the flag");

        // A slower second run must not set a best, and must clear the stale
        // flag so the plugin does not announce a false "new best".
        engine.startRun(uuid, 1000);
        engine.deliverRing(uuid, 0, 100, 0, 1010);
        engine.deliverRing(uuid, 40, 100, 30, 1020);
        engine.deliverRing(uuid, 80, 100, 60, 1030);
        assertFalse(engine.lastRunSetBest(uuid), "slower run clears the flag");
        assertEquals(1500L, engine.bestMs(uuid), "best unchanged");
    }

    @Test
    void cannotStartRunForUnregisteredPlayer() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        // No register() call.
        assertNull(engine.startRun(uuid, 100));
    }

    @Test
    void cannotStartRunWhenCourseIsEmpty() {
        AirspaceEngine engine = new AirspaceEngine(new AirspaceEngine.Config(
                List.of(), 5.0, 1.0f, 1.0f, 300L));
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        assertNull(engine.startRun(uuid, 100), "no rings -> no run");
    }

    @Test
    void fasterRunSetsNewBestSlowerRunDoesNot() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");

        // First run: 100 ticks (5000ms).
        engine.startRun(uuid, 0);
        engine.deliverRing(uuid, 0, 100, 0, 20);
        engine.deliverRing(uuid, 40, 100, 30, 40);
        engine.deliverRing(uuid, 80, 100, 60, 100);
        assertEquals(5000L, engine.bestMs(uuid));

        // Second run: slower, 200 ticks (10000ms). Best must be unchanged.
        engine.startRun(uuid, 1000);
        engine.deliverRing(uuid, 0, 100, 0, 1100);
        engine.deliverRing(uuid, 40, 100, 30, 1500);
        engine.deliverRing(uuid, 80, 100, 60, 1200);
        assertEquals(5000L, engine.bestMs(uuid), "a slower run must not lower the best");

        // Third run: faster, 50 ticks (2500ms). Best must update.
        engine.startRun(uuid, 2000);
        engine.deliverRing(uuid, 0, 100, 0, 2020);
        engine.deliverRing(uuid, 40, 100, 30, 2030);
        engine.deliverRing(uuid, 80, 100, 60, 2050);
        assertEquals(2500L, engine.bestMs(uuid), "a faster run must set a new best");
    }

    @Test
    void maxRunTicksForceFinishesTheRun() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 0);

        // Tick well past maxRunTicks (300) without delivering.
        for (long t = 1; t <= 301; t++) {
            engine.tick(t);
        }
        // The run should now be force-finished at tick 300.
        assertTrue(engine.run(uuid).finished());
        // Elapsed = (300 - 0) * 50 = 15000ms.
        assertEquals(15000L, engine.run(uuid).elapsedMs());
        // A timed-out (incomplete) run must NOT set a personal best.
        assertEquals(0L, engine.bestMs(uuid));

        // A later completed run still records a best normally.
        engine.startRun(uuid, 1000);
        engine.deliverRing(uuid, 0, 100, 0, 1010);
        engine.deliverRing(uuid, 40, 100, 30, 1020);
        engine.deliverRing(uuid, 80, 100, 60, 1030);
        assertEquals(1500L, engine.bestMs(uuid), "completed run after a timeout records a best");
    }

    @Test
    void finishRunIsIdempotent() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 0);

        assertTrue(engine.finishRun(uuid, 100));
        // Calling again must not reset the best or double-count.
        assertFalse(engine.finishRun(uuid, 200));
        assertEquals(5000L, engine.bestMs(uuid)); // (100 - 0) * 50 = 5000
    }

    @Test
    void finalRingCompletionFlagsNewBestForAnnouncement() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 0);

        // The final ring delivery finishes the run and records the best.
        engine.deliverRing(uuid, 0, 100, 0, 10);
        engine.deliverRing(uuid, 40, 100, 30, 20);
        engine.deliverRing(uuid, 80, 100, 60, 30);
        assertTrue(engine.run(uuid).finished());
        assertTrue(engine.run(uuid).lastRunSetBest(),
                "first completed run must flag a new best so the plugin can announce it");
        assertEquals(1500L, engine.bestMs(uuid));

        // A slower second run must not flag a new best.
        engine.startRun(uuid, 1000);
        engine.deliverRing(uuid, 0, 100, 0, 1010);
        engine.deliverRing(uuid, 40, 100, 30, 1020);
        engine.deliverRing(uuid, 80, 100, 60, 1030);
        assertTrue(engine.run(uuid).finished());
        assertFalse(engine.run(uuid).lastRunSetBest(),
                "a slower run must not flag a new best");
        assertEquals(1500L, engine.bestMs(uuid));

        // Clearing the run (quit) resets the flag too.
        engine.clearRun(uuid);
        assertFalse(engine.run(uuid).lastRunSetBest(),
                "a cleared run must not keep a stale new-best flag");
    }

    @Test
    void quitClosesRunWithoutRecordingBest() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 0);
        // Player quits mid-run. The plugin calls clearRun; no finishRun is
        // invoked, so no new best is recorded, but the run is closed.
        engine.clearRun(uuid);
        // The run is closed (not started) and no best was set.
        assertTrue(engine.run(uuid).notStarted());
        assertEquals(0L, engine.bestMs(uuid));

        // A later completed run still records a best normally.
        engine.startRun(uuid, 1000);
        engine.deliverRing(uuid, 0, 100, 0, 1010);
        engine.deliverRing(uuid, 40, 100, 30, 1020);
        engine.deliverRing(uuid, 80, 100, 60, 1030);
        assertEquals(1500L, engine.bestMs(uuid));
    }

    @Test
    void timeoutClearsStaleNewBestFlag() {
        AirspaceEngine engine = new AirspaceEngine(config());
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");

        // First run sets a new best, which raises the announcement flag.
        engine.startRun(uuid, 0);
        engine.deliverRing(uuid, 0, 100, 0, 10);
        engine.deliverRing(uuid, 40, 100, 30, 20);
        engine.deliverRing(uuid, 80, 100, 60, 30);
        assertTrue(engine.lastRunSetBest(uuid), "first run sets the flag");
        assertEquals(1500L, engine.bestMs(uuid));

        // Start a second run and let it time out (no delivery). The abort must
        // clear the stale flag so the announcement reflects this run (which did
        // not set a best), not the previous one.
        engine.startRun(uuid, 1000);
        for (long t = 1; t <= 300; t++) {
            engine.tick(1000 + t);
        }
        assertTrue(engine.run(uuid).finished(), "run was force-finished");
        assertFalse(engine.lastRunSetBest(uuid), "timeout clears the stale new-best flag");
        assertEquals(1500L, engine.bestMs(uuid), "best unchanged by the timeout");
    }
}

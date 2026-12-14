package dev.ciciu.frosthaven;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link FrosthavenEngine} gameplay rules. The engine is
 * deliberately free of Bukkit types, so these run against plain Java.
 */
class FrosthavenEngineTest {

    private static FrosthavenEngine.Config config() {
        return new FrosthavenEngine.Config(
                /* starTarget */ 100,
                /* jobInterval */ 1200,
                /* jobDuration */ 600,
                /* jobPoints */ 10,
                /* requestSize */ 12,
                /* rewardPoints */ 25,
                /* reputationReward */ 5,
                /* dailyQuota */ 30,
                /* pointsPerHelp */ 1,
                /* maxReputation */ 100);
    }

    @Test
    void scheduledJobStartsAndFinishesOnSchedule() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        // First tick: a job starts immediately (lastJobStartTick == 0).
        engine.tick(1);
        FrosthavenEngine.JobInfo job = engine.currentJob();
        assertTrue(job != null, "a job should be running after the first tick");
        assertEquals(FrosthavenEngine.Job.BAKE_COOKIES, job.job);

        // The job runs for jobDuration (600) ticks. Before that, no finish.
        for (int t = 2; t < 600; t++) {
            engine.tick(t);
        }
        // At t = 600, nowTicks - jobStartedTick == 599, not yet finished.
        assertEquals(FrosthavenEngine.Job.BAKE_COOKIES, engine.currentJob().job);

        // At t = 601, nowTicks - jobStartedTick == 600 >= jobDuration: finished.
        // The finished job adds its points, and the schedule then waits until
        // jobInterval ticks after the job's start before starting the next job.
        engine.tick(601);
        assertTrue(engine.currentJob() == null, "the job finished; the next one is pending");
        assertEquals(10, engine.starPoints());

        // The next job starts jobInterval ticks after the previous job started
        // (it started at t = 1, so the next starts at t = 1 + 1200).
        for (int t = 602; t < 1 + config().jobInterval; t++) {
            engine.tick(t);
        }
        assertTrue(engine.currentJob() == null, "no job before the interval elapses");
        engine.tick(1 + config().jobInterval);
        assertEquals(FrosthavenEngine.Job.WRAP_GIFTS, engine.currentJob().job);
    }

    @Test
    void nextJobWaitsTheFullIntervalAfterStart() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);
        engine.tick(1); // job starts at t=1

        // Let the first job finish (at t=601).
        for (int t = 2; t <= 601; t++) {
            engine.tick(t);
        }
        // Right after the finish, no new job has started yet.
        assertTrue(engine.currentJob() == null, "no job between finish and interval");

        // The next job starts jobInterval ticks after the previous job STARTED
        // (it started at t = 1, so the next starts at t = 1 + 1200).
        for (int t = 602; t < 1 + config().jobInterval; t++) {
            engine.tick(t);
        }
        assertTrue(engine.currentJob() == null, "no job before the interval elapses");
        engine.tick(1 + config().jobInterval);
        assertEquals(FrosthavenEngine.Job.WRAP_GIFTS, engine.currentJob().job);
        assertEquals(1 + config().jobInterval, engine.jobStartedTick());
    }

    @Test
    void jobsRotateThroughTheSchedule() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        // Tick through several job cycles. The next job starts jobInterval
        // ticks after the previous one started, so the period from one job
        // start to the next is jobInterval (1200). With the default config
        // (1200/600) the 4th job (hang lights) runs from tick 2401 to 3001;
        // tick to 2500, inside that job, so the assertions below see a
        // running job (not the 600-tick gap between jobs).
        int endTick = 1 + 3 * config().jobInterval + 100;
        for (int t = 1; t <= endTick; t++) {
            engine.tick(t);
        }
        // The 4th job on the schedule should be running.
        assertEquals(FrosthavenEngine.Job.HANG_LIGHTS, engine.currentJob().job);
        // After cycling, the star should have accumulated points from
        // finished jobs.
        assertTrue(engine.starPoints() > 0);
        // The job should still be running (the schedule never stops).
        assertTrue(engine.currentJob() != null);
    }

    @Test
    void helpAddsStarPointsAndContributesToSupply() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");

        // Help once: +1 star, +1 supply.
        assertTrue(engine.help(uuid, 1));
        assertEquals(1, engine.starPoints());
        assertEquals(1, engine.playerHelpUsed(uuid));
        assertEquals(11, engine.supply().remaining()); // 12 - 1
    }

    @Test
    void helpIsRejectedWhenQuotaIsExhausted() {
        // Use a large request (1000) so the supply request cannot be
        // fulfilled before the quota runs out; the only way to be rejected
        // here is the exhausted quota.
        FrosthavenEngine engine = new FrosthavenEngine(new FrosthavenEngine.Config(
                100, 1200, 600, 10, 1000, 25, 5, 30, 1, 100));
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");

        // Spend the full daily quota (30).
        for (int i = 0; i < 30; i++) {
            assertTrue(engine.help(uuid, 1));
        }
        assertEquals(30, engine.playerHelpUsed(uuid));
        // The 31st help is rejected (no quota left).
        assertFalse(engine.help(uuid, 1));
        assertEquals(30, engine.playerHelpUsed(uuid));
        // Star points: 30 from help; the request is not fulfilled, so no
        // reward points.
        assertEquals(30, engine.starPoints());
    }

    @Test
    void helpIsRejectedWhenSupplyRequestIsAlreadyFulfilled() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");

        // Contribute all 12 units, fulfilling the request.
        for (int i = 0; i < 12; i++) {
            assertTrue(engine.help(uuid, 1));
        }
        assertTrue(engine.supply().fulfilled());
        int starBefore = engine.starPoints();
        // Further help is rejected: the daily request is done, so no more
        // star points are earned today.
        assertFalse(engine.help(uuid, 1));
        assertEquals(12, engine.playerHelpUsed(uuid));
        assertEquals(starBefore, engine.starPoints());
    }

    @Test
    void helpIsRejectedForUnregisteredPlayer() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        // No player registered with this uuid.
        assertFalse(engine.help(uuid, 1));
    }

    @Test
    void helpIgnoresNonPositivePoints() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");

        assertFalse(engine.help(uuid, 0));
        assertFalse(engine.help(uuid, -5));
        assertEquals(0, engine.playerHelpUsed(uuid));
        assertEquals(0, engine.starPoints());
    }

    @Test
    void supplyFulfillmentGrantsPointsAndReputation() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        engine.player(alice, "Alice");
        engine.player(bob, "Bob");

        // Alice contributes all 12 units, fulfilling the request.
        for (int i = 0; i < 12; i++) {
            assertTrue(engine.help(alice, 1));
        }
        // The request is now fulfilled.
        assertTrue(engine.supply().fulfilled());
        // Village earned the reward points (12 from Alice's help + 25 reward).
        assertEquals(12 + 25, engine.starPoints());
        // Alice (who contributed) earned reputation.
        assertEquals(5, engine.playerReputation(alice));
        // Bob (who did not contribute) did not.
        assertEquals(0, engine.playerReputation(bob));
    }

    @Test
    void supplyCannotBeOverFulfilled() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");

        // Contribute past the request size directly; it should clamp to the
        // size instead of over-fulfilling.
        for (int i = 0; i < 20; i++) {
            engine.contributeToSupply(uuid, 1);
        }
        assertEquals(12, engine.supply().collected); // clamped to size
        assertEquals(0, engine.supply().remaining());
    }

    @Test
    void fulfilledRequestCannotBeRewardedTwice() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");

        // Fulfill the request: the village earns the reward and Alice gains
        // reputation.
        for (int i = 0; i < 12; i++) {
            assertTrue(engine.help(uuid, 1));
        }
        assertTrue(engine.supply().fulfilled());
        assertEquals(12 + 25, engine.starPoints());
        assertEquals(5, engine.playerReputation(uuid));

        // Further contributions after fulfillment must not grant the reward
        // again.
        assertTrue(engine.contributeToSupply(uuid, 1)); // still "fulfilled"
        assertEquals(12 + 25, engine.starPoints());
        assertEquals(5, engine.playerReputation(uuid));
    }

    @Test
    void dailyRolloverRefillsQuotaAndRollsNewRequest() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");

        // Spend 10 of the quota on day 0.
        for (int i = 0; i < 10; i++) {
            engine.help(uuid, 1);
        }
        assertEquals(10, engine.playerHelpUsed(uuid));

        // Advance to the next day (tick 24000 = day 1). This triggers the
        // rollover.
        for (long t = 1; t <= FrosthavenEngine.TICKS_PER_DAY; t++) {
            engine.tick(t);
        }

        // Quota refilled, request rolled over to day 1.
        assertEquals(0, engine.playerHelpUsed(uuid));
        assertEquals(1L, engine.supply().dayIndex);
        assertEquals(12, engine.supply().remaining()); // fresh request
    }

    @Test
    void loadAfterMidnightRollsOverStaleRequest() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");
        // Do some work on day 0.
        for (int i = 0; i < 10; i++) {
            engine.help(uuid, 1);
        }
        assertEquals(10, engine.playerHelpUsed(uuid));

        // Persist, then reload as if the server was offline across midnight:
        // the saved request belongs to day 0, and the current day is 1.
        FrosthavenEngine reloaded = FrosthavenEngine.fromMap(config(), engine.toMap());
        reloaded.initialize(FrosthavenEngine.TICKS_PER_DAY);

        // The stale request is rolled over and the quota is refilled.
        assertEquals(1L, reloaded.supply().dayIndex);
        assertEquals(12, reloaded.supply().remaining()); // fresh request
        assertEquals(0, reloaded.playerHelpUsed(uuid));
        // Star points carry over (the request was not fulfilled, so no
        // reward); reputation is untouched.
        assertEquals(10, reloaded.starPoints());
        assertEquals(0, reloaded.playerReputation(uuid));
    }

    @Test
    void resetClearsAllStateAndKeepsTheEngine() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");
        for (int i = 0; i < 5; i++) {
            engine.help(uuid, 1);
        }
        assertEquals(5, engine.starPoints());

        // Reset on day 2: everything is cleared and a fresh request for day
        // 2 is created.
        engine.reset(2 * FrosthavenEngine.TICKS_PER_DAY);

        assertEquals(0, engine.starPoints());
        assertFalse(engine.starUnlocked());
        assertNull(engine.currentJob());
        assertEquals(0, engine.playerCount());
        assertEquals(2L, engine.supply().dayIndex);
        assertEquals(12, engine.supply().remaining());

        // The engine still works after the reset.
        engine.player(uuid, "Alice");
        assertTrue(engine.help(uuid, 1));
        assertEquals(1, engine.playerHelpUsed(uuid));
    }

    @Test
    void starUnlocksAtTarget() {
        // Use a config where each help gives 2 points, so 50 helps = 100.
        // The daily quota is high enough to allow all 50 helps, and the
        // supply request is large enough that it does not fulfill mid-way
        // (requestSize 1000), so only the per-help points count.
        FrosthavenEngine engine = new FrosthavenEngine(new FrosthavenEngine.Config(
                100, 1200, 600, 10, 1000, 25, 5, 100, 2, 100));
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");
        for (int i = 0; i < 50; i++) {
            engine.help(uuid, 1); // 2 points each
        }
        assertTrue(engine.starUnlocked());
        assertEquals(100, engine.starPoints());
    }

    @Test
    void dialogueChangesWithHour() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        String morning = engine.dialogue(1000); // hour 1
        String night = engine.dialogue(10000); // hour 10
        // The lines should differ by time of day.
        assertFalse(morning.equals(night));
    }

    @Test
    void fromMapAndToMapRoundTrip() {
        FrosthavenEngine engine = new FrosthavenEngine(config());
        engine.initialize(0);

        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");
        engine.help(uuid, 5);

        java.util.Map<String, Object> map = engine.toMap();
        FrosthavenEngine reloaded = FrosthavenEngine.fromMap(config(), map);

        assertEquals(5, reloaded.playerHelpUsed(uuid));
        assertEquals(25, reloaded.playerHelpRemaining(uuid));
        assertEquals(5, reloaded.starPoints());
        // Supply request state is preserved.
        assertEquals(5, reloaded.supply().collected);
        assertEquals(12 - 5, reloaded.supply().remaining());
    }

    @Test
    void fromMapHandlesCorruptValues() {
        java.util.Map<String, Object> map = new java.util.HashMap<>();
        map.put("starPoints", "not-a-number");
        map.put("starUnlocked", 123);
        map.put("players", "garbage");
        FrosthavenEngine engine = FrosthavenEngine.fromMap(config(), map);
        assertEquals(0, engine.starPoints());
        assertFalse(engine.starUnlocked());
        assertEquals(0, engine.playerCount());
    }

    @Test
    void fromMapWithNullMapReturnsDefaults() {
        FrosthavenEngine engine = FrosthavenEngine.fromMap(config(), null);
        assertEquals(0, engine.starPoints());
        assertFalse(engine.starUnlocked());
        assertEquals(0, engine.playerCount());
        // A fresh engine has no supply request until initialize() is called.
        assertEquals(null, engine.supply());
    }
}

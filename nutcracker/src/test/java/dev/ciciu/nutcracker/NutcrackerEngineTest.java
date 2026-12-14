package dev.ciciu.nutcracker;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link NutcrackerEngine}. The engine is deliberately free of
 * Bukkit types, so these tests run against plain Java only.
 */
class NutcrackerEngineTest {

    /** A fixed set of N dummy fighters. */
    private static List<NutcrackerEngine.Fighter> fighters(int n) {
        List<NutcrackerEngine.Fighter> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            UUID id = UUID.randomUUID();
            list.add(fighter(id, "Fighter" + i));
        }
        return list;
    }

    private static NutcrackerEngine.Fighter fighter(UUID id, String name) {
        return new NutcrackerEngine.Fighter() {
            @Override
            public UUID getUuid() {
                return id;
            }

            @Override
            public String getName() {
                return name;
            }

            @Override
            public double distanceTo(double x, double y, double z) {
                return 0;
            }
        };
    }

    /** A config with small, easy-to-reason-about numbers. */
    private static NutcrackerEngine.Config config() {
        return new NutcrackerEngine.Config(
                /* bossMaxHealth */ 100.0,
                /* phaseUptickThreshold */ 0.6,
                /* phaseOverdrivenThreshold */ 0.3,
                /* windupAttackInterval */ 10,
                /* uptickAttackInterval */ 5,
                /* overdrivenAttackInterval */ 3,
                /* windupDamage */ 2.0,
                /* uptickDamage */ 3.0,
                /* overdrivenDamage */ 4.0,
                /* telegraphTicks */ 4,
                /* maxTick */ 100,
                /* minFighters */ 1,
                /* maxFighters */ 16,
                /* attackRange */ 4.0);
    }

    @Test
    void victory_whenBossIsReducedToZeroHealth() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertThrows(IllegalArgumentException.class, () -> engine.start(null));
        assertTrue(engine.start(fighters(3)));
        assertEquals(NutcrackerEngine.Phase.WINDUP, engine.phase());
        assertEquals(100.0, engine.bossHealth());

        // Deal damage until the boss is dead.
        double health = engine.bossHealth();
        while (health > 0) {
            health = engine.damageBoss(10.0);
        }
        // The engine marks the boss dead on the next tick (single source of
        // truth), so the encounter ends on the tick after the killing hit.
        NutcrackerEngine.State state = engine.tick();
        assertNotNull(state);
        assertTrue(state.bossDead());
        assertTrue(engine.bossDead());
        assertEquals(0.0, engine.bossHealth());
        assertFalse(state.attackHappened());
        // Once dead, further damage is a no-op.
        assertEquals(0.0, engine.damageBoss(999.0));
    }

    @Test
    void startIsRejected_whenFighterCountIsBelowMinimum() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        // Zero fighters is below minFighters (1).
        assertFalse(engine.start(fighters(0)));
        assertFalse(engine.running());
        // And starting again while already running is rejected too.
        assertTrue(engine.start(fighters(1)));
        assertFalse(engine.start(fighters(2)));
        // The engine kept the original fighter list.
        assertEquals(1, engine.fighters().size());
    }

    @Test
    void startIsRejected_whenFighterCountExceedsMaximum() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertFalse(engine.start(fighters(17)));
        assertFalse(engine.running());
    }

    @Test
    void timeoutEndsEncounterWhenMaxTickReached() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(2)));
        // Tick exactly to maxTick; the encounter should stop.
        for (int i = 0; i < config().maxTick; i++) {
            engine.tick();
        }
        assertFalse(engine.running());
        // No further ticks produce a state.
        assertNull(engine.tick());
    }

    @Test
    void phasesAdvanceAsHealthDropsBelowThresholds() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));
        // Start in WINDUP.
        assertEquals(NutcrackerEngine.Phase.WINDUP, engine.phase());

        // Drop below the uptick threshold (0.6 * 100 = 60).
        engine.damageBoss(45.0); // health 55
        engine.tick();
        assertEquals(NutcrackerEngine.Phase.UPTICK, engine.phase());

        // Drop below the overdriven threshold (0.3 * 100 = 30).
        engine.damageBoss(30.0); // health 25
        engine.tick();
        assertEquals(NutcrackerEngine.Phase.OVERDRIVEN, engine.phase());

        // Phase damage reflects the current phase.
        assertEquals(4.0, engine.currentDamage());
    }

    @Test
    void damageIsClampedToZero() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));
        // Overkill should not make health negative.
        engine.damageBoss(1000.0);
        assertEquals(0.0, engine.bossHealth());
        // Death is finalized on the next tick.
        NutcrackerEngine.State state = engine.tick();
        assertNotNull(state);
        assertTrue(engine.bossDead());
        // healthFraction is clamped to [0, 1].
        assertEquals(0.0, state.healthFraction());
    }

    @Test
    void fighterJoinAndLeaveAreTracked() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));
        assertEquals(1, engine.fighters().size());

        UUID extra = UUID.randomUUID();
        engine.addFighter(fighter(extra, "Extra"));
        assertEquals(2, engine.fighters().size());

        engine.removeFighter(extra);
        assertEquals(1, engine.fighters().size());

        // Fighters added while not running are ignored.
        engine.abort();
        engine.addFighter(fighter(UUID.randomUUID(), "Late"));
        assertEquals(1, engine.fighters().size());
    }

    @Test
    void tickReturnsNullWhenNotRunning() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertNull(engine.tick());
    }

    @Test
    void nullConfigIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new NutcrackerEngine(null));
    }

    @Test
    void invalidConfigIsRejected() {
        // Zero max health would make the boss dead on spawn.
        assertThrows(IllegalArgumentException.class, () ->
                new NutcrackerEngine(configWith(0.0, 1, 1, 100, 1, 1)));
        // More minimum fighters than maximum is incoherent.
        assertThrows(IllegalArgumentException.class, () ->
                new NutcrackerEngine(configWith(100.0, 2, 1, 100, 1, 1)));
        // A zero attack interval would make the boss attack every tick.
        assertThrows(IllegalArgumentException.class, () ->
                new NutcrackerEngine(configWith(100.0, 1, 1, 100, 0, 1)));
        // A non-positive timeout removes the safe end of the encounter.
        assertThrows(IllegalArgumentException.class, () ->
                new NutcrackerEngine(configWith(100.0, 1, 1, 0, 1, 1)));
        // Negative attack range is incoherent.
        assertThrows(IllegalArgumentException.class, () ->
                new NutcrackerEngine(configWith(100.0, 1, 1, 100, 1, -1)));
    }

    /**
     * Builds a config based on the defaults, overriding only the fields that
     * matter for the case under test: bossMaxHealth, minFighters,
     * maxFighters, windupAttackInterval, maxTick, attackRange.
     */
    private static NutcrackerEngine.Config configWith(double bossMaxHealth,
            int minFighters, int maxFighters, int windupAttackInterval,
            int maxTick, double attackRange) {
        NutcrackerEngine.Config base = config();
        return new NutcrackerEngine.Config(
                bossMaxHealth,
                base.phaseUptickThreshold,
                base.phaseOverdrivenThreshold,
                windupAttackInterval,
                base.uptickAttackInterval,
                base.overdrivenAttackInterval,
                base.windupDamage,
                base.uptickDamage,
                base.overdrivenDamage,
                base.telegraphTicks,
                maxTick,
                minFighters,
                maxFighters,
                attackRange);
    }

    @Test
    void phaseChangedIsFlaggedOnlyOnTransition() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));

        // No change on the first tick.
        NutcrackerEngine.State s = engine.tick();
        assertNotNull(s);
        assertFalse(s.phaseChanged());

        // Cross the uptick threshold; the phase change is flagged on the
        // next tick, and only on that tick.
        engine.damageBoss(45.0); // health 55, below 60
        s = engine.tick();
        assertEquals(NutcrackerEngine.Phase.UPTICK, s.phase());
        assertTrue(s.phaseChanged());

        s = engine.tick();
        assertFalse(s.phaseChanged());

        // Cross the overdriven threshold.
        engine.damageBoss(30.0); // health 25, below 30
        s = engine.tick();
        assertEquals(NutcrackerEngine.Phase.OVERDRIVEN, s.phase());
        assertTrue(s.phaseChanged());
    }

    @Test
    void phaseChangesAtExactThresholdBoundary() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));

        // Health exactly at the uptick threshold (60.0). The engine advances
        // at health <= threshold, so exactly 60.0 is the boundary and advances.
        engine.damageBoss(40.0); // health 60.0
        engine.tick();
        assertEquals(NutcrackerEngine.Phase.UPTICK, engine.phase());

        // Just above the threshold stays WINDUP.
        NutcrackerEngine engine2 = new NutcrackerEngine(config());
        assertTrue(engine2.start(fighters(1)));
        engine2.damageBoss(39.9); // health 60.1, above 60.0
        engine2.tick();
        assertEquals(NutcrackerEngine.Phase.WINDUP, engine2.phase());
    }

    @Test
    void attackHappenedOnlyOnSwingAfterWindup() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));

        // Wait the full windup attack interval (10 ticks): no attack yet,
        // but the wind-up starts on the last tick of the wait.
        for (int i = 0; i < 9; i++) {
            NutcrackerEngine.State s = engine.tick();
            assertFalse(s.attackHappened());
        }
        // Tick 10: the wait is up, the wind-up starts (no attack yet).
        NutcrackerEngine.State s = engine.tick();
        assertFalse(s.attackHappened());
        assertTrue(s.telegraphStarted());

        // Wind-up lasts 4 ticks; the swing lands when it reaches 0.
        s = engine.tick(); // telegraph 4 -> 3
        assertFalse(s.attackHappened());
        s = engine.tick(); // 3 -> 2
        assertFalse(s.attackHappened());
        s = engine.tick(); // 2 -> 1
        assertFalse(s.attackHappened());
        s = engine.tick(); // 1 -> 0: swing
        assertTrue(s.attackHappened());
        assertFalse(s.telegraphStarted());

        // After the swing, the next cycle begins: the wait resumes (10 ticks),
        // and a new wind-up is scheduled. No immediate second attack.
        s = engine.tick();
        assertFalse(s.attackHappened());
        assertFalse(s.telegraphStarted());
    }

    @Test
    void addFighterIsRejectedAtMaxFighters() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        // Start with maxFighters (16) fighters.
        assertTrue(engine.start(fighters(16)));
        assertEquals(16, engine.fighters().size());

        // A 17th fighter is rejected and the list stays at the cap.
        assertFalse(engine.addFighter(fighter(UUID.randomUUID(), "Late")));
        assertEquals(16, engine.fighters().size());
    }

    @Test
    void damageBossIgnoresNonPositiveDamage() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));
        assertEquals(100.0, engine.bossHealth());
        // Zero and negative damage must not change health or kill the boss.
        assertEquals(100.0, engine.damageBoss(0.0));
        assertEquals(100.0, engine.damageBoss(-5.0));
        assertFalse(engine.bossDead());
    }

    /**
     * Failure case: the boss must only strike on the swing tick that ends the
     * wind-up, never during the wind-up itself. This is the dodge mechanic —
     * if damage were dealt mid-windup the encounter would be undodgeable.
     * Over one full cycle (wait + windup + swing) exactly one swing must occur.
     */
    @Test
    void onlyOneSwingPerFullCycleAndNeverDuringWindup() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));

        // One full cycle = wait (10) + wind-up (4) = 14 ticks; the swing lands
        // on the 14th tick. Count swings and verify the cadence holds for
        // two cycles, with no swing during any wind-up tick.
        int swings = 0;
        for (int i = 0; i < 2 * (config().windupAttackInterval + config().telegraphTicks); i++) {
            NutcrackerEngine.State s = engine.tick();
            if (s.attackHappened()) {
                swings++;
                // A swing must always coincide with the wind-up reaching zero.
                assertEquals(0, s.telegraphTicksLeft());
            }
            // While the wind-up is active (still > 0) the boss must not swing.
            if (s.telegraphTicksLeft() > 0) {
                assertFalse(s.attackHappened());
            }
        }
        assertEquals(2, swings);
    }

    /**
     * Boundary case: the encounter must end at exactly maxTick, not before and
     * not after. Ticking one tick short keeps it running; the final tick ends
     * it.
     */
    @Test
    void timeoutEndsAtExactlyMaxTickNotBeforeOrAfter() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        assertTrue(engine.start(fighters(1)));

        // One tick short of maxTick: still running.
        for (int i = 0; i < config().maxTick - 1; i++) {
            engine.tick();
        }
        assertTrue(engine.running());

        // The final tick (maxTick) ends the encounter.
        engine.tick();
        assertFalse(engine.running());
        assertNull(engine.tick());
    }

    /**
     * Boundary case: a fighter joining exactly at the cap is accepted, the one
     * past the cap is rejected, and the list stays at the cap.
     */
    @Test
    void addFighterBoundaryAtExactCap() {
        NutcrackerEngine engine = new NutcrackerEngine(config());
        // Start with one fewer than the cap so the cap is still reachable.
        assertTrue(engine.start(fighters(config().maxFighters - 1)));
        assertEquals(config().maxFighters - 1, engine.fighters().size());

        // The fighter that reaches the cap is accepted.
        assertTrue(engine.addFighter(fighter(UUID.randomUUID(), "AtCap")));
        assertEquals(config().maxFighters, engine.fighters().size());

        // The next one is rejected and the list stays at the cap.
        assertFalse(engine.addFighter(fighter(UUID.randomUUID(), "OverCap")));
        assertEquals(config().maxFighters, engine.fighters().size());
    }
}

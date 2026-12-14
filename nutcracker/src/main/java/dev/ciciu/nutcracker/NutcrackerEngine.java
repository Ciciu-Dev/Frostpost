package dev.ciciu.nutcracker;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Game rules for the Clockwork Nutcracker encounter.
 * <p>
 * Deliberately free of Bukkit types so the rules can be unit tested in
 * isolation. The engine counts its own ticks (one call to {@link #tick()}
 * equals one server tick). The plugin layer adapts the outcome to the real
 * server (spawn, particles, sounds, boss bar).
 */
public final class NutcrackerEngine {

    private static final Logger LOG = Logger.getLogger(NutcrackerEngine.class.getName());

    public enum Phase {
        /** Calm clockwork: slow attacks, modest damage. */
        WINDUP,
        /** The nutcracker winds up and the damage climbs. */
        UPTICK,
        /** The clockwork overdriven: fast, heavy, but it cracks. */
        OVERDRIVEN
    }

    public enum EndResult {
        VICTORY,
        TIMEOUT,
        ABORTED,
        FLED
    }

    /** A player in the encounter; only identity and distance matter to the rules. */
    public interface Fighter {
        UUID getUuid();

        String getName();

        double distanceTo(double x, double y, double z);
    }

    /** One frame of the encounter as reported to the plugin layer. */
    public static final class State {
        private final Phase phase;
        private final double bossHealth;
        private final double bossMaxHealth;
        private final long attackTicksLeft;
        private final long telegraphTicksLeft;
        private final boolean attackHappened;
        private final boolean bossDead;
        private final long ticksElapsed;
        private final boolean phaseChanged;
        private final boolean telegraphStarted;

        State(Phase phase, double bossHealth, double bossMaxHealth, long attackTicksLeft,
                long telegraphTicksLeft, boolean attackHappened, boolean bossDead, long ticksElapsed,
                boolean phaseChanged, boolean telegraphStarted) {
            this.phase = phase;
            this.bossHealth = bossHealth;
            this.bossMaxHealth = bossMaxHealth;
            this.attackTicksLeft = attackTicksLeft;
            this.telegraphTicksLeft = telegraphTicksLeft;
            this.attackHappened = attackHappened;
            this.bossDead = bossDead;
            this.ticksElapsed = ticksElapsed;
            this.phaseChanged = phaseChanged;
            this.telegraphStarted = telegraphStarted;
        }

        public Phase phase() {
            return phase;
        }

        public double bossHealth() {
            return bossHealth;
        }

        public double bossMaxHealth() {
            return bossMaxHealth;
        }

        public long attackTicksLeft() {
            return attackTicksLeft;
        }

        public long telegraphTicksLeft() {
            return telegraphTicksLeft;
        }

        /** True when the boss struck this tick. */
        public boolean attackHappened() {
            return attackHappened;
        }

        public boolean bossDead() {
            return bossDead;
        }

        public long ticksElapsed() {
            return ticksElapsed;
        }

        /** True when the phase changed on this tick. */
        public boolean phaseChanged() {
            return phaseChanged;
        }

        /** True when the boss started winding up (telegraphing) its next attack. */
        public boolean telegraphStarted() {
            return telegraphStarted;
        }

        /** The fraction of max health remaining, clamped to [0, 1]. */
        public double healthFraction() {
            if (bossMaxHealth <= 0) {
                return 0;
            }
            return clamp(bossHealth / bossMaxHealth, 0, 1);
        }
    }

    public static final class Config {
        public final double bossMaxHealth;
        public final double phaseUptickThreshold;
        public final double phaseOverdrivenThreshold;
        public final int windupAttackInterval;
        public final int uptickAttackInterval;
        public final int overdrivenAttackInterval;
        public final double windupDamage;
        public final double uptickDamage;
        public final double overdrivenDamage;
        public final int telegraphTicks;
        public final int maxTick;
        public final int minFighters;
        public final int maxFighters;
        public final double attackRange;

        public Config(double bossMaxHealth, double phaseUptickThreshold, double phaseOverdrivenThreshold,
                int windupAttackInterval, int uptickAttackInterval, int overdrivenAttackInterval,
                double windupDamage, double uptickDamage, double overdrivenDamage,
                int telegraphTicks, int maxTick, int minFighters, int maxFighters, double attackRange) {
            this.bossMaxHealth = bossMaxHealth;
            this.phaseUptickThreshold = phaseUptickThreshold;
            this.phaseOverdrivenThreshold = phaseOverdrivenThreshold;
            this.windupAttackInterval = windupAttackInterval;
            this.uptickAttackInterval = uptickAttackInterval;
            this.overdrivenAttackInterval = overdrivenAttackInterval;
            this.windupDamage = windupDamage;
            this.uptickDamage = uptickDamage;
            this.overdrivenDamage = overdrivenDamage;
            this.telegraphTicks = telegraphTicks;
            this.maxTick = maxTick;
            this.minFighters = minFighters;
            this.maxFighters = maxFighters;
            this.attackRange = attackRange;
        }
    }

    private final Config config;
    private Phase phase;
    private double bossHealth;
    private long attackTicksLeft;
    private long telegraphTicksLeft;
    private long ticksElapsed;
    private boolean running;
    private boolean bossDead;
    private final List<Fighter> fighters = new ArrayList<>();

    public NutcrackerEngine(Config config) {
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        if (config.bossMaxHealth <= 0
                || config.minFighters < 1
                || config.minFighters > config.maxFighters
                || config.windupAttackInterval <= 0
                || config.uptickAttackInterval <= 0
                || config.overdrivenAttackInterval <= 0
                || config.telegraphTicks < 0
                || config.maxTick <= 0
                || config.attackRange < 0) {
            throw new IllegalArgumentException("invalid nutcracker config");
        }
        this.config = config;
    }

    /**
     * Starts the encounter.
     *
     * @param fighters the fighters to start with; must not be null
     * @return true if the encounter started, false if the rules reject it
     *         (wrong fighter count, or already running).
     * @throws IllegalArgumentException if fighters is null
     */
    public boolean start(List<Fighter> fighters) {
        if (fighters == null) {
            throw new IllegalArgumentException("fighters must not be null");
        }
        if (running) {
            return false;
        }
        if (fighters.size() < config.minFighters
                || fighters.size() > config.maxFighters) {
            return false;
        }
        this.fighters.clear();
        for (Fighter f : fighters) {
            this.fighters.add(f);
        }
        this.phase = Phase.WINDUP;
        this.bossHealth = config.bossMaxHealth;
        this.attackTicksLeft = config.windupAttackInterval;
        this.telegraphTicksLeft = 0; // No wind-up yet; the first swing waits attackTicksLeft.
        this.ticksElapsed = 0;
        this.running = true;
        this.bossDead = false;
        return true;
    }

    /** A defensive copy; the caller cannot mutate the fighter list. */
    public List<Fighter> fighters() {
        return new ArrayList<>(fighters);
    }

    public Phase phase() {
        return phase;
    }

    public double bossHealth() {
        return bossHealth;
    }

    public double bossMaxHealth() {
        return config.bossMaxHealth;
    }

    public Config getConfig() {
        return config;
    }

    public long ticksElapsed() {
        return ticksElapsed;
    }

    public boolean running() {
        return running;
    }

    public boolean bossDead() {
        return bossDead;
    }

    /**
     * Advances the encounter by one tick.
     *
     * @return the new state, or null if the encounter is not running.
     */
    public State tick() {
        if (!running) {
            return null;
        }
        ticksElapsed++;

        boolean attackHappened = false;
        boolean phaseChanged = false;
        boolean telegraphStarted = false;

        // The boss is dead as soon as health reaches zero; the decision is
        // made here so callers (damage handling, entity death) never double-
        // count the death.
        if (!bossDead && bossHealth <= 0) {
            bossHealth = 0;
            bossDead = true;
        }

        // Phase changes only happen when the boss drops below a threshold.
        if (!bossDead && phase == Phase.WINDUP && bossHealth <= config.bossMaxHealth * config.phaseUptickThreshold) {
            phase = Phase.UPTICK;
            attackTicksLeft = config.uptickAttackInterval;
            telegraphTicksLeft = config.telegraphTicks;
            phaseChanged = true;
            telegraphStarted = true;
        } else if (!bossDead && phase == Phase.UPTICK && bossHealth <= config.bossMaxHealth * config.phaseOverdrivenThreshold) {
            phase = Phase.OVERDRIVEN;
            attackTicksLeft = config.overdrivenAttackInterval;
            telegraphTicksLeft = config.telegraphTicks;
            phaseChanged = true;
            telegraphStarted = true;
        }

        // Attack cadence: the boss waits attackTicksLeft ticks (no windup),
        // then winds up (telegraph) for telegraphTicks, then swings. The
        // windup precedes the swing so players can dodge.
        if (!bossDead) {
            if (telegraphTicksLeft > 0) {
                // Wind-up in progress; the swing lands once it reaches 0.
                telegraphTicksLeft--;
                if (telegraphTicksLeft == 0) {
                    attackHappened = true;
                    // Reset the wait so the wait → wind-up → swing cycle repeats.
                    attackTicksLeft = currentInterval();
                }
            } else if (attackTicksLeft > 0) {
                attackTicksLeft--;
                if (attackTicksLeft == 0) {
                    // Start the wind-up for the next swing.
                    telegraphTicksLeft = config.telegraphTicks;
                    telegraphStarted = true;
                }
            }
        }

        // Safe timeout: the encounter ends on its own.
        if (ticksElapsed >= config.maxTick) {
            running = false;
        }

        return new State(phase, bossHealth, config.bossMaxHealth, attackTicksLeft,
                telegraphTicksLeft, attackHappened, bossDead, ticksElapsed, phaseChanged, telegraphStarted);
    }

    private int currentInterval() {
        switch (phase) {
            case WINDUP:
                return config.windupAttackInterval;
            case UPTICK:
                return config.uptickAttackInterval;
            case OVERDRIVEN:
                return config.overdrivenAttackInterval;
            default:
                return config.windupAttackInterval;
        }
    }

    /** Damage dealt by the boss this tick, based on the current phase. */
    public double currentDamage() {
        switch (phase) {
            case WINDUP:
                return config.windupDamage;
            case UPTICK:
                return config.uptickDamage;
            case OVERDRIVEN:
                return config.overdrivenDamage;
            default:
                return config.windupDamage;
        }
    }

    /**
     * Damage the boss by the given amount (from any player).
     * Returns the new boss health, clamped to [0, max]. The boss is marked
     * dead the next tick, when the engine decides the encounter's fate.
     */
    public double damageBoss(double amount) {
        if (!running || bossDead) {
            return bossHealth;
        }
        if (amount <= 0) {
            return bossHealth;
        }
        bossHealth = clamp(bossHealth - amount, 0, config.bossMaxHealth);
        return bossHealth;
    }

    /** Aborts the encounter (admin). */
    public void abort() {
        running = false;
    }

    /**
     * Adds a fighter while the encounter is running.
     *
     * @return true if the fighter was added, false if the encounter is not
     *         running or the fighter cap is reached.
     */
    public boolean addFighter(Fighter f) {
        if (!running) {
            return false;
        }
        if (fighters.size() >= config.maxFighters) {
            LOG.log(Level.WARNING,
                    "Rejected fighter " + f.getName() + ": encounter already at max fighters ("
                            + config.maxFighters + ")");
            return false;
        }
        fighters.add(f);
        return true;
    }

    public void removeFighter(UUID uuid) {
        fighters.removeIf(f -> f.getUuid().equals(uuid));
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}

package dev.ciciu.airspace;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The North Pole Airspace: a timed sleigh courier course.
 *
 * <p>All game rules live here, free of Bukkit types, so they can be unit
 * tested without a server. A course is an ordered list of airborne rings;
 * each ring is a "delivery stop". A player who opts in flies through the
 * rings in order — passing through ring {@code i} delivers gift
 * {@code i}. Completing the last ring ends the run and records the player's
 * personal best. The clock is the server tick (50 ms per tick); callers
 * inject it via the {@code nowTicks} parameter.</p>
 *
 * <p>The engine is not thread-safe: it must only be called from the server's
 * main thread, which the plugin's task and command handlers do.</p>
 */
public final class AirspaceEngine {

    /** One server tick is 50 ms. */
    public static final long TICK_MS = 50L;

    /**
     * A point in space, given in world coordinates. Only used by the engine
     * for distance checks; no Bukkit {@code Location} types touch this class.
     */
    public record Ring(String name, double x, double y, double z) {
        public double distanceTo(double x, double y, double z) {
            double dx = x - this.x;
            double dy = y - this.y;
            double dz = z - this.z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /** The state of a single player's run on the course. */
    public static final class Run {
        public final UUID uuid;
        public String name;
        public int nextRing;          // index of the next ring to deliver (0-based)
        public long startedTick;      // tick at which the run began
        public long finishedTick;     // tick at which the run finished
        public long bestMs;           // personal best in ms (0 = none yet)

        /** True while a run has been started and not yet finished. */
        private boolean started;
        /** True once the run has finished (completed or aborted). */
        private boolean finished;

        public Run(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
            this.nextRing = 0;
            this.startedTick = 0;
            this.finishedTick = 0;
            this.bestMs = 0;
            this.started = false;
            this.finished = false;
            this.lastRunSetBest = false;
        }

        /** True when this player has not (yet) started a run. */
        public boolean notStarted() {
            return !started;
        }

        /** True when this player has completed or aborted the run. */
        public boolean finished() {
            return finished;
        }

        /** The elapsed time of a finished run, in ms. 0 when not finished. */
        public long elapsedMs() {
            if (!started || !finished) {
                return 0;
            }
            return (finishedTick - startedTick) * TICK_MS;
        }

        /** Whether the most recent finished run set a new personal best. */
        private boolean lastRunSetBest;

        /**
         * Record a finished run's duration as the personal best when it is
         * faster than the current best (or the best is unset).
         *
         * @return true when this run set a new personal best
         */
        public boolean recordBest(long nowTicks) {
            long ms = elapsedMs();
            if (ms <= 0) {
                return false;
            }
            if (bestMs == 0 || ms < bestMs) {
                bestMs = ms;
                lastRunSetBest = true;
                return true;
            }
            // A finished run that did not set a best must clear the flag,
            // otherwise a stale flag would trigger a false "new best"
            // announcement for this run.
            lastRunSetBest = false;
            return false;
        }

        /**
         * True when the player's most recent finished run set a new personal
         * best. This lets the plugin announce a record even when the run
         * already finished and recorded the best (e.g. via the final ring
         * delivery).
         */
        public boolean lastRunSetBest() {
            return lastRunSetBest;
        }
    }

    /** Configuration, read once from config.yml. */
    public static final class Config {
        public final List<Ring> rings;
        public final double ringRadius;    // how close to a ring's center counts as passing through
        public final float flySpeed;       // gentle steering: Player#setFlySpeed multiplier while on course (-1 to 1)
        public final float walkSpeed;      // Player#setWalkSpeed multiplier while on course (-1 to 1)
        public final long maxRunTicks;      // hard cap on a run's length (safety, so nobody is stuck flying forever)

        public Config(List<Ring> rings, double ringRadius, float flySpeed, float walkSpeed, long maxRunTicks) {
            this.rings = rings == null ? List.of() : List.copyOf(rings);
            this.ringRadius = Math.max(1.0, ringRadius);
            // Player#setFlySpeed/setWalkSpeed only accept -1 to 1, so clamp
            // into that range; values outside it would throw at runtime.
            this.flySpeed = Math.max(0.1f, Math.min(1.0f, flySpeed));
            this.walkSpeed = Math.max(0.1f, Math.min(1.0f, walkSpeed));
            this.maxRunTicks = Math.max(60L, maxRunTicks);
        }
    }

    // ---- state ----------------------------------------------------------------

    private final Config config;
    private final Map<UUID, Run> runs = new HashMap<>();

    public AirspaceEngine(Config config) {
        this.config = config;
    }

    // ---- course setup ---------------------------------------------------------

    /** The ordered rings that make up the course. */
    public List<Ring> rings() {
        return config.rings;
    }

    public Config config() {
        return config;
    }

    // ---- players -----------------------------------------------------------------

    /** Register or update a player in the engine. */
    public Run register(UUID uuid, String name) {
        Run r = runs.get(uuid);
        if (r == null) {
            r = new Run(uuid, name);
            runs.put(uuid, r);
        }
        r.name = name;
        return r;
    }

    /**
     * Close the player's in-flight run on quit, preserving their personal best.
     * The run's progress is reset, but the best time is kept so it survives a
     * quit/rejoin within the same session (and is also persisted across restarts).
     */
    public void clearRun(UUID uuid) {
        Run r = runs.get(uuid);
        if (r == null) {
            return;
        }
        r.nextRing = 0;
        r.startedTick = 0;
        r.finishedTick = 0;
        r.started = false;
        r.finished = false;
        r.lastRunSetBest = false;
        // bestMs is intentionally left intact.
    }

    public Run run(UUID uuid) {
        return runs.get(uuid);
    }

    // ---- main tick --------------------------------------------------------------------

    /**
     * Advance the course by one server tick. Checks the hard run-time cap and
     * auto-finishes any run that has exceeded {@code maxRunTicks}, so a player
     * can never be stuck in the flight state indefinitely.
     *
     * <p>Returns the list of player UUIDs whose runs were force-finished this
     * tick (empty when nothing timed out). The plugin layer uses the result to
     * restore flight state and notify the players.</p>
     */
    public List<UUID> tick(long nowTicks) {
        List<UUID> finished = new ArrayList<>();
        for (Run r : runs.values()) {
            if (r.finished() || r.notStarted()) {
                continue;
            }
            if (nowTicks - r.startedTick >= config.maxRunTicks) {
                // Timeout: close the run without recording a best, since the
                // player never completed the course.
                abortRun(r.uuid, nowTicks);
                finished.add(r.uuid);
            }
        }
        return finished;
    }

    // ---- run control ---------------------------------------------------------------

    /**
     * Start a run for the player, resetting their progress to ring 0 and
     * recording the start tick. Returns the run, or null if the course has
     * no rings (nothing to fly through).
     */
    public Run startRun(UUID uuid, long nowTicks) {
        Run r = runs.get(uuid);
        if (r == null) {
            return null;
        }
        if (config.rings.isEmpty()) {
            return null;
        }
        r.nextRing = 0;
        r.startedTick = nowTicks;
        r.finishedTick = 0;
        r.started = true;
        r.finished = false;
        return r;
    }

    /**
     * Attempt to pass through the current (next) ring. The player's position is
     * compared against the ring's center; within {@code ringRadius} counts as a
     * delivery. When the ring is delivered, the player advances to the next one.
     * Delivering the last ring finishes the run and records the personal best.
     *
     * @param uuid    the player
     * @param x,y,z   the player's current world position
     * @param nowTicks the current server tick (used to time the finish)
     * @return the ring index delivered this call, or -1 if no ring was passed
     */
    public int deliverRing(UUID uuid, double x, double y, double z, long nowTicks) {
        Run r = runs.get(uuid);
        if (r == null || r.finished() || r.notStarted()) {
            return -1;
        }
        int idx = r.nextRing;
        if (idx >= config.rings.size()) {
            return -1;
        }
        Ring ring = config.rings.get(idx);
        if (ring.distanceTo(x, y, z) <= config.ringRadius) {
            r.nextRing = idx + 1;
            if (r.nextRing >= config.rings.size()) {
                // Final ring delivered: finish the run now.
                r.finished = true;
                r.finishedTick = nowTicks;
                r.recordBest(nowTicks);
            }
            return idx;
        }
        return -1;
    }

    /**
     * Mark the run as finished at the given tick. Records the personal best
     * for the elapsed time. Used when a player completes the course or ends a
     * run early.
     *
     * @return true if this call set a new personal best
     */
    public boolean finishRun(UUID uuid, long nowTicks) {
        Run r = runs.get(uuid);
        if (r == null || r.finished() || r.notStarted()) {
            return false;
        }
        r.finished = true;
        r.finishedTick = nowTicks;
        return r.recordBest(nowTicks);
    }

    /**
     * Mark the run as finished at the given tick WITHOUT recording a personal
     * best. Used for aborted/timeout runs, which are incomplete and should not
     * set a record.
     */
    public void abortRun(UUID uuid, long nowTicks) {
        Run r = runs.get(uuid);
        if (r == null || r.finished() || r.notStarted()) {
            return;
        }
        r.finished = true;
        r.finishedTick = nowTicks;
        // An aborted run did not set a best, so clear any stale flag so the
        // invariant "flag reflects the most recent finished run" always holds.
        r.lastRunSetBest = false;
    }

    /** The next ring the player must deliver, or null if the run is finished/absent. */
    public Ring nextRing(UUID uuid) {
        Run r = runs.get(uuid);
        if (r == null || r.finished() || r.notStarted()) {
            return null;
        }
        if (r.nextRing >= config.rings.size()) {
            return null;
        }
        return config.rings.get(r.nextRing);
    }

    /** How many rings the player still has to deliver (0 when finished). */
    public int ringsRemaining(UUID uuid) {
        Run r = runs.get(uuid);
        if (r == null || r.finished() || r.notStarted()) {
            return 0;
        }
        int remaining = config.rings.size() - r.nextRing;
        return Math.max(0, remaining);
    }

    /** Personal best in ms, or 0 when none recorded. */
    public long bestMs(UUID uuid) {
        Run r = runs.get(uuid);
        return r == null ? 0 : r.bestMs;
    }

    /**
     * Whether the player's most recent finished run set a new personal best.
     * Used by the plugin to announce a record even when the run already
     * finished and recorded the best (e.g. via the final ring delivery).
     */
    public boolean lastRunSetBest(UUID uuid) {
        Run r = runs.get(uuid);
        return r != null && r.lastRunSetBest();
    }

    // ---- persistence ----------------------------------------------------------------------

    /** Serialize the engine's per-player run state to a map for YAML persistence. */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new HashMap<>();
        Map<String, Object> players = new HashMap<>();
        for (Run r : runs.values()) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("nextRing", r.nextRing);
            entry.put("startedTick", r.startedTick);
            entry.put("finishedTick", r.finishedTick);
            entry.put("bestMs", r.bestMs);
            players.put(r.uuid.toString(), entry);
        }
        map.put("players", players);
        return map;
    }

    /**
     * Rebuild per-player run state from a persisted map. Unparseable entries
     * are dropped; the rest is kept. Note: in-flight runs are not restored —
     * a run is always started fresh via {@link #startRun} — only the personal
     * best is carried across restarts.
     */
    public static AirspaceEngine fromMap(Config config, Map<String, Object> map) {
        AirspaceEngine engine = new AirspaceEngine(config);
        if (map == null) {
            return engine;
        }
        if (map.get("players") instanceof Map<?, ?> rawPlayers) {
            for (Map.Entry<?, ?> e : rawPlayers.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> p) {
                    try {
                        UUID uuid = UUID.fromString((String) e.getKey());
                        long bestMs = asLong(p.get("bestMs"), 0);
                        // Only the personal best is carried forward; in-flight
                        // progress is intentionally discarded.
                        Run r = new Run(uuid, "");
                        r.bestMs = bestMs;
                        engine.runs.put(uuid, r);
                    } catch (Exception ex) {
                        // Skip malformed entries.
                    }
                }
            }
        }
        return engine;
    }

    // ---- helpers ------------------------------------------------------------------------

    private static long asLong(Object o, long def) {
        if (o instanceof Long l) {
            return Math.max(0L, l);
        }
        if (o instanceof Integer i) {
            return Math.max(0L, i);
        }
        return def;
    }
}

package dev.ciciu.frosthaven;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Frosthaven village: a living Christmas village with scheduled elf
 * jobs, a daily supply request, reputation, and a shared Great Star
 * unlock.
 *
 * <p>All game rules live here, free of Bukkit types, so they can be unit
 * tested without a server. The clock is the server tick (50 ms per
 * tick); callers inject it via the {@code nowTicks} parameter. A "day" is
 * one server day of 24000 ticks; the midnight rollover is detected when
 * the day index (tick / 24000) changes.</p>
 *
 * <p>The engine is not thread-safe: it must only be called from the
 * server's main thread, which the plugin's task and command handlers do.</p>
 */
public final class FrosthavenEngine {

    /** One server day in ticks (24000 = 24 hours at 1000 ticks/hour). */
    public static final long TICKS_PER_DAY = 24000;

    public enum Job {
        BAKE_COOKIES("Bake cookies"),
        WRAP_GIFTS("Wrap gifts"),
        CHOP_FUEL("Chop fuel"),
        HANG_LIGHTS("Hang lights"),
        FILL_GROTTO("Fill the grotto");

        private final String displayName;

        Job(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        /** Look up a job by its display name (case-insensitive). */
        public static Job byName(String name) {
            if (name == null) {
                return null;
            }
            for (Job j : values()) {
                if (j.displayName.equalsIgnoreCase(name)) {
                    return j;
                }
            }
            return null;
        }
    }

    /** A scheduled elf job, with the name shown to players and its points. */
    public static final class JobInfo {
        public final Job job;
        public final int points;

        public JobInfo(Job job, int points) {
            this.job = job;
            this.points = points;
        }

        public String name() {
            return job.displayName();
        }

        @Override
        public String toString() {
            return job.displayName();
        }
    }

    /** The current state of the daily supply request. */
    public static final class SupplyRequest {
        public final int size;
        public int collected; // mutable: contributions accumulate here
        public final long dayIndex;

        public SupplyRequest(int size, int collected, long dayIndex) {
            this.size = size;
            this.collected = collected;
            this.dayIndex = dayIndex;
        }

        public int remaining() {
            return Math.max(0, size - collected);
        }

        public boolean fulfilled() {
            return collected >= size;
        }

        /** True when this request belongs to an earlier day. */
        public boolean expired(long nowTicks) {
            return dayIndex != dayIndex(nowTicks);
        }
    }

    /** One player's village state. */
    public static final class PlayerState {
        public final UUID uuid;
        public String name;
        public int reputation;
        public int helpUsed; // help points spent today
        public int requestHelp; // units contributed to today's supply request

        public PlayerState(UUID uuid, String name, int reputation, int helpUsed, int requestHelp) {
            this.uuid = uuid;
            this.name = name;
            this.reputation = reputation;
            this.helpUsed = helpUsed;
            this.requestHelp = requestHelp;
        }

        public int helpRemaining(int quota) {
            return Math.max(0, quota - helpUsed);
        }
    }

    /** Configuration, read once from config.yml. */
    public static final class Config {
        public final int starTarget;
        public final int jobInterval;
        public final int jobDuration;
        public final int jobPoints;
        public final int requestSize;
        public final int rewardPoints;
        public final int reputationReward;
        public final int dailyQuota;
        public final int pointsPerHelp;
        public final int maxReputation;

        public Config(int starTarget, int jobInterval, int jobDuration, int jobPoints,
                      int requestSize, int rewardPoints, int reputationReward,
                      int dailyQuota, int pointsPerHelp, int maxReputation) {
            this.starTarget = Math.max(1, starTarget);
            this.jobInterval = Math.max(1, jobInterval);
            this.jobDuration = Math.max(1, jobDuration);
            this.jobPoints = Math.max(1, jobPoints);
            this.requestSize = Math.max(1, requestSize);
            this.rewardPoints = Math.max(1, rewardPoints);
            this.reputationReward = Math.max(1, reputationReward);
            this.dailyQuota = Math.max(1, dailyQuota);
            this.pointsPerHelp = Math.max(1, pointsPerHelp);
            this.maxReputation = Math.max(1, maxReputation);
        }
    }

    // ---- state -----------------------------------------------------------

    private final Config config;
    private int starPoints;
    private boolean starUnlocked;
    private JobInfo currentJob;
    private long jobStartedTick;
    private long lastJobStartTick;
    private long lastDayIndex = -1; // -1 until the first tick
    private SupplyRequest supply;

    private final List<Job> jobOrder = new ArrayList<>(List.of(
            Job.BAKE_COOKIES, Job.WRAP_GIFTS, Job.CHOP_FUEL, Job.HANG_LIGHTS, Job.FILL_GROTTO));
    private int jobIndex = 0;

    private final Map<UUID, PlayerState> players = new HashMap<>();

    // ---- construction ------------------------------------------------------

    public FrosthavenEngine(Config config) {
        this.config = config;
    }

    // ---- clock helpers -------------------------------------------------------

    /** The day index of the given tick (0-based). */
    public static long dayIndex(long nowTicks) {
        return nowTicks / TICKS_PER_DAY;
    }

    /** The hour of the server day (0..23), used for dialogue and presentation. */
    public static int hour(long nowTicks) {
        return (int) ((nowTicks % TICKS_PER_DAY) / 1000);
    }

    /**
     * Time-dependent village dialogue: a short line from the elves that
     * changes with the hour and the village's state. Pure Java so it is
     * unit-testable; the plugin only displays the result.
     */
    public String dialogue(long nowTicks) {
        int h = hour(nowTicks);
        String base;
        if (h < 6) {
            base = "The snow is still falling. The village sleeps.";
        } else if (h < 12) {
            base = "The elves are awake and baking. A warm smell fills the air.";
        } else if (h < 18) {
            base = "Afternoon in Frosthaven. The gifts are being wrapped.";
        } else {
            base = "Evening. The lanterns are being lit along the lane.";
        }
        if (starUnlocked) {
            return base + " The Great Star burns bright overhead!";
        }
        if (starPoints >= config.starTarget * 3 / 4) {
            return base + " The village is close to lighting the Great Star.";
        }
        return base;
    }

    // ---- main tick --------------------------------------------------------------

    /**
     * Advance the village by one tick. Returns a list of events that
     * happened this tick: "rollover" (a new day started),
     * "job_finished" (an elf job completed), "star_unlocked" (the Great
     * Star lit). The plugin layer applies the side effects.
     */
    public List<String> tick(long nowTicks) {
        List<String> events = new ArrayList<>();

        // Rollover: if the day changed since the last tick, roll over.
        long day = dayIndex(nowTicks);
        if (lastDayIndex != -1 && day != lastDayIndex) {
            events.add("rollover");
            rollOver(day);
        }
        lastDayIndex = day;

        // Scheduled elf job: start one if none is running and it's time.
        if (currentJob == null) {
            if (lastJobStartTick == 0 || nowTicks - lastJobStartTick >= config.jobInterval) {
                startJob(nowTicks);
            }
        } else if (nowTicks - jobStartedTick >= config.jobDuration) {
            // Job finished: add points, advance to the next job.
            events.add("job_finished");
            starPoints = Math.min(config.starTarget, starPoints + currentJob.points);
            if (starPoints >= config.starTarget && !starUnlocked) {
                starUnlocked = true;
                events.add("star_unlocked");
            }
            jobIndex = (jobIndex + 1) % jobOrder.size();
            currentJob = null;
            long started = jobStartedTick;
            jobStartedTick = 0;
            // The next job starts jobInterval ticks after this one started,
            // so jobs keep a steady jobInterval rhythm.
            lastJobStartTick = started;
        }

        return events;
    }

    // ---- jobs ------------------------------------------------------------------

    private void startJob(long nowTicks) {
        Job next = jobOrder.get(jobIndex);
        currentJob = new JobInfo(next, config.jobPoints);
        jobStartedTick = nowTicks;
        lastJobStartTick = nowTicks;
    }

    /** The currently active job, or null if none is running. */
    public JobInfo currentJob() {
        return currentJob;
    }

    /** The tick at which the current job started, or 0 if none. */
    public long jobStartedTick() {
        return jobStartedTick;
    }

    // ---- daily rollover -----------------------------------------------------------

    /**
     * Roll over the day: refill the daily quota for every player and roll
     * a fresh supply request for the new day. Any un-fulfilled request
     * from the previous day expires (it is replaced here).
     */
    private void rollOver(long newDay) {
        for (PlayerState p : players.values()) {
            p.helpUsed = 0;
            p.requestHelp = 0;
        }
        supply = new SupplyRequest(config.requestSize, 0, newDay);
    }

    // ---- supply request -------------------------------------------------------------

    /**
     * Add the given number of units to the current supply request for the
     * given player. When the request is fulfilled, the village earns
     * {@code rewardPoints} and every player who contributed this day earns
     * {@code reputationReward} reputation.
     *
     * @return true if the request was fulfilled by this contribution
     */
    public boolean contributeToSupply(UUID uuid, int units) {
        if (supply == null || units <= 0) {
            return false;
        }
        boolean wasFulfilled = supply.fulfilled();
        PlayerState p = players.get(uuid);
        int added = Math.min(units, supply.remaining());
        supply.collected += added;
        if (p != null) {
            p.requestHelp += added;
        }
        // Grant the reward only on the transition to fulfilled, so a request
        // that is already fulfilled cannot be rewarded again.
        if (!wasFulfilled && supply.fulfilled()) {
            starPoints = Math.min(config.starTarget, starPoints + config.rewardPoints);
            if (starPoints >= config.starTarget && !starUnlocked) {
                starUnlocked = true;
            }
            for (PlayerState other : players.values()) {
                if (other.requestHelp > 0) {
                    other.reputation = Math.min(config.maxReputation,
                            other.reputation + config.reputationReward);
                }
            }
        }
        return supply.fulfilled();
    }

    /** The current supply request, or null if none is active. */
    public SupplyRequest supply() {
        return supply;
    }

    // ---- players ---------------------------------------------------------------------

    /** Register or update a player's state. */
    public PlayerState player(UUID uuid, String name) {
        PlayerState p = players.get(uuid);
        if (p == null) {
            p = new PlayerState(uuid, name, 0, 0, 0);
            players.put(uuid, p);
        }
        p.name = name;
        return p;
    }

    public void removePlayer(UUID uuid) {
        players.remove(uuid);
    }

    /**
     * Add help points for a player. The player must have remaining quota,
     * and the daily supply request must not already be fulfilled. Each help
     * point adds {@code pointsPerHelp} village points and also contributes
     * to the current supply request.
     *
     * @return true if the contribution was accepted
     */
    public boolean help(UUID uuid, int helpPoints) {
        if (helpPoints <= 0) {
            return false;
        }
        PlayerState p = players.get(uuid);
        if (p == null) {
            return false;
        }
        int remaining = p.helpRemaining(config.dailyQuota);
        if (remaining <= 0) {
            return false;
        }
        // The daily supply request is already fulfilled: further help today
        // would only earn star points, so the contribution is rejected and
        // the quota stays for tomorrow.
        if (supply != null && supply.fulfilled()) {
            return false;
        }
        int spent = Math.min(helpPoints, remaining);
        p.helpUsed += spent;

        // Village points from the help itself.
        starPoints = Math.min(config.starTarget, starPoints + spent * config.pointsPerHelp);
        if (starPoints >= config.starTarget && !starUnlocked) {
            starUnlocked = true;
        }

        // Contribute to the supply request as well.
        contributeToSupply(uuid, spent);
        return true;
    }

    /** Grant reputation to a player (capped at maxReputation). */
    public void addReputation(UUID uuid, int amount) {
        PlayerState p = players.get(uuid);
        if (p == null || amount <= 0) {
            return;
        }
        p.reputation = Math.min(config.maxReputation, p.reputation + amount);
    }

    // ---- read access --------------------------------------------------------------------

    public int starPoints() {
        return starPoints;
    }

    public int starTarget() {
        return config.starTarget;
    }

    public boolean starUnlocked() {
        return starUnlocked;
    }

    public int playerReputation(UUID uuid) {
        PlayerState p = players.get(uuid);
        return p == null ? 0 : p.reputation;
    }

    public int playerHelpUsed(UUID uuid) {
        PlayerState p = players.get(uuid);
        return p == null ? 0 : p.helpUsed;
    }

    public int playerHelpRemaining(UUID uuid) {
        PlayerState p = players.get(uuid);
        return p == null ? 0 : p.helpRemaining(config.dailyQuota);
    }

    /** Number of players currently registered. */
    public int playerCount() {
        return players.size();
    }

    public Config config() {
        return config;
    }

    // ---- persistence ------------------------------------------------------------------------

    /**
     * Serialize the village's shared state (star, job, supply, and
     * per-player reputation/help) to a map for YAML persistence.
     */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new HashMap<>();
        map.put("starPoints", starPoints);
        map.put("starUnlocked", starUnlocked);
        if (currentJob != null) {
            Map<String, Object> job = new HashMap<>();
            job.put("name", currentJob.job.displayName());
            job.put("startedTick", jobStartedTick);
            map.put("job", job);
        }
        if (supply != null) {
            Map<String, Object> sup = new HashMap<>();
            sup.put("collected", supply.collected);
            sup.put("dayIndex", supply.dayIndex);
            map.put("supply", sup);
        }
        Map<String, Object> players = new HashMap<>();
        for (PlayerState p : this.players.values()) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("reputation", p.reputation);
            entry.put("helpUsed", p.helpUsed);
            entry.put("requestHelp", p.requestHelp);
            players.put(p.uuid.toString(), entry);
        }
        map.put("players", players);
        return map;
    }

    /**
     * Reset the village to a fresh start: the star, the running job, the
     * supply request, and every player's state are cleared, and a new
     * supply request for the current day is created. The day is baselined
     * to the given tick so the first tick after the reset does not roll
     * over. The engine instance itself is not replaced, so any listeners
     * holding a reference to it keep working.
     */
    public void reset(long nowTicks) {
        starPoints = 0;
        starUnlocked = false;
        currentJob = null;
        jobStartedTick = 0;
        lastJobStartTick = 0;
        lastDayIndex = dayIndex(nowTicks);
        jobIndex = 0;
        players.clear();
        supply = new SupplyRequest(config.requestSize, 0, lastDayIndex);
    }

    /**
     * Rebuild the village from a persisted map. Unparseable entries are
     * dropped; the rest is kept.
     */
    public static FrosthavenEngine fromMap(Config config, Map<String, Object> map) {
        FrosthavenEngine engine = new FrosthavenEngine(config);
        if (map == null) {
            return engine;
        }
        engine.starPoints = asInt(map.get("starPoints"), 0);
        engine.starUnlocked = asBoolean(map.get("starUnlocked"), false);
        if (map.get("job") instanceof Map<?, ?> job) {
            String name = asString(job.get("name"), "");
            Job j = Job.byName(name);
            if (j != null) {
                engine.currentJob = new JobInfo(j, config.jobPoints);
                engine.jobStartedTick = asLong(job.get("startedTick"), 0);
            }
        }
        if (map.get("supply") instanceof Map<?, ?> sup) {
            int collected = asInt(sup.get("collected"), 0);
            long dayIndex = asLong(sup.get("dayIndex"), 0);
            engine.supply = new SupplyRequest(config.requestSize, collected, dayIndex);
        }
        if (map.get("players") instanceof Map<?, ?> rawPlayers) {
            for (Map.Entry<?, ?> e : rawPlayers.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> p) {
                    try {
                        UUID uuid = UUID.fromString((String) e.getKey());
                        int reputation = asInt(p.get("reputation"), 0);
                        int helpUsed = asInt(p.get("helpUsed"), 0);
                        int requestHelp = asInt(p.get("requestHelp"), 0);
                        engine.players.put(uuid, new PlayerState(uuid, "", reputation, helpUsed, requestHelp));
                    } catch (Exception ex) {
                        // Skip malformed entries.
                    }
                }
            }
        }
        return engine;
    }

    /**
     * Baseline the day index to the given tick so the first tick after load
     * (or enable) does not trigger a spurious rollover. Call this once on
     * the main thread with the current world time, before any {@link #tick}.
     */
    public void initialize(long nowTicks) {
        long day = dayIndex(nowTicks);
        lastDayIndex = day;
        if (supply == null) {
            // A fresh village starts with a request for the current day.
            supply = new SupplyRequest(config.requestSize, 0, day);
        } else if (supply.expired(nowTicks)) {
            // The saved request belongs to an earlier day (the server was
            // offline across midnight): roll it over.
            rollOver(day);
        }
    }

    // ---- helpers -------------------------------------------------------------------------

    private static int asInt(Object o, int def) {
        if (o instanceof Integer i) {
            return Math.max(0, i);
        }
        if (o instanceof Long l) {
            if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
                return def;
            }
            return (int) Math.max(0L, l);
        }
        return def;
    }

    private static long asLong(Object o, long def) {
        if (o instanceof Long l) {
            return Math.max(0L, l);
        }
        if (o instanceof Integer i) {
            return Math.max(0L, i);
        }
        return def;
    }

    private static boolean asBoolean(Object o, boolean def) {
        if (o instanceof Boolean b) {
            return b;
        }
        return def;
    }

    private static String asString(Object o, String def) {
        return o instanceof String s ? s : def;
    }
}

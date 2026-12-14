package dev.ciciu.aurora;

import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Plays a {@link Timeline} for a set of independent viewers. One bounded
 * scheduler task for the whole engine: it advances a tick counter once per
 * server tick, fires each cue when its offset is reached, and cancels itself
 * when every viewer has finished (or the scene is stopped).
 *
 * <p>The engine knows nothing about Bukkit types beyond the scheduler task:
 * all in-game effects go through {@link CueRunner}, and viewers are seen only
 * through {@link PlayerView}. That is what makes the playback rules
 * unit-testable without a server.
 */
public final class AuroraEngine {

    /** Default volume for sound cues (0-1). */
    public static final float DEFAULT_VOLUME = 0.7f;

    /** Maximum snow particles per cue. */
    public static final int MAX_SNOW_COUNT = 128;

    /**
     * Abstraction over the Bukkit scheduler so the engine can be driven by a
     * fake in unit tests.
     */
    public interface TickScheduler {
        BukkitTask runTaskTimer(Runnable task, long delay, long period);
        void cancel(BukkitTask task);
    }

    /**
     * Runs the actual in-game effects on the main thread. The engine passes
     * parsed, validated values; the runner owns the Bukkit API calls (sound
     * name resolution, particle emission, titles, chat).
     */
    public interface CueRunner {
        void snow(PlayerView player, double x, double y, double z, int count);
        void sound(PlayerView player, String name, float volume);
        void title(PlayerView player, String text);
        void dialogue(PlayerView player, String text);
        void onEnd(PlayerView player);
        /** Resets the accumulated playthrough events of the current scene. */
        void clear();
    }

    private final Logger logger;
    private final TickScheduler scheduler;
    private final CueRunner runner;
    private final Map<UUID, PlaySession> sessions = new HashMap<>();
    private BukkitTask task;

    /**
     * @param logger    the plugin logger (for cue error warnings)
     * @param scheduler the tick scheduler (real Bukkit scheduler in production, fake in tests)
     * @param runner    the in-game cue runner
     */
    public AuroraEngine(Logger logger, TickScheduler scheduler, CueRunner runner) {
        this.logger = logger;
        this.scheduler = scheduler;
        this.runner = runner;
    }

    /**
     * Starts (or replays) the scene for one viewer. Starting any timeline
     * (including the one already in flight) restarts the scene for that
     * viewer from its first cue.
     */
    public void start(PlayerView player, Timeline timeline) {
        if (player == null || timeline == null) {
            return;
        }
        UUID id = player.getUniqueId();
        // Replay: replace the in-flight session, resetting its event history
        // so the new playthrough starts clean.
        if (sessions.containsKey(id)) {
            runner.clear();
        }
        // End the in-flight session first so its cleanup (title reset, end
        // event) happens before the new scene's first cue fires.
        stop(id);
        PlaySession session = new PlaySession(timeline, player);
        sessions.put(id, session);
        // Cues at tick 0 fire immediately so the scene opens on the first frame.
        List<Cue> cues = timeline.cues();
        int i = 0;
        while (i < cues.size() && cues.get(i).tick() == 0) {
            fire(player, cues.get(i));
            i++;
        }
        session.setFired(i);
        if (session.tick() < session.lastTick()) {
            if (task == null) {
                task = scheduler.runTaskTimer(this::advance, 1L, 1L);
            }
        } else {
            // Single-shot scene: nothing left to play.
            sessions.remove(id);
        }
    }

    /** Stops the scene for one viewer and removes their session. */
    public void stop(UUID id) {
        PlaySession session = sessions.remove(id);
        if (session != null) {
            runner.onEnd(session.player());
        }
        // No viewers left: cancel the shared task immediately.
        if (sessions.isEmpty()) {
            cancel();
        }
    }

    /** Stops every viewer and cancels the shared task. */
    public void stopAll() {
        for (UUID id : new ArrayList<>(sessions.keySet())) {
            stop(id);
        }
        cancel();
    }

    public void onPlayerQuit(UUID id) {
        stop(id);
    }

    public int activeViewers() {
        return sessions.size();
    }

    /** Runs one server tick of the engine. In tests, invoke this to step time. */
    public void advance() {
        if (sessions.isEmpty()) {
            cancel();
            return;
        }
        boolean anyLeft = false;
        for (PlaySession session : new ArrayList<>(sessions.values())) {
            session.advance();
            int t = session.tick();
            // Fire every not-yet-fired cue whose offset has been reached. Using
            // <= (not ==) means a cue can never be silently skipped if the
            // counter jumps, and the cursor guarantees each cue fires once.
            List<Cue> cues = session.timeline().cues();
            int i = session.fired();
            while (i < cues.size() && cues.get(i).tick() <= t) {
                fire(session.player(), cues.get(i));
                i++;
            }
            session.setFired(i);
            if (t < session.lastTick()) {
                anyLeft = true;
            }
        }
        if (!anyLeft) {
            sessions.clear();
            cancel();
        }
    }

    private void cancel() {
        if (task != null) {
            scheduler.cancel(task);
            task = null;
        }
    }

    private void fire(PlayerView player, Cue cue) {
        try {
            switch (cue.kind()) {
                case SNOW -> fireSnow(player, cue.payload());
                case SOUND -> runner.sound(player, cue.payload(), DEFAULT_VOLUME);
                case TITLE -> runner.title(player, cue.payload());
                case DIALOGUE -> runner.dialogue(player, cue.payload());
            }
        } catch (Exception e) {
            logger.warning("Cue " + cue + " failed for " + player.getName() + ": " + e.getMessage());
        }
    }

    private void fireSnow(PlayerView player, String payload) {
        String[] parts = payload.split("\\s+");
        if (parts.length != 4) {
            logger.warning("Bad snow payload: " + payload);
            return;
        }
        double x = parseDouble(parts[0]);
        double y = parseDouble(parts[1]);
        double z = parseDouble(parts[2]);
        int count = parseInt(parts[3]);
        if (count < 1 || count > MAX_SNOW_COUNT) {
            logger.warning("Snow count out of range 1.." + MAX_SNOW_COUNT + ": " + count);
            return;
        }
        runner.snow(player, x, y, z, count);
    }

    private static double parseDouble(String s) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad number: " + s);
        }
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad number: " + s);
        }
    }

    /**
     * One viewer's progress through a scene. The tick counter advances once
     * per server tick; cues fire when their offset is reached.
     * {@link #lastTick()} is the highest cue tick so the session is considered
     * done once the counter reaches it.
     */
    public static final class PlaySession {

        private final Timeline timeline;
        private final PlayerView player;
        private int tick;
        // Index of the next cue to fire; cues fire at most once.
        private int fired;

        PlaySession(Timeline timeline, PlayerView player) {
            this.timeline = timeline;
            this.player = player;
        }

        int tick() {
            return tick;
        }

        int fired() {
            return fired;
        }

        void setFired(int fired) {
            this.fired = fired;
        }

        void advance() {
            tick++;
        }

        int lastTick() {
            return (int) timeline.lastTick();
        }

        Timeline timeline() {
            return timeline;
        }

        PlayerView player() {
            return player;
        }
    }
}

package dev.ciciu.aurora;

import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the Aurora cinematic engine. No server is needed: the
 * engine is driven through a fake scheduler and a fake player (a plain
 * {@link PlayerView} implementation), so the full gameplay logic — cue
 * firing, ordering, stopping, quit cleanup — is exercised in pure JVM tests.
 * The tests deliberately avoid the Bukkit {@code Player} type so that
 * loading Bukkit classes (e.g. the huge {@code Material} enum) never happens
 * in the test JVM.
 */
final class AuroraEngineTest {

    /** A fake player: a plain PlayerView implementation, no dynamic proxy. */
    static final class FakePlayer implements PlayerView {

        final UUID id;

        FakePlayer(UUID id) {
            this.id = id;
        }

        @Override
        public UUID getUniqueId() {
            return id;
        }

        @Override
        public String getName() {
            return "Player-" + id;
        }
    }

    static final class FakeScheduler implements AuroraEngine.TickScheduler {

        /** Number of times a periodic task was scheduled (the engine should call this once per scene run). */
        int scheduled;
        /** Number of times a task was cancelled. */
        int cancelled;

        @Override
        public BukkitTask runTaskTimer(Runnable task, long delay, long period) {
            // A real BukkitTask is never created; the engine just holds the
            // reference and cancels it later. Returning a stub is enough for
            // the engine's logic (it checks null and calls cancel()).
            scheduled++;
            return new BukkitTask() {
                @Override
                public int getTaskId() {
                    return scheduled;
                }

                @Override
                public org.bukkit.plugin.Plugin getOwner() {
                    return null;
                }

                @Override
                public boolean isSync() {
                    return true;
                }

                @Override
                public boolean isCancelled() {
                    return false;
                }

                @Override
                public void cancel() {
                }
            };
        }

        @Override
        public void cancel(BukkitTask task) {
            cancelled++;
        }
    }

    static final class RecordingRunner implements AuroraEngine.CueRunner {

        final List<String> events = new ArrayList<>();

        @Override
        public void snow(PlayerView player, double x, double y, double z, int count) {
            events.add("snow@" + x + "," + y + "," + z + "x" + count);
        }

        @Override
        public void sound(PlayerView player, String name, float volume) {
            events.add("sound@" + name + "v" + volume);
        }

        @Override
        public void title(PlayerView player, String text) {
            events.add("title@" + text);
        }

        @Override
        public void dialogue(PlayerView player, String text) {
            events.add("dialogue@" + text);
        }

        @Override
        public void onEnd(PlayerView player) {
            events.add("end@" + player.getName());
        }

        @Override
        public void clear() {
            events.clear();
        }
    }

    private static AuroraEngine newEngine(RecordingRunner runner, FakeScheduler scheduler) {
        return new AuroraEngine(
                Logger.getLogger("aurora-test"), scheduler, runner);
    }

    // -----------------------------------------------------------------
    // Test 1: full scene playback in correct order
    // -----------------------------------------------------------------
    @Test
    void playsFullSceneInOrder() {
        FakePlayer player = new FakePlayer(UUID.randomUUID());
        RecordingRunner runner = new RecordingRunner();
        FakeScheduler scheduler = new FakeScheduler();
        AuroraEngine engine = newEngine(runner, scheduler);

        Timeline timeline = new Timeline(List.of(
                new Cue(0, Cue.Kind.TITLE, "The star fell"),
                new Cue(5, Cue.Kind.DIALOGUE, "Help me home"),
                new Cue(10, Cue.Kind.SNOW, "0 120 0 24"),
                new Cue(15, Cue.Kind.SOUND, "block.note_block.harp"),
                new Cue(20, Cue.Kind.TITLE, "The star is home")
        ));

        engine.start(player, timeline);

        // Tick 0 fires immediately.
        assertEquals(List.of("title@The star fell"), runner.events);

        // Step the engine through each tick up to and including the last cue.
        for (int tick = 1; tick <= 20; tick++) {
            engine.advance();
        }

        assertEquals(List.of(
                "title@The star fell",
                "dialogue@Help me home",
                "snow@0.0,120.0,0.0x24",
                "sound@block.note_block.harpv0.7",
                "title@The star is home"
        ), runner.events);

        // After the last tick the session is done; no further events.
        engine.advance();
        assertEquals(5, runner.events.size());
        assertEquals(0, engine.activeViewers());

        // The single shared task was scheduled once and cancelled when the scene finished.
        assertEquals(1, scheduler.scheduled, "one shared task for the whole scene");
        assertEquals(1, scheduler.cancelled, "task cancelled when the scene finished");
    }

    // -----------------------------------------------------------------
    // Test 2: invalid timeline is rejected
    // -----------------------------------------------------------------
    @Test
    void rejectsInvalidTimeline() {
        // Negative tick must be rejected.
        assertThrows(IllegalArgumentException.class, () ->
                new Cue(-1, Cue.Kind.TITLE, "bad"));

        // Blank payload must be rejected.
        assertThrows(IllegalArgumentException.class, () ->
                new Cue(0, Cue.Kind.TITLE, "  "));

        // Empty timeline must be rejected.
        assertThrows(IllegalArgumentException.class, () ->
                new Timeline(List.of()));

        // Timeline with a null cue must be rejected.
        // Arrays.asList (not List.of) allows the null element to reach the constructor.
        assertThrows(IllegalArgumentException.class, () ->
                new Timeline(Arrays.asList((Cue) null)));

        // Unknown kind must be rejected by the parser.
        assertThrows(IllegalArgumentException.class, () ->
                TimelineParser.parseKind("FLAME"));

        // Too many cues must be rejected.
        List<Cue> huge = new ArrayList<>();
        for (int i = 0; i < Timeline.MAX_CUES + 1; i++) {
            huge.add(new Cue(i, Cue.Kind.TITLE, "line " + i));
        }
        assertThrows(IllegalArgumentException.class, () -> new Timeline(huge));
    }

    // -----------------------------------------------------------------
    // Test 3: boundary — single-cue scene at tick 0 (no timer needed)
    // -----------------------------------------------------------------
    @Test
    void handlesSingleShotSceneAtTickZero() {
        FakePlayer player = new FakePlayer(UUID.randomUUID());
        RecordingRunner runner = new RecordingRunner();
        FakeScheduler scheduler = new FakeScheduler();
        AuroraEngine engine = newEngine(runner, scheduler);

        Timeline timeline = new Timeline(List.of(
                new Cue(0, Cue.Kind.SNOW, "5 5 5 1")
        ));

        assertTrue(timeline.isSingleShot());
        assertEquals(0, timeline.lastTick());

        engine.start(player, timeline);

        // The single cue fires immediately (tick 0).
        assertEquals(List.of("snow@5.0,5.0,5.0x1"), runner.events);

        // No scheduler task should be started because lastTick == 0.
        assertEquals(0, scheduler.scheduled, "single-shot scene must not schedule a task");

        // Advancing after the scene is a no-op (nothing scheduled, nothing to cancel).
        engine.advance();
        assertEquals(1, runner.events.size());
        assertEquals(0, engine.activeViewers());
        assertEquals(0, scheduler.cancelled);
    }

    // -----------------------------------------------------------------
    // Test 4: stop and quit cleanup
    // -----------------------------------------------------------------
    @Test
    void stopsAndCleansUpOnQuit() {
        FakePlayer player = new FakePlayer(UUID.randomUUID());
        RecordingRunner runner = new RecordingRunner();
        FakeScheduler scheduler = new FakeScheduler();
        AuroraEngine engine = newEngine(runner, scheduler);

        Timeline timeline = new Timeline(List.of(
                new Cue(0, Cue.Kind.TITLE, "start"),
                new Cue(10, Cue.Kind.TITLE, "end")
        ));

        engine.start(player, timeline);
        assertEquals(1, engine.activeViewers());

        // Player quits mid-scene.
        engine.onPlayerQuit(player.id);
        assertEquals(0, engine.activeViewers());
        assertTrue(runner.events.contains("end@" + player.getName()));

        // Advancing after quit is a no-op (title@start + end@... already fired).
        engine.advance();
        assertEquals(2, runner.events.size());
    }

    // -----------------------------------------------------------------
    // Test 5: replay — playing the same scene again restarts it from the
    // first cue (the in-flight session is replaced, not skipped).
    // -----------------------------------------------------------------
    @Test
    void replaysSceneFromStart() {
        FakePlayer player = new FakePlayer(UUID.randomUUID());
        RecordingRunner runner = new RecordingRunner();
        FakeScheduler scheduler = new FakeScheduler();
        AuroraEngine engine = newEngine(runner, scheduler);

        Timeline timeline = new Timeline(List.of(
                new Cue(0, Cue.Kind.TITLE, "start"),
                new Cue(10, Cue.Kind.TITLE, "end")
        ));

        engine.start(player, timeline);
        assertEquals(List.of("title@start"), runner.events);

        // Replay mid-scene: "start" fires again, "end" not yet.
        engine.start(player, timeline);
        assertEquals(List.of("end@" + player.getName(), "title@start"), runner.events);
        assertEquals(1, engine.activeViewers());

        // Run to the end: one "end" title, and the session finishes.
        for (int tick = 1; tick <= 10; tick++) {
            engine.advance();
        }
        assertEquals(List.of("end@" + player.getName(), "title@start", "title@end"), runner.events);
        assertEquals(0, engine.activeViewers());
    }

    // -----------------------------------------------------------------
    // Test 6: invalid snow payload is ignored, not thrown
    // -----------------------------------------------------------------
    @Test
    void ignoresInvalidSnowPayload() {
        FakePlayer player = new FakePlayer(UUID.randomUUID());
        RecordingRunner runner = new RecordingRunner();
        FakeScheduler scheduler = new FakeScheduler();
        AuroraEngine engine = newEngine(runner, scheduler);

        Timeline timeline = new Timeline(List.of(
                new Cue(0, Cue.Kind.SNOW, "garbage"),
                new Cue(1, Cue.Kind.SNOW, "0 0 0 200")
        ));

        engine.start(player, timeline);
        engine.advance();

        // Both snow cues are invalid (bad format / out-of-range count),
        // so no snow events should be recorded.
        assertTrue(runner.events.stream().noneMatch(e -> e.startsWith("snow@")));
    }

    // -----------------------------------------------------------------
    // Test 7: boundary — snow count accepted at 1 and 128, rejected at 0 and 129
    // -----------------------------------------------------------------
    @Test
    void handlesSnowCountBoundary() {
        FakePlayer player = new FakePlayer(UUID.randomUUID());
        RecordingRunner runner = new RecordingRunner();
        FakeScheduler scheduler = new FakeScheduler();
        AuroraEngine engine = newEngine(runner, scheduler);

        Timeline timeline = new Timeline(List.of(
                new Cue(0, Cue.Kind.SNOW, "0 0 0 1"),
                new Cue(1, Cue.Kind.SNOW, "0 0 0 128"),
                new Cue(2, Cue.Kind.SNOW, "0 0 0 0"),
                new Cue(3, Cue.Kind.SNOW, "0 0 0 129")
        ));

        engine.start(player, timeline);
        engine.advance();
        engine.advance();
        engine.advance();

        // Only the in-range counts (1 and 128) produce snow.
        assertEquals(List.of(
                "snow@0.0,0.0,0.0x1",
                "snow@0.0,0.0,0.0x128"
        ), runner.events);
    }

    // -----------------------------------------------------------------
    // Test 8: skipped checkpoints — a cue is still fired if the counter
    // jumps past its tick (no cue is ever lost).
    // -----------------------------------------------------------------
    @Test
    void firesSkippedCueWhenTickJumps() {
        FakePlayer player = new FakePlayer(UUID.randomUUID());
        RecordingRunner runner = new RecordingRunner();
        FakeScheduler scheduler = new FakeScheduler();
        AuroraEngine engine = newEngine(runner, scheduler);

        Timeline timeline = new Timeline(List.of(
                new Cue(0, Cue.Kind.TITLE, "start"),
                new Cue(3, Cue.Kind.DIALOGUE, "missed me?"),
                new Cue(10, Cue.Kind.TITLE, "end")
        ));

        engine.start(player, timeline);
        // Jump straight to tick 10: the tick-3 cue must still fire.
        for (int tick = 1; tick <= 10; tick++) {
            engine.advance();
        }

        assertEquals(List.of(
                "title@start",
                "dialogue@missed me?",
                "title@end"
        ), runner.events);
    }
}

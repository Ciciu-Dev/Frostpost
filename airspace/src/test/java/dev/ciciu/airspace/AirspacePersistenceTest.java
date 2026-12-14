package dev.ciciu.airspace;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the Airspace YAML persistence layer using a temporary directory.
 */
class AirspacePersistenceTest {

    private @TempDir Path tempDir;
    private AirspacePersistence persistence;
    private AirspaceEngine.Config config;

    @BeforeEach
    void setup() {
        persistence = new AirspacePersistence(tempDir.toFile());
        config = new AirspaceEngine.Config(
                java.util.List.of(
                        new AirspaceEngine.Ring("Ring 1", 0, 100, 0),
                        new AirspaceEngine.Ring("Ring 2", 40, 100, 30),
                        new AirspaceEngine.Ring("Ring 3", 80, 100, 60)),
                5.0, 1.0f, 1.0f, 300L);
    }

    @Test
    void saveThenLoadRoundTrip() {
        AirspaceEngine engine = new AirspaceEngine(config);
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 0);
        engine.deliverRing(uuid, 0, 100, 0, 10);
        engine.deliverRing(uuid, 40, 100, 30, 20);
        engine.deliverRing(uuid, 80, 100, 60, 30);
        // Best recorded: (30 - 0) * 50 = 1500ms.
        assertEquals(1500L, engine.bestMs(uuid));

        assertTrue(persistence.save(engine));
        Map<String, Object> loaded = persistence.load();
        assertNotNull(loaded);
        @SuppressWarnings("unchecked")
        Map<String, Object> players = (Map<String, Object>) loaded.get("players");
        assertNotNull(players);
        @SuppressWarnings("unchecked")
        Map<String, Object> entry = (Map<String, Object>) players.get(uuid.toString());
        assertNotNull(entry);
        // The personal best is carried forward across a reload.
        assertEquals(1500L, ((Number) entry.get("bestMs")).longValue());
    }

    @Test
    void saveThenLoadRoundTripCarriesBestIntoNewEngine() {
        // The plugin path: reload the persisted map into a fresh engine and
        // check the personal best survives a restart.
        AirspaceEngine engine = new AirspaceEngine(config);
        UUID uuid = UUID.randomUUID();
        engine.register(uuid, "Alice");
        engine.startRun(uuid, 0);
        engine.deliverRing(uuid, 0, 100, 0, 10);
        engine.deliverRing(uuid, 40, 100, 30, 20);
        engine.deliverRing(uuid, 80, 100, 60, 30);
        assertEquals(1500L, engine.bestMs(uuid));

        assertTrue(persistence.save(engine));
        Map<String, Object> loaded = persistence.load();
        AirspaceEngine reloaded = AirspaceEngine.fromMap(config, loaded);
        assertEquals(1500L, reloaded.bestMs(uuid), "personal best must survive a restart");
        // In-flight progress is not restored: only the best is carried forward.
        assertTrue(reloaded.run(uuid).notStarted());
    }

    @Test
    void loadReturnsNullWhenNoFile() {
        assertTrue(persistence.load() == null);
    }

    @Test
    void loadOfCorruptFileReturnsNull() throws java.io.IOException {
        java.nio.file.Files.write(tempDir.resolve("records.yml"),
                "this is: [not\nvalid yaml {{{".getBytes());
        assertTrue(persistence.load() == null);
    }

    @Test
    void saveReplacesCorruptFile() throws java.io.IOException {
        java.nio.file.Files.write(tempDir.resolve("records.yml"),
                "this is: [not\nvalid yaml {{{".getBytes());
        AirspaceEngine engine = new AirspaceEngine(config);
        assertTrue(persistence.save(engine));
        Map<String, Object> loaded = persistence.load();
        assertNotNull(loaded);
    }

    @Test
    void deleteRemovesFile() {
        AirspaceEngine engine = new AirspaceEngine(config);
        assertTrue(persistence.save(engine));
        persistence.delete();
        assertTrue(persistence.load() == null);
    }
}

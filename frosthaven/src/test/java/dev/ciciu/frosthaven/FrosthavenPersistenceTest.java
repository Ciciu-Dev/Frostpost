package dev.ciciu.frosthaven;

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
 * Tests for the village YAML persistence layer using a temporary directory.
 */
class FrosthavenPersistenceTest {

    private @TempDir Path tempDir;
    private FrosthavenPersistence persistence;
    private FrosthavenEngine.Config config;

    @BeforeEach
    void setup() {
        persistence = new FrosthavenPersistence(tempDir.toFile());
        config = new FrosthavenEngine.Config(
                100, 1200, 600, 10, 12, 25, 5, 30, 1, 100);
    }

    @Test
    void saveThenLoadRoundTrip() {
        FrosthavenEngine engine = new FrosthavenEngine(config);
        engine.initialize(0);
        UUID uuid = UUID.randomUUID();
        engine.player(uuid, "Alice");
        engine.help(uuid, 5);

        assertTrue(persistence.save(engine));
        Map<String, Object> loaded = persistence.load();
        assertNotNull(loaded);
        assertEquals(5, ((Number) loaded.get("starPoints")).intValue());
        assertEquals(false, loaded.get("starUnlocked"));
        // Player state is persisted under the uuid string key.
        Map<?, ?> players = (Map<?, ?>) loaded.get("players");
        assertNotNull(players);
        @SuppressWarnings("unchecked")
        Map<String, Object> entry = (Map<String, Object>) players.get(uuid.toString());
        assertEquals(5, ((Number) entry.get("helpUsed")).intValue());
        assertEquals(5, ((Number) entry.get("requestHelp")).intValue());
    }

    @Test
    void loadReturnsNullWhenNoFile() {
        assertTrue(persistence.load() == null);
    }

    @Test
    void saveReplacesCorruptFile() throws java.io.IOException {
        // Create a corrupt file.
        java.nio.file.Files.write(tempDir.resolve("village.yml"),
                "this is: [not\nvalid yaml {{{".getBytes());
        // A save should replace it with valid content, not crash.
        FrosthavenEngine engine = new FrosthavenEngine(config);
        engine.initialize(0);
        assertTrue(persistence.save(engine));
        Map<String, Object> loaded = persistence.load();
        assertNotNull(loaded);
        assertEquals(0, ((Number) loaded.get("starPoints")).intValue());
    }

    @Test
    void loadOfCorruptFileReturnsNull() throws java.io.IOException {
        java.nio.file.Files.write(tempDir.resolve("village.yml"),
                "this is: [not\nvalid yaml {{{".getBytes());
        // A corrupt file loads as null so the caller starts fresh.
        assertTrue(persistence.load() == null);
    }

    @Test
    void deleteRemovesFile() {
        FrosthavenEngine engine = new FrosthavenEngine(config);
        engine.initialize(0);
        assertTrue(persistence.save(engine));
        persistence.delete();
        assertTrue(persistence.load() == null);
    }
}

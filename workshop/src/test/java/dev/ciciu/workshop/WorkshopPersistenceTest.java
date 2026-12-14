package dev.ciciu.workshop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the YAML persistence layer using a temporary directory.
 */
class WorkshopPersistenceTest {

    private @TempDir Path tempDir;
    private WorkshopPersistence persistence;
    private final UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");

    @BeforeEach
    void setup() {
        persistence = new WorkshopPersistence(tempDir.toFile());
    }

    @AfterEach
    void cleanup() {
        // No-op; TempDir handles removal.
    }

    @Test
    void saveThenLoadRoundTrip() {
        PlayerWorkshop w = new PlayerWorkshop(uuid, 42, 7, 3, 2);
        assertTrue(persistence.save(uuid, w));
        Map<String, Object> loaded = persistence.load(uuid);
        assertNotNull(loaded);
        assertEquals(42, ((Number) loaded.get("coins")).intValue());
        assertEquals(7, ((Number) loaded.get("wood")).intValue());
        assertEquals(3, ((Number) loaded.get("candy")).intValue());
        assertEquals(2, ((Number) loaded.get("elfLevel")).intValue());
    }

    @Test
    void loadReturnsNullWhenNoFile() {
        assertTrue(persistence.load(uuid) == null);
    }

    @Test
    void saveReplacesCorruptFile() throws java.io.IOException {
        // Create a corrupt file.
        java.nio.file.Files.write(tempDir.resolve(uuid + ".yml"),
                "this is: [not\nvalid yaml {{{".getBytes());
        // A save should replace it with valid content, not crash.
        PlayerWorkshop w = new PlayerWorkshop(uuid, 1, 1, 1, 1);
        assertTrue(persistence.save(uuid, w));
        Map<String, Object> loaded = persistence.load(uuid);
        assertNotNull(loaded);
        assertEquals(1, ((Number) loaded.get("coins")).intValue());
        // The replacement must be readable, not just present on disk.
        PlayerWorkshop reloaded = PlayerWorkshop.fromMap(uuid, loaded, 100);
        assertEquals(1, reloaded.coins());
        assertEquals(1, reloaded.wood());
        assertEquals(1, reloaded.candy());
        assertEquals(1, reloaded.elfLevel());
    }

    @Test
    void deleteRemovesFile() {
        PlayerWorkshop w = new PlayerWorkshop(uuid, 1, 1, 1, 1);
        assertTrue(persistence.save(uuid, w));
        persistence.delete(uuid);
        assertTrue(persistence.load(uuid) == null);
    }

    @Test
    void fromMapHandlesCorruptValues() {
        Map<String, Object> map = new HashMap<>();
        map.put("coins", "not-a-number");
        map.put("wood", -5);
        map.put("candy", null);
        map.put("elfLevel", 999); // out of range
        map.put("orders", "garbage");
        PlayerWorkshop w = PlayerWorkshop.fromMap(uuid, map, 100);
        assertEquals(100, w.coins()); // falls back to startingCoins
        assertEquals(0, w.wood()); // negative clamped to 0
        assertEquals(0, w.candy());
        assertEquals(PlayerWorkshop.MAX_ELF_LEVEL, w.elfLevel()); // clamped
        assertEquals(0, w.pendingOrders());
    }

    @Test
    void fromMapRebuildsOrders() {
        Map<String, Object> order = new HashMap<>();
        order.put("toy", "wreath");
        order.put("finish", 500L);
        Map<String, Object> orders = new HashMap<>();
        orders.put("wreath", order);
        Map<String, Object> map = new HashMap<>();
        map.put("coins", 10);
        map.put("wood", 5);
        map.put("candy", 4);
        map.put("orders", orders);
        PlayerWorkshop w = PlayerWorkshop.fromMap(uuid, map, 0);
        assertEquals(1, w.pendingOrders());
        assertEquals(500L, w.pendingFor(ToyCatalog.byId("wreath")).finishTicks());
    }

    @Test
    void fromMapNullMapReturnsDefaults() {
        PlayerWorkshop w = PlayerWorkshop.fromMap(uuid, null, 100);
        assertEquals(100, w.coins());
        assertEquals(0, w.wood());
        assertEquals(0, w.candy());
        assertEquals(1, w.elfLevel());
    }

    @Test
    void fromMapHandlesLongValues() {
        Map<String, Object> map = new HashMap<>();
        map.put("coins", 7L); // in-range Long is unboxed
        map.put("wood", 2_500_000_000L); // out of int range -> default 0
        map.put("elfLevel", -3L); // below 0 -> clamped to 0, then to 1
        PlayerWorkshop w = PlayerWorkshop.fromMap(uuid, map, 100);
        assertEquals(7, w.coins());
        assertEquals(0, w.wood());
        assertEquals(0, w.candy());
        assertEquals(1, w.elfLevel());
    }
}

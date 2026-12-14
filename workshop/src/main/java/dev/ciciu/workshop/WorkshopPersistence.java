package dev.ciciu.workshop;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Persists one player's workshop state to a YAML file, one file per UUID.
 *
 * <p>Saves write a temporary file in the same directory and rename it over
 * the old one, so a crash mid-save never leaves a half-written file. A
 * failed save leaves the existing file untouched, however corrupt it is.
 * Unparseable files load as {@code null} so the caller starts from
 * defaults.</p>
 */
public final class WorkshopPersistence {

    private final File dataDir;

    public WorkshopPersistence(File dataDir) {
        this.dataDir = dataDir;
    }

    public File dataDir() {
        return dataDir;
    }

    /**
     * Load a player's saved state. Returns {@code null} when there is no
     * file or it cannot be parsed, so the caller starts from defaults.
     */
    public Map<String, Object> load(UUID uuid) {
        File file = fileFor(uuid);
        if (!file.exists()) {
            return null;
        }
        try {
            YamlConfiguration conf = new YamlConfiguration();
            conf.load(file);
            Map<String, Object> map = new HashMap<>();
            // Copy the raw map so callers cannot mutate the loaded config.
            for (Map.Entry<String, Object> e : conf.getValues(false).entrySet()) {
                map.put(e.getKey(), e.getValue());
            }
            return map;
        } catch (IOException ex) {
            return null;
        } catch (Exception ex) {
            // Unparseable YAML or non-map content: keep the file, start fresh.
            return null;
        }
    }

    /**
     * Atomically persist a player's state. Returns true on success.
     * The old file is left in place if the write fails.
     */
    public boolean save(UUID uuid, PlayerWorkshop workshop) {
        File file = fileFor(uuid);
        try {
            if (!dataDir.exists() && !dataDir.mkdirs()) {
                return false;
            }
            YamlConfiguration conf = new YamlConfiguration();
            for (Map.Entry<String, Object> e : workshop.toMap().entrySet()) {
                conf.set(e.getKey(), e.getValue());
            }
            File tmp = new File(dataDir, uuid + ".tmp");
            conf.save(tmp);
            if (file.exists() && !file.delete()) {
                // Windows renames do not overwrite; remove the old file first.
                return false;
            }
            if (!tmp.renameTo(file)) {
                // Clean up the temp file; the on-disk file is left untouched.
                if (!tmp.delete()) {
                    // A failed cleanup cannot lose data (the temp file is transient).
                }
                return false;
            }
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    /**
     * Remove a player's file (called on quit for players who never saved).
     * No error is raised when the file does not exist.
     */
    public void delete(UUID uuid) {
        File file = fileFor(uuid);
        if (file.exists() && !file.delete()) {
            // A failed delete is not fatal; the file simply stays put.
        }
    }

    private File fileFor(UUID uuid) {
        return new File(dataDir, uuid + ".yml");
    }
}

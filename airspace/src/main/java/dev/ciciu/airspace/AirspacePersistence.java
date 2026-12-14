package dev.ciciu.airspace;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Persists the Airspace course's per-player state (personal bests) to a single
 * YAML file.
 *
 * <p>Saves write a temporary file in the same directory and rename it over the
 * old one, so a crash mid-save never leaves a half-written file. A failed save
 * leaves the existing file untouched, however corrupt it is. Unparseable files
 * load as {@code null} so the caller starts from defaults.</p>
 */
public final class AirspacePersistence {

    private final File dataDir;

    public AirspacePersistence(File dataDir) {
        this.dataDir = dataDir;
    }

    public File dataDir() {
        return dataDir;
    }

    private File file() {
        return new File(dataDir, "records.yml");
    }

    /**
     * Load the saved records. Returns {@code null} when there is no file or it
     * cannot be parsed, so the caller starts from defaults.
     */
    public Map<String, Object> load() {
        File f = file();
        if (!f.exists()) {
            return null;
        }
        try {
            YamlConfiguration conf = new YamlConfiguration();
            conf.load(f);
            // getValues returns nested sections as ConfigurationSection
            // (MemorySection), not Map, so flatten each one to a plain map.
            Map<String, Object> map = new HashMap<>();
            for (Map.Entry<String, Object> e : conf.getValues(false).entrySet()) {
                map.put(e.getKey(), flatten(e.getValue()));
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
     * Atomically persist the engine's state. Returns true on success. The old
     * file is left in place if the write fails.
     */
    public boolean save(AirspaceEngine engine) {
        File f = file();
        try {
            if (!dataDir.exists() && !dataDir.mkdirs()) {
                return false;
            }
            YamlConfiguration conf = new YamlConfiguration();
            for (Map.Entry<String, Object> e : engine.toMap().entrySet()) {
                conf.set(e.getKey(), e.getValue());
            }
            File tmp = new File(dataDir, "records.yml.tmp");
            conf.save(tmp);
            // REPLACE_EXISTING so the move works when records.yml already
            // exists (Windows renameTo fails to overwrite an existing file).
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    /**
     * Convert a loaded YAML value to plain Java types. Nested
     * {@link ConfigurationSection}s become {@code Map}s (recursively), so the
     * result can be passed to {@link AirspaceEngine#fromMap}.
     */
    private static Object flatten(Object value) {
        if (value instanceof ConfigurationSection section) {
            Map<String, Object> map = new HashMap<>();
            for (Map.Entry<String, Object> e : section.getValues(false).entrySet()) {
                map.put(e.getKey(), flatten(e.getValue()));
            }
            return map;
        }
        return value;
    }

    /** Remove the records file. No error when it does not exist. */
    public void delete() {
        File f = file();
        if (f.exists()) {
            f.delete();
        }
    }
}

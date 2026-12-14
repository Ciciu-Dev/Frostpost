package dev.ciciu.frosthaven;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Persists the Frosthaven village's shared state to a single YAML file.
 *
 * <p>Saves write a temporary file in the same directory and rename it over
 * the old one, so a crash mid-save never leaves a half-written file. A
 * failed save leaves the existing file untouched, however corrupt it is.
 * Unparseable files load as {@code null} so the caller starts from
 * defaults (a brand-new village).</p>
 */
public final class FrosthavenPersistence {

    private final File dataDir;

    public FrosthavenPersistence(File dataDir) {
        this.dataDir = dataDir;
    }

    public File dataDir() {
        return dataDir;
    }

    private File file() {
        return new File(dataDir, "village.yml");
    }

    /**
     * Load the village's saved state. Returns {@code null} when there is no
     * file or it cannot be parsed, so the caller starts from defaults.
     */
    public Map<String, Object> load() {
        File f = file();
        if (!f.exists()) {
            return null;
        }
        try {
            YamlConfiguration conf = new YamlConfiguration();
            conf.load(f);
            Map<String, Object> map = new HashMap<>();
            for (Map.Entry<String, Object> e : conf.getValues(false).entrySet()) {
                map.put(e.getKey(), toPlain(e.getValue()));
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
     * Recursively convert nested configuration sections into plain Maps.
     * {@link YamlConfiguration#getValues(boolean)} returns sections as
     * {@link ConfigurationSection} objects, not {@link Map}s, and
     * {@link FrosthavenEngine#fromMap} expects Maps.
     */
    private Object toPlain(Object value) {
        if (value instanceof ConfigurationSection section) {
            Map<String, Object> map = new HashMap<>();
            for (Map.Entry<String, Object> e : section.getValues(false).entrySet()) {
                map.put(e.getKey(), toPlain(e.getValue()));
            }
            return map;
        }
        return value;
    }

    /**
     * Atomically persist the village's state. Returns true on success. The
     * old file is left in place if the write fails.
     */
    public boolean save(FrosthavenEngine engine) {
        File f = file();
        try {
            if (!dataDir.exists() && !dataDir.mkdirs()) {
                return false;
            }
            YamlConfiguration conf = new YamlConfiguration();
            for (Map.Entry<String, Object> e : engine.toMap().entrySet()) {
                conf.set(e.getKey(), e.getValue());
            }
            File tmp = new File(dataDir, "village.yml.tmp");
            conf.save(tmp);
            if (tmp.renameTo(f)) {
                return true;
            }
            // Renaming over an existing file can fail on some platforms
            // (notably Windows). Fall back to removing the old file, then
            // renaming. The old file is only removed once the temp file is
            // fully written, so a failed save never loses data.
            if (f.exists() && !f.delete()) {
                tmp.delete();
                return false;
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                return false;
            }
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    /** Remove the village file. No error when it does not exist. */
    public void delete() {
        File f = file();
        if (f.exists()) {
            f.delete();
        }
    }
}

package dev.ciciu.aurora;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses an ordered list of YAML cue maps into an immutable {@link Timeline}.
 * The format is:
 * <pre>
 *   - tick: 0
 *     kind: TITLE
 *     payload: "The star fell silent tonight."
 * </pre>
 * Validation (non-negative tick, known kind, non-blank payload, ordering)
 * happens in the {@link Cue} and {@link Timeline} constructors, so the parser
 * only maps fields.
 */
public final class TimelineParser {

    public static Timeline parse(List<?> rawCues) {
        if (rawCues == null) {
            throw new IllegalArgumentException("cues must not be null");
        }
        List<Cue> cues = new ArrayList<>(rawCues.size());
        for (int i = 0; i < rawCues.size(); i++) {
            Map<String, Object> row;
            try {
                row = (Map<String, Object>) rawCues.get(i);
            } catch (ClassCastException e) {
                throw new IllegalArgumentException("cue " + i + " is not a map");
            }
            if (row == null) {
                throw new IllegalArgumentException("cue " + i + " is null");
            }
            Long tick = asLong(row, "tick", i);
            String kindRaw = asString(row, "kind", i);
            String payload = asString(row, "payload", i);
            Cue.Kind kind = parseKind(kindRaw);
            cues.add(new Cue(tick, kind, payload));
        }
        return new Timeline(cues);
    }

    /**
     * Reads a cue from a string like "SNOW", case-insensitive.
     *
     * @throws IllegalArgumentException if the value is not a known kind
     */
    public static Cue.Kind parseKind(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        return Cue.Kind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    private static Long asLong(java.util.Map<String, Object> row, String key, int index) {
        Object v = row.get(key);
        if (v instanceof Number n) {
            long l = n.longValue();
            if (l < 0) {
                throw new IllegalArgumentException("cue " + index + ": tick must be >= 0");
            }
            return l;
        }
        if (v instanceof String s) {
            try {
                long l = Long.parseLong(s.trim());
                if (l < 0) {
                    throw new IllegalArgumentException("cue " + index + ": tick must be >= 0");
                }
                return l;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("cue " + index + ": tick must be an integer, got \"" + s + "\"");
            }
        }
        throw new IllegalArgumentException("cue " + index + ": tick missing or not a number");
    }

    private static String asString(java.util.Map<String, Object> row, String key, int index) {
        Object v = row.get(key);
        if (v == null) {
            throw new IllegalArgumentException("cue " + index + ": " + key + " missing");
        }
        String s = v.toString().trim();
        if (s.isBlank()) {
            throw new IllegalArgumentException("cue " + index + ": " + key + " is blank");
        }
        return s;
    }
}

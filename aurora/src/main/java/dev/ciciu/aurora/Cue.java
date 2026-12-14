package dev.ciciu.aurora;

import java.util.Objects;

/**
 * One event in the Aurora timeline. Pure data: no Bukkit types, so timelines
 * can be parsed, validated and replayed in unit tests.
 *
 * <p>Immutable: a {@code final} class with final fields, exposing an
 * all-args constructor with validation plus accessor methods (the same public
 * API a record would provide).
 */
public final class Cue {

    public enum Kind {
        SNOW,
        SOUND,
        TITLE,
        DIALOGUE
    }

    /** Tick offset from the start of the scene, must be >= 0. */
    private final long tick;
    /** Which cue this is. */
    private final Kind kind;
    /**
     * What to play:
     *   SNOW     -> "x y z count" (world coordinates + burst size, count 1..128)
     *   SOUND    -> a Bukkit sound name, e.g. "block.note_block.harp"
     *   TITLE    -> a title line (shown via the title action bar)
     *   DIALOGUE -> a dialogue line sent to the viewer's chat
     */
    private final String payload;

    /**
     * @param tick   tick offset from the start of the scene, >= 0
     * @param kind   which cue this is
     * @param payload what to play (see field docs)
     * @throws IllegalArgumentException if tick is negative, kind is null, or
     *                                  payload is null/blank
     */
    public Cue(long tick, Kind kind, String payload) {
        if (tick < 0) {
            throw new IllegalArgumentException("Tick must be >= 0, got " + tick);
        }
        if (kind == null) {
            throw new IllegalArgumentException("Kind must not be null");
        }
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Payload must not be blank");
        }
        this.tick = tick;
        this.kind = kind;
        this.payload = payload;
    }

    public long tick() {
        return tick;
    }

    public Kind kind() {
        return kind;
    }

    public String payload() {
        return payload;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Cue other)) return false;
        return kind == other.kind
                && payload.equals(other.payload)
                && tick == other.tick;
    }

    @Override
    public int hashCode() {
        return Objects.hash(tick, kind, payload);
    }

    @Override
    public String toString() {
        return "Cue[tick=" + tick + ", kind=" + kind + ", payload=" + payload + "]";
    }
}

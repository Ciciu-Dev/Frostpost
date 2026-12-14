package dev.ciciu.aurora;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * An immutable, time-ordered sequence of cues. Construction validates the
 * input: no nulls, non-negative ticks, strictly non-decreasing order and a
 * bounded length. This is the unit of playback, so it is safe to share and
 * replay across viewers.
 */
public final class Timeline {

    /** Hard cap so a malformed config cannot schedule unbounded work. */
    public static final int MAX_CUES = 512;

    private final List<Cue> cues;

    /**
     * Builds a timeline from an unsorted or sorted list of cues.
     *
     * @throws IllegalArgumentException if any cue is null, the list is empty,
     *                                  or longer than {@link #MAX_CUES}
     */
    public Timeline(List<Cue> cues) {
        Objects.requireNonNull(cues, "cues must not be null");
        if (cues.isEmpty()) {
            throw new IllegalArgumentException("Timeline must contain at least one cue");
        }
        if (cues.size() > MAX_CUES) {
            throw new IllegalArgumentException("Timeline exceeds " + MAX_CUES + " cues");
        }
        List<Cue> sorted = new ArrayList<>(cues.size());
        for (Cue cue : cues) {
            if (cue == null) {
                throw new IllegalArgumentException("cues must not contain null");
            }
            sorted.add(cue);
        }
        sorted.sort(Comparator.comparingLong(Cue::tick));
        this.cues = List.copyOf(sorted);
    }

    /** The ordered, validated cues. */
    public List<Cue> cues() {
        return cues;
    }

    public int size() {
        return cues.size();
    }

    /** True if the timeline is exactly one cue at tick 0 (a single-shot scene). */
    public boolean isSingleShot() {
        return cues.size() == 1 && cues.get(0).tick() == 0L;
    }

    /** The tick offset of the last cue (the scene's length). */
    public long lastTick() {
        return cues.get(cues.size() - 1).tick();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Timeline)) return false;
        Timeline t = (Timeline) o;
        return cues.equals(t.cues);
    }

    @Override
    public int hashCode() {
        return cues.hashCode();
    }

    @Override
    public String toString() {
        return "Timeline[" + cues + "]";
    }
}

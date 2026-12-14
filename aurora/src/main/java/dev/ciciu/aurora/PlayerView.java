package dev.ciciu.aurora;

import java.util.UUID;

/**
 * The minimal view of a player that the engine needs: identity (for session
 * keys) and a name (for logs). This keeps the engine free of the full
 * {@code Player} API so the playback rules can be unit-tested without a
 * server — and without loading heavy Bukkit classes such as the
 * {@code Material} enum.
 */
public interface PlayerView {

    /** Unique player id; used as the session key. */
    UUID getUniqueId();

    /** Display name; used in log messages. */
    String getName();
}

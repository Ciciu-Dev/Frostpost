package dev.ciciu.frosthaven;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Adapts Bukkit player events to the {@link FrosthavenEngine}. The engine
 * decides the rules; this class only registers player state on join.
 *
 * <p>Per-player state is intentionally kept in the engine across quit so
 * that reputation and daily quota are not lost when a player leaves and
 * returns. The engine persists everything on disable, so nothing here
 * needs to be cleaned up on quit.</p>
 */
public final class FrosthavenListener implements Listener {

    private final FrosthavenEngine engine;

    public FrosthavenListener(FrosthavenEngine engine) {
        this.engine = engine;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (engine == null) {
            return;
        }
        Player player = event.getPlayer();
        // Register the player in the village so they can work.
        engine.player(player.getUniqueId(), player.getName());
    }
}

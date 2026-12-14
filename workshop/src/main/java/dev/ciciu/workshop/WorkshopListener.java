package dev.ciciu.workshop;

import java.util.UUID;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Wires player join/quit to the persistence layer. No gameplay logic here;
 * the listener only keeps the in-memory map in sync with disk.
 */
public class WorkshopListener implements Listener {

    private final WorkshopPlugin plugin;

    public WorkshopListener(WorkshopPlugin plugin) {
        if (plugin == null) {
            throw new IllegalArgumentException("plugin");
        }
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        // Touch the state so it is loaded into memory on join.
        plugin.player(p.getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        UUID uuid = p.getUniqueId();
        PlayerWorkshop w = plugin.player(uuid);
        plugin.persistence().save(uuid, w);
        plugin.forget(uuid);
    }
}

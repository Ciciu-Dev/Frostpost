package dev.ciciu.airspace;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.UUID;

/**
 * Adapts Bukkit player events to the {@link AirspaceEngine}. The engine decides
 * the rules; this class only registers player state, checks ring deliveries on
 * movement and teleport, and closes runs on quit/world change (the plugin
 * restores flight).
 *
 * <p>Movement handling is deliberately cheap: we skip cancelled moves, guard
 * against a null world/destination, and only do a distance check when the player
 * is actually in an active run.</p>
 */
public final class AirspaceListener implements Listener {

    private final AirspacePlugin plugin;

    public AirspaceListener(AirspacePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (plugin.engine() == null) {
            return;
        }
        Player player = event.getPlayer();
        // Register the player so they can opt into the course and have a record.
        plugin.engine().register(player.getUniqueId(), player.getName());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        // Restore flight and close the run if they were on the course.
        plugin.onQuit(uuid, player);
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        // Ignore cancelled moves and players not in an active run.
        if (event.isCancelled()) {
            return;
        }
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (plugin.isActive(uuid)) {
            // Guard the world and destination before any lookup.
            org.bukkit.World world = player.getWorld();
            if (world == null) {
                return;
            }
            org.bukkit.Location dest = event.getTo();
            if (dest == null) {
                return;
            }
            // Only check if the destination is in the same world (cheap guard).
            if (!dest.getWorld().equals(world)) {
                return;
            }
            long nowTicks = plugin.currentTick(player);
            int delivered = plugin.engine().deliverRing(uuid, dest.getX(), dest.getY(), dest.getZ(), nowTicks);
            if (delivered >= 0) {
                onRingDelivered(player, delivered);
            }
        }
    }

    /**
     * A world change is an exit: restore flight and close the run (best
     * preserved). The course lives in one world, so no ring check is needed
     * across worlds. This fires for any cause — portal, command, plugin — so
     * it covers every way a player leaves the course world.
     */
    @EventHandler
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (!plugin.isActive(uuid)) {
            return;
        }
        plugin.onQuit(uuid, player);
    }

    @EventHandler
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (!plugin.isActive(uuid)) {
            return;
        }
        // A teleport within the same world may have dropped them through a
        // ring. A world change is handled by onPlayerChangedWorld instead. A
        // teleport may not be followed by a move (e.g. they land on the
        // finish and stand still), so check the new position now.
        org.bukkit.Location dest = event.getTo();
        if (dest != null && dest.getWorld() != null && dest.getWorld().equals(player.getWorld())) {
            long nowTicks = plugin.currentTick(player);
            int delivered = plugin.engine().deliverRing(uuid, dest.getX(), dest.getY(), dest.getZ(), nowTicks);
            if (delivered >= 0) {
                onRingDelivered(player, delivered);
            }
        }
    }

    private void onRingDelivered(Player player, int ringIndex) {
        AirspaceEngine engine = plugin.engine();
        if (engine == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (engine.ringsRemaining(uuid) == 0) {
            // Final ring delivered: the engine already finished the run and
            // recorded the best. Restore flight and celebrate.
            plugin.onFinish(player, plugin.currentTick(player));
        } else {
            // A non-final ring: confirm the delivery and point to the next one.
            player.sendMessage(plugin.colour("Delivered ring " + (ringIndex + 1) + ". Next: " + plugin.describeNextRing(player)));
            player.spawnParticle(org.bukkit.Particle.SNOWFLAKE, player.getLocation(), 8);
            player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BELL, 0.5f, 1.0f);
        }
    }
}

package dev.ciciu.nutcracker;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Adapts Bukkit events to the {@link NutcrackerEngine}. The engine decides
 * the rules; this class only applies the side effects (boss bar, particles,
 * sounds, damage).
 */
public final class NutcrackerListener implements Listener {

    private final NutcrackerEngine engine;
    private final NutcrackerPlugin plugin;

    public NutcrackerListener(NutcrackerPlugin plugin, NutcrackerEngine engine) {
        this.plugin = plugin;
        this.engine = engine;
    }

    @EventHandler
    public void onEntityDamage(EntityDamageEvent event) {
        if (engine == null || !engine.running()) {
            return;
        }
        Entity entity = event.getEntity();

        // Player hits the boss: forward damage to the engine, which clamps it.
        if (entity == plugin.getBossEntity()) {
            // Only count damage dealt by players; the boss never damages itself.
            if (event.getDamageSource() != null
                    && event.getDamageSource().getCausingEntity() instanceof Player) {
                engine.damageBoss(event.getDamage());
            }
            return;
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        if (engine == null || !engine.running()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (entity == plugin.getBossEntity()) {
            // Safety net for a death the engine did not track: damageBoss is
            // a no-op once the boss is dead, so this cannot double-count it.
            engine.damageBoss(99999.0);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (engine == null || !engine.running()) {
            return;
        }
        Player player = event.getPlayer();
        // Only players in the boss's world can fight the boss.
        if (plugin.getBossWorld() != null && !player.getWorld().equals(plugin.getBossWorld())) {
            return;
        }
        if (engine.addFighter(plugin.toFighter(player))) {
            plugin.addBossBarViewer(player);
            plugin.bossJoin(player);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (engine == null || !engine.running()) {
            return;
        }
        Player player = event.getPlayer();
        engine.removeFighter(player.getUniqueId());
        plugin.removeBossBarViewer(player);
        plugin.bossLeave(player);
    }
}

package dev.ciciu.aurora;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Adapts the real Bukkit scheduler to the engine's {@link AuroraEngine.TickScheduler}
 * interface.
 */
final class BukkitSchedulerAdapter implements AuroraEngine.TickScheduler {

    private final JavaPlugin plugin;

    BukkitSchedulerAdapter(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public BukkitTask runTaskTimer(Runnable task, long delay, long period) {
        return plugin.getServer().getScheduler().runTaskTimer(plugin, task, delay, period);
    }

    @Override
    public void cancel(BukkitTask task) {
        task.cancel();
    }
}

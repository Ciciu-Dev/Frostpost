package dev.ciciu.frosthaven;

import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Frosthaven: a living Christmas village.
 *
 * <p>The engine ({@link FrosthavenEngine}) holds all the game rules —
 * scheduled elf jobs, the daily supply request, reputation, and the Great
 * Star unlock. This class only translates between the server and that
 * model, keeping Bukkit work on the main thread: the tick task, commands,
 * join/quit, persistence, and presentation (messages, particles, sounds).
 * </p>
 */
public class FrosthavenPlugin extends JavaPlugin {

    private FrosthavenEngine engine;
    private FrosthavenPersistence persistence;
    private BukkitTask tickTask;
    private ItemDisplay starMarker;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        validateConfig();

        File dir = getDataFolder();
        persistence = new FrosthavenPersistence(dir);

        FrosthavenEngine.Config config = loadConfig();
        // Load the saved village, or start fresh if there is none.
        Map<String, Object> saved = persistence.load();
        engine = FrosthavenEngine.fromMap(config, saved);
        // Baseline the day to the current world time so the first tick does
        // not trigger a spurious rollover, and give a fresh village its
        // first supply request.
        engine.initialize(currentTick());

        // Restore the visible unlock: if the saved village already has the
        // Great Star lit, respawn the nether-star marker.
        if (engine.starUnlocked()) {
            spawnStarMarker();
        }

        getServer().getPluginManager().registerEvents(new FrosthavenListener(engine), this);

        // The tick task drives the village on the main thread, once per
        // server tick. The engine reads the world's full time as the clock.
        tickTask = getServer().getScheduler().runTaskTimer(this, this::tick, 0L, 1L);

        getLogger().info("Frosthaven enabled. Star at " + engine.starPoints() + " / " + engine.starTarget() + ".");
    }

    @Override
    public void onDisable() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        removeStarMarker();
        if (engine != null && persistence != null) {
            persistence.save(engine);
        }
        engine = null;
    }

    /** Build the engine config from the plugin config file, clamping invalid values. */
    public FrosthavenEngine.Config loadConfig() {
        var c = getConfig();
        return new FrosthavenEngine.Config(
                c.getInt("village.starTarget"),
                c.getInt("jobs.jobInterval"),
                c.getInt("jobs.jobDuration"),
                c.getInt("jobs.jobPoints"),
                c.getInt("supply.requestSize"),
                c.getInt("supply.rewardPoints"),
                c.getInt("supply.reputationReward"),
                c.getInt("contribute.dailyQuota"),
                c.getInt("contribute.pointsPerHelp"),
                c.getInt("reputation.maxReputation"));
    }

    /**
     * Validate the config before anything is registered. Invalid values are
     * clamped to safe defaults and logged, so a bad config.yml can never
     * produce a negative target or an unbounded quota.
     */
    private void validateConfig() {
        var cfg = getConfig();
        var log = getLogger();
        if (cfg.getInt("village.starTarget") < 1) {
            log.warning("village.starTarget must be >= 1; using default of 100.");
            cfg.set("village.starTarget", 100);
        }
        if (cfg.getInt("jobs.jobInterval") < 1) {
            log.warning("jobs.jobInterval must be >= 1; using default of 1200.");
            cfg.set("jobs.jobInterval", 1200);
        }
        if (cfg.getInt("jobs.jobDuration") < 1) {
            log.warning("jobs.jobDuration must be >= 1; using default of 600.");
            cfg.set("jobs.jobDuration", 600);
        }
        if (cfg.getInt("jobs.jobPoints") < 1) {
            log.warning("jobs.jobPoints must be >= 1; using default of 10.");
            cfg.set("jobs.jobPoints", 10);
        }
        if (cfg.getInt("supply.requestSize") < 1) {
            log.warning("supply.requestSize must be >= 1; using default of 12.");
            cfg.set("supply.requestSize", 12);
        }
        if (cfg.getInt("supply.rewardPoints") < 1) {
            log.warning("supply.rewardPoints must be >= 1; using default of 25.");
            cfg.set("supply.rewardPoints", 25);
        }
        if (cfg.getInt("supply.reputationReward") < 1) {
            log.warning("supply.reputationReward must be >= 1; using default of 5.");
            cfg.set("supply.reputationReward", 5);
        }
        if (cfg.getInt("contribute.dailyQuota") < 1) {
            log.warning("contribute.dailyQuota must be >= 1; using default of 30.");
            cfg.set("contribute.dailyQuota", 30);
        }
        if (cfg.getInt("contribute.pointsPerHelp") < 1) {
            log.warning("contribute.pointsPerHelp must be >= 1; using default of 1.");
            cfg.set("contribute.pointsPerHelp", 1);
        }
        if (cfg.getInt("reputation.maxReputation") < 1) {
            log.warning("reputation.maxReputation must be >= 1; using default of 100.");
            cfg.set("reputation.maxReputation", 100);
        }
    }

    // ---- command ----------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("frosthaven.use")) {
            sender.sendMessage(colour("You need permission: frosthaven.use"));
            return true;
        }
        if (args.length == 0) {
            showStatus(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        switch (sub) {
            case "work":
                handleWork(sender);
                break;
            case "help":
                showHelp(sender);
                break;
            case "reset":
                handleReset(sender);
                break;
            default:
                sender.sendMessage(colour("Unknown subcommand: " + sub + ". Try /frosthaven work or /frosthaven help."));
                return true;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("frosthaven.use")) {
            return List.of();
        }
        if (args.length < 1) {
            return List.of("work", "help", "reset");
        }
        return List.of();
    }

    private void showStatus(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(colour("This command is for players."));
            return;
        }
        register(p);
        FrosthavenEngine.SupplyRequest supply = engine.supply();

        StringBuilder sb = new StringBuilder();
        sb.append("Frosthaven Village: ");
        sb.append("Star ").append(engine.starPoints()).append(" / ").append(engine.starTarget());
        if (engine.starUnlocked()) {
            sb.append(" — the Great Star is lit! ✦");
        }
        sb.append('\n');

        FrosthavenEngine.JobInfo job = engine.currentJob();
        if (job != null) {
            sb.append("Elves working: ").append(job.name()).append(" (").append(job.points).append(" pts)");
        } else {
            sb.append("Elves resting");
        }
        sb.append('\n');

        if (supply != null && !supply.expired(currentTick())) {
            sb.append("Supply request: ").append(supply.remaining()).append(" of ").append(supply.size).append(" needed");
            if (supply.fulfilled()) {
                sb.append(" — fulfilled! 🎁");
            }
            sb.append('\n');
        }

        sb.append("Your reputation: ").append(engine.playerReputation(p.getUniqueId()));
        sb.append(", help remaining: ").append(engine.playerHelpRemaining(p.getUniqueId()));
        sb.append('\n');
        sb.append("Elves say: \u00A7E\"").append(engine.dialogue(currentTick())).append("\u00A7R\"");
        sender.sendMessage(sb.toString());
    }

    private void handleWork(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(colour("This command is for players."));
            return;
        }
        register(p);
        UUID uuid = p.getUniqueId();
        if (engine.playerHelpRemaining(uuid) <= 0) {
            sender.sendMessage(colour("Your daily help quota is used up. It refills at midnight."));
            return;
        }
        if (engine.supply() != null && engine.supply().fulfilled()) {
            sender.sendMessage(colour("The supply request is already fulfilled today. Come back at midnight."));
            return;
        }
        if (engine.help(uuid, 1)) {
            sender.sendMessage(colour("You helped the village! +1 star, +1 supply."));
            workEffect(p);
        } else {
            sender.sendMessage(colour("Could not help right now."));
        }
    }

    private void register(Player p) {
        engine.player(p.getUniqueId(), p.getName());
    }

    private void handleReset(CommandSender sender) {
        if (!sender.hasPermission("frosthaven.admin")) {
            sender.sendMessage(colour("You need permission: frosthaven.admin"));
            return;
        }
        if (engine == null) {
            sender.sendMessage(colour("The village is not running."));
            return;
        }
        // Wipe the village's shared state (star, job, supply, and per-player
        // reputation/help) and persist the fresh village. No world blocks are
        // touched. The engine is reset in place so the registered listener
        // keeps using the same instance.
        engine.reset(currentTick());
        removeStarMarker();
        if (persistence != null) {
            persistence.save(engine);
        }
        sender.sendMessage(colour("The village has been reset to a fresh start."));
    }

    private void showHelp(CommandSender sender) {
        sender.sendMessage(colour("Frosthaven commands:"));
        sender.sendMessage(colour("  /frosthaven        Show village status"));
        sender.sendMessage(colour("  /frosthaven work   Do one unit of village help (spends 1 daily quota)"));
        sender.sendMessage(colour("  /frosthaven help   This help"));
    }

    // ---- tick ---------------------------------------------------------------------

    private void tick() {
        if (engine == null) {
            return;
        }
        long nowTicks = currentTick();
        List<String> events = engine.tick(nowTicks);
        if (events.isEmpty()) {
            return;
        }
        for (String event : events) {
            switch (event) {
                case "job_finished":
                    announceJobFinished();
                    break;
                case "rollover":
                    announceRollover();
                    break;
                case "star_unlocked":
                    announceStarUnlock();
                    break;
                default:
                    break;
            }
        }
    }

    private long currentTick() {
        World world = getServer().getWorlds().stream()
                .filter(w -> w != null)
                .findFirst()
                .orElse(null);
        if (world == null) {
            return 0L;
        }
        return world.getFullTime();
    }

    // ---- announcements ------------------------------------------------------------

    private void announceJobFinished() {
        int points = engine != null ? engine.config().jobPoints : 10;
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendMessage(colour("The elves finished their job! +" + points + " star points."));
        }
    }

    private void announceRollover() {
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendMessage(colour("A new day dawns in Frosthaven! The daily quota refills and a new supply request arrives."));
        }
    }

    private void announceStarUnlock() {
        spawnStarMarker();
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendMessage(colour("The Great Star has been lit! Frosthaven shines!"));
            p.sendTitle("The Great Star", "Frosthaven is lit!", 1, 120, 5);
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 1.0f, 1.0f);
            p.spawnParticle(Particle.SNOWFLAKE, p.getLocation(), 16);
        }
    }

    /** Cheap work effect: a short puff of snowflakes at the player. Presentation only. */
    private void workEffect(Player p) {
        p.spawnParticle(Particle.SNOWFLAKE, p.getLocation(), 8);
    }

    /**
     * Spawn the visible unlock: a floating star item display at the world
     * spawn point, present for the rest of the village's life once the
     * Great Star is lit. Spawning is idempotent, so callers do not need to
     * track state.
     *
     * <p>The liveness check uses {@link org.bukkit.entity.Entity#getWorld()}
     * because this API's {@code Entity} has no {@code isRemoved()} method.
     * shortcut: world null is treated as "removed" (respawn on next call),
     * which is correct since a display without a world cannot be shown.</p>
     */
    private void spawnStarMarker() {
        if (starMarker != null && starMarker.getWorld() != null) {
            return;
        }
        World world = getServer().getWorlds().stream()
                .filter(w -> w != null)
                .findFirst()
                .orElse(null);
        if (world == null) {
            return;
        }
        starMarker = world.spawn(world.getSpawnLocation(), ItemDisplay.class);
        // NETHER_STAR is the star item in the 1.20.4 material list.
        starMarker.setItemStack(new ItemStack(Material.NETHER_STAR));
    }

    /** Remove the star marker if it is still alive. No error when absent. */
    private void removeStarMarker() {
        if (starMarker != null) {
            starMarker.remove();
            starMarker = null;
        }
    }

    private String colour(String s) {
        return "\u00A7C" + s;
    }
}

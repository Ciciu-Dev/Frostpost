package dev.ciciu.nutcracker;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The Clockwork Nutcracker: a cooperative Christmas boss encounter.
 * <p>
 * Spawns a zombie body wearing festive gear, drives it with telegraphed
 * attacks and three phases, and ends safely on victory, timeout, or abort.
 */
public class NutcrackerPlugin extends JavaPlugin {

    private NutcrackerEngine engine;
    private LivingEntity boss;
    private World bossWorld;
    private BossBar bossBar;
    private BukkitTask tickTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            engine = new NutcrackerEngine(loadConfig());
        } catch (IllegalArgumentException e) {
            // Fail fast: an unresolvable config would make the rules unsafe.
            getLogger().log(Level.SEVERE, "Nutcracker disabled: invalid config", e);
            throw e;
        }
        NutcrackerListener listener = new NutcrackerListener(this, engine);
        getServer().getPluginManager().registerEvents(listener, this);
        // Commands registered in plugin.yml are dispatched to onCommand/onTabComplete
        // by the server; nothing to set here.
    }

    @Override
    public void onDisable() {
        endEncounter(NutcrackerEngine.EndResult.ABORTED);
        getServer().getScheduler().cancelTasks(this);
        boss = null;
    }

    /** Builds the engine config from the plugin config file. */
    public NutcrackerEngine.Config loadConfig() {
        var c = getConfig();
        return new NutcrackerEngine.Config(
                c.getDouble("boss.maxHealth"),
                c.getDouble("boss.phaseUptickThreshold"),
                c.getDouble("boss.phaseOverdrivenThreshold"),
                c.getInt("boss.windupAttackInterval"),
                c.getInt("boss.uptickAttackInterval"),
                c.getInt("boss.overdrivenAttackInterval"),
                c.getDouble("boss.windupDamage"),
                c.getDouble("boss.uptickDamage"),
                c.getDouble("boss.overdrivenDamage"),
                c.getInt("boss.telegraphTicks"),
                c.getInt("encounter.maxTick"),
                c.getInt("encounter.minFighters"),
                c.getInt("encounter.maxFighters"),
                c.getDouble("boss.attackRange"));
    }

    // ---- command ----------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(colour("Usage: /nutcracker <start|abort|status>"));
            return true;
        }
        String sub = args[0].toLowerCase();
        switch (sub) {
            case "start":
                return handleStart(sender);
            case "abort":
                return handleAbort(sender);
            case "status":
                return handleStatus(sender);
            default:
                sender.sendMessage(colour("Unknown subcommand: " + sub + ". Use start, abort or status."));
                return true;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length < 1) {
            return List.of("start", "abort", "status");
        }
        return List.of();
    }

    private boolean handleStart(CommandSender sender) {
        if (!sender.hasPermission("nutcracker.start")) {
            sender.sendMessage(colour("You need nutcracker.start to start the encounter."));
            return false;
        }
        if (engine != null && engine.running()) {
            sender.sendMessage(colour("The encounter is already running."));
            return true;
        }
        World world = currentWorld(sender);
        if (world == null) {
            sender.sendMessage(colour("Start the encounter while standing in a loaded world."));
            return false;
        }
        return startEncounter(world, sender);
    }

    private boolean handleAbort(CommandSender sender) {
        if (!sender.hasPermission("nutcracker.abort")) {
            sender.sendMessage(colour("You need nutcracker.abort to abort the encounter."));
            return false;
        }
        if (engine == null || !engine.running()) {
            sender.sendMessage(colour("The encounter is not running."));
            return true;
        }
        endEncounter(NutcrackerEngine.EndResult.ABORTED);
        sender.sendMessage(colour("The Clockwork Nutcracker has been aborted."));
        return true;
    }

    private boolean handleStatus(CommandSender sender) {
        if (!sender.hasPermission("nutcracker.status")) {
            sender.sendMessage(colour("You need nutcracker.status to check the encounter."));
            return false;
        }
        if (engine == null || !engine.running()) {
            sender.sendMessage(colour("The encounter is not running."));
            return true;
        }
        sender.sendMessage(colour("Phase: " + engine.phase()));
        sender.sendMessage(colour("Boss health: " + Math.round(engine.bossHealth() * 10) / 10.0
                + " / " + engine.bossMaxHealth()));
        sender.sendMessage(colour("Fighters: " + engine.fighters().size()));
        sender.sendMessage(colour("Ticks: " + engine.ticksElapsed() + " / " + config().maxTick));
        return true;
    }

    private World currentWorld(CommandSender sender) {
        if (sender instanceof Player player) {
            return player.getWorld();
        }
        return null;
    }

    // ---- encounter lifecycle ----------------------------------------------

    private boolean startEncounter(World world, CommandSender sender) {
        List<NutcrackerEngine.Fighter> fighters = new ArrayList<>();
        for (Player p : world.getPlayers()) {
            fighters.add(toFighter(p));
        }
        if (!engine.start(fighters)) {
            if (!engine.running()) {
                sender.sendMessage(colour("Need at least " + config().minFighters
                        + " players to start (and at most " + config().maxFighters + ")."));
            } else {
                sender.sendMessage(colour("The encounter is already running."));
            }
            return false;
        }

        bossWorld = world;

        // Spawn the boss at the sender's feet (or the world spawn if not a player).
        Location spawnLoc = sender instanceof Player player
                ? player.getLocation().clone()
                : world.getSpawnLocation();
        spawnLoc.setY(spawnLoc.getY() + 1);
        boss = spawnBoss(world, spawnLoc);
        if (boss == null) {
            endEncounter(NutcrackerEngine.EndResult.ABORTED);
            sender.sendMessage(colour("Could not spawn the boss."));
            return false;
        }

        // Shared boss bar for the whole group.
        bossBar = Bukkit.createBossBar("The Clockwork Nutcracker",
                BarColor.RED, BarStyle.SEGMENTED_10);
        for (Player p : world.getPlayers()) {
            bossBar.addPlayer(p);
        }

        tickTask = getServer().getScheduler().runTaskTimer(this, this::tick, 0L, 1L);
        announceStart(sender);
        return true;
    }

    private Zombie spawnBoss(World world, Location location) {
        try {
            Zombie zombie = world.spawn(location, Zombie.class,
                    CreatureSpawnEvent.SpawnReason.COMMAND, false, null);
            // Cosmetic festive gear.
            EntityEquipment eq = zombie.getEquipment();
            if (eq != null) {
                eq.setItem(EquipmentSlot.HEAD, new ItemStack(Material.GOLDEN_HELMET), true);
                eq.setItem(EquipmentSlot.CHEST, new ItemStack(Material.GOLDEN_CHESTPLATE), true);
                eq.setItem(EquipmentSlot.LEGS, new ItemStack(Material.GOLDEN_LEGGINGS), true);
                eq.setItem(EquipmentSlot.FEET, new ItemStack(Material.GOLDEN_BOOTS), true);
                eq.setItem(EquipmentSlot.HAND, new ItemStack(Material.STONE_SWORD), true);
            }
            // Name shown above the boss (the boss bar carries the health).
            zombie.setCustomName("The Clockwork Nutcracker");
            zombie.setCustomNameVisible(true);
            // Boost health and make it not despawn.
            zombie.setRemoveWhenFarAway(false);
            double maxHealth = config().bossMaxHealth;
            // setMaxHealth is deprecated; the attribute is the supported way.
            AttributeInstance maxHealthAttribute = zombie.getAttribute(Attribute.GENERIC_MAX_HEALTH);
            if (maxHealthAttribute != null) {
                maxHealthAttribute.setBaseValue(maxHealth);
            }
            zombie.setHealth(maxHealth);
            // No AI: the engine drives the boss.
            zombie.setAI(false);
            zombie.setAware(false);
            return zombie;
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Failed to spawn the Clockwork Nutcracker", e);
            return null;
        }
    }

    private void tick() {
        if (engine == null || !engine.running()) {
            return;
        }
        NutcrackerEngine.State state = engine.tick();
        if (state == null) {
            return;
        }

        // Phase change: announce to the group (title + sound).
        if (state.phaseChanged()) {
            announcePhaseChange(state.phase(), engine.currentDamage());
        }

        // Telegraph: the boss is winding up for its next attack. Show a brief
        // particle cue at the boss so the attack is readable with or without
        // particles. The engine reports telegraphStarted once per wind-up.
        if (boss != null && boss.isValid() && state.telegraphStarted()) {
            bossWorld.spawnParticle(Particle.SPELL, boss.getLocation(), 12);
        }

        // Sync the boss entity's health to the engine's health so the entity
        // actually dies (with a death event) when the engine declares it dead.
        // Only apply the damage delta so the entity's own damage events stay intact.
        if (boss != null && boss.isValid() && state.bossHealth() < boss.getHealth()) {
            boss.damage(boss.getHealth() - state.bossHealth());
        }

        // Shared boss bar: keep the progress in sync with the engine's health.
        if (bossBar != null) {
            bossBar.setProgress(state.healthFraction());
        }

        // Attack: the engine decided the boss swings; deal the phase damage
        // to every living fighter in range.
        if (state.attackHappened() && boss != null && boss.isValid()) {
            boss.swingMainHand();
            double range = config().attackRange;
            Location bossLoc = boss.getLocation();
            double dmg = engine.currentDamage();
            DamageSource source = DamageSource.builder(DamageType.MOB_ATTACK)
                    .withCausingEntity(boss)
                    .build();
            for (NutcrackerEngine.Fighter f : engine.fighters()) {
                double d = f.distanceTo(bossLoc.getX(), bossLoc.getY(), bossLoc.getZ());
                if (d <= range) {
                    Player target = findPlayerByUuid(f.getUuid());
                    if (target != null && !target.isDead()) {
                        target.damage(dmg, source);
                    }
                }
            }
        }

        // Check for end conditions.
        if (state.bossDead()) {
            endEncounter(NutcrackerEngine.EndResult.VICTORY);
        } else if (!engine.running()) {
            endEncounter(NutcrackerEngine.EndResult.TIMEOUT);
        }
    }

    private Player findPlayerByUuid(UUID uuid) {
        for (Player p : getServer().getOnlinePlayers()) {
            if (p.getUniqueId().equals(uuid)) {
                return p;
            }
        }
        return null;
    }

    /** Ends the encounter and cleans up. Called by the listener and admin. */
    public void endEncounter(NutcrackerEngine.EndResult result) {
        if (engine == null || !engine.running()) {
            return;
        }
        engine.abort();
        if (boss != null && boss.isValid()) {
            boss.remove();
        }
        boss = null;
        bossWorld = null;
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar.setVisible(false);
            bossBar = null;
        }
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        switch (result) {
            case VICTORY:
                announceVictory();
                break;
            case TIMEOUT:
                announceTimeout();
                break;
            case ABORTED:
                announceAbort();
                break;
            default:
                break;
        }
    }

    private void announcePhaseChange(NutcrackerEngine.Phase phase, double damage) {
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendTitle("Phase: " + phase.name(),
                    String.format("%.1f damage per hit", damage), 1, 60, 1);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1.0f, 1.0f);
        }
    }

    // ---- helpers (package-private: only the listener in this package uses
    //    them, so the mutable Bukkit state stays private to the plugin) ----

    NutcrackerEngine getEngine() {
        return engine;
    }

    LivingEntity getBossEntity() {
        return boss;
    }

    World getBossWorld() {
        return bossWorld;
    }

    NutcrackerEngine.Config config() {
        return engine != null ? engine.getConfig() : null;
    }

    NutcrackerEngine.Fighter toFighter(Player player) {
        return new NutcrackerEngine.Fighter() {
            @Override
            public UUID getUuid() {
                return player.getUniqueId();
            }

            @Override
            public String getName() {
                return player.getName();
            }

            @Override
            public double distanceTo(double x, double y, double z) {
                Location loc = player.getLocation();
                double dx = loc.getX() - x;
                double dy = loc.getY() - y;
                double dz = loc.getZ() - z;
                return Math.sqrt(dx * dx + dy * dy + dz * dz);
            }
        };
    }

    /** Called by the listener when a player joins the encounter. */
    public void bossJoin(Player player) {
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.5f, 1.0f);
    }

    /** Called by the listener when a player leaves the encounter. */
    public void bossLeave(Player player) {
        // The engine tracks the fighter list; nothing else to do here.
    }

    /** Shows the shared boss bar to a player who joins the encounter. */
    public void addBossBarViewer(Player player) {
        if (bossBar != null) {
            bossBar.addPlayer(player);
        }
    }

    /** Hides the shared boss bar from a player who leaves the encounter. */
    public void removeBossBarViewer(Player player) {
        if (bossBar != null) {
            bossBar.removePlayer(player);
        }
    }

    private void announceStart(CommandSender sender) {
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendMessage(colour("The Clockwork Nutcracker has been summoned!"));
        }
    }

    private void announceVictory() {
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendMessage(colour("The Clockwork Nutcracker has been defeated! Merry Christmas!"));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 1.0f, 1.0f);
        }
    }

    private void announceTimeout() {
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendMessage(colour("The encounter timed out. The nutcracker powers down."));
        }
    }

    private void announceAbort() {
        for (Player p : getServer().getOnlinePlayers()) {
            p.sendMessage(colour("The encounter was aborted."));
        }
    }

    private String colour(String s) {
        return "\u00A7C" + s;
    }
}

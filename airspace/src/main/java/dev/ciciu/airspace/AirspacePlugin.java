package dev.ciciu.airspace;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Airspace: the North Pole Airspace, a timed sleigh courier course.
 *
 * <p>The engine ({@link AirspaceEngine}) holds all the game rules — the ordered
 * rings, deliveries, run timing, and personal bests. This class only translates
 * between the server and that model, keeping Bukkit work on the main thread:
 * the tick task, commands, join/quit, persistence, flight-state management,
 * and presentation (messages, particles, sounds, route preview).</p>
 *
 * <p>Flight is restricted to the opted-in course: when a player starts a run we
 * capture their original flight settings and restore them on every exit — quit,
 * world change, command, or plugin disable — so the player is never left
 * flying and the world is never permanently altered.</p>
 */
public class AirspacePlugin extends JavaPlugin {

    private AirspaceEngine engine;
    private AirspacePersistence persistence;
    private BukkitTask tickTask;

    /**
     * The flight settings captured before a player opts into the course, so we
     * can restore them on every exit. Gravity is intentionally not captured:
     * the course relies on normal gravity for gentle flight, so a player's
     * existing gravity setting is preserved as-is.
     */
    private static final class FlightState {
        final boolean allowFlight;
        final float flySpeed;
        final float walkSpeed;

        FlightState(boolean allowFlight, float flySpeed, float walkSpeed) {
            this.allowFlight = allowFlight;
            this.flySpeed = flySpeed;
            this.walkSpeed = walkSpeed;
        }
    }

    /** Players currently in a run, mapped to their captured original flight state. */
    private final java.util.Map<UUID, FlightState> activePlayers = new java.util.HashMap<>();

    // ---- accessors for the listener ---------------------------------------------------

    public AirspaceEngine engine() {
        return engine;
    }

    public boolean isActive(UUID uuid) {
        return engine != null && activePlayers.containsKey(uuid);
    }

    /** The server tick count, from the first loaded world (0 when none). */
    public long currentTick() {
        return currentTick(null);
    }

    /**
     * The server tick count. Prefers the world the player is in (so the time
     * matches the world the course runs in); falls back to the first loaded
     * world. Returns 0 when no world is loaded.
     */
    public long currentTick(Player player) {
        World world = player != null ? player.getWorld() : null;
        if (world == null) {
            world = getServer().getWorlds().stream()
                    .filter(w -> w != null)
                    .findFirst()
                    .orElse(null);
        }
        if (world == null) {
            return 0L;
        }
        return world.getFullTime();
    }

    /**
     * Called when a player exits the course (quit, world change): restore the
     * player's flight state, drop them from the active set, and close their
     * in-flight run in the engine (preserving their personal best). The run is
     * not scored as a finish, so no new best is recorded for an abandoned run.
     */
    public void onQuit(UUID uuid, Player player) {
        restoreFlight(player);
        if (engine != null) {
            engine.clearRun(uuid);
        }
    }

    /** Called when a player completes the final ring. */
    public void onFinish(Player p, long nowTicks) {
        finishRun(p, nowTicks);
    }

    /** The name and coordinates of the player's next ring, for display. */
    public String describeNextRing(Player p) {
        AirspaceEngine.Ring next = engine.nextRing(p.getUniqueId());
        if (next == null) {
            return "— (none)";
        }
        return next.name() + " (" + formatCoord(next.x()) + ", " + formatCoord(next.y()) + ", " + formatCoord(next.z()) + ")";
    }

    /** Colour a message with the course accent. */
    public String colour(String s) {
        return "\u00A7C" + s;
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        validateConfig();

        File dir = getDataFolder();
        persistence = new AirspacePersistence(dir);

        AirspaceEngine.Config config = loadConfig();
        Map<String, Object> saved = persistence.load();
        engine = AirspaceEngine.fromMap(config, saved);

        getServer().getPluginManager().registerEvents(new AirspaceListener(this), this);

        // The tick task drives the course on the main thread, once per server
        // tick. It checks the run-time cap and clears stale per-player state.
        tickTask = getServer().getScheduler().runTaskTimer(this, this::tick, 0L, 1L);

        getLogger().info("Airspace enabled. Course has " + engine.rings().size() + " ring(s).");
    }

    @Override
    public void onDisable() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        // Restore every player's original flight state, then drop the plugin's
        // in-memory tracking. No world blocks are touched.
        for (Player p : getServer().getOnlinePlayers()) {
            restoreFlight(p);
        }
        activePlayers.clear();
        if (engine != null && persistence != null) {
            persistence.save(engine);
        }
        engine = null;
    }

    /** Build the engine config from the plugin config file, reading the ring list. */
    public AirspaceEngine.Config loadConfig() {
        var c = getConfig();
        List<AirspaceEngine.Ring> rings = new java.util.ArrayList<>();
        var ringList = c.getConfigurationSection("course.rings");
        if (ringList != null) {
            for (String key : ringList.getKeys(false)) {
                var r = ringList.getConfigurationSection(key);
                if (r == null) {
                    continue;
                }
                String name = r.getString("name", key);
                double x = r.getDouble("x", 0);
                double y = r.getDouble("y", 0);
                double z = r.getDouble("z", 0);
                rings.add(new AirspaceEngine.Ring(name, x, y, z));
            }
        }
        return new AirspaceEngine.Config(
                rings,
                c.getDouble("course.ringRadius", 5.0),
                (float) c.getDouble("course.flySpeed", 1.0),
                (float) c.getDouble("course.walkSpeed", 1.0),
                c.getLong("course.maxRunTicks", 300L));
    }

    /**
     * Validate the config before anything is registered. Invalid values are
     * clamped to safe defaults and logged, so a bad config.yml can never
     * produce a broken course.
     */
    private void validateConfig() {
        var cfg = getConfig();
        var log = getLogger();
        var course = cfg.getConfigurationSection("course");
        if (course == null) {
            log.warning("Missing 'course' section in config.yml; using safe defaults.");
            return;
        }
        var rings = course.getConfigurationSection("rings");
        if (rings == null || rings.getKeys(false).isEmpty()) {
            log.warning("No rings defined under 'course.rings'; the course will have no stops. "
                    + "Players can opt in but will never be able to finish.");
            return;
        }
        if (cfg.getDouble("course.ringRadius", 0) < 1) {
            log.warning("course.ringRadius must be >= 1; using default of 5.0.");
            cfg.set("course.ringRadius", 5.0);
        }
        // flySpeed/walkSpeed are speed multipliers: Player#setFlySpeed/
        // setWalkSpeed only accept -1 to 1, so anything outside is clamped.
        if (cfg.getDouble("course.flySpeed", 0) < 0.1) {
            log.warning("course.flySpeed must be >= 0.1 (speed multiplier, -1 to 1); using default of 1.0.");
            cfg.set("course.flySpeed", 1.0);
        }
        if (cfg.getDouble("course.flySpeed", 0) > 1.0) {
            log.warning("course.flySpeed must be <= 1.0 (speed multiplier, -1 to 1); clamping to 1.0.");
            cfg.set("course.flySpeed", 1.0);
        }
        if (cfg.getDouble("course.walkSpeed", 0) < 0.1) {
            log.warning("course.walkSpeed must be >= 0.1 (speed multiplier, -1 to 1); using default of 1.0.");
            cfg.set("course.walkSpeed", 1.0);
        }
        if (cfg.getDouble("course.walkSpeed", 0) > 1.0) {
            log.warning("course.walkSpeed must be <= 1.0 (speed multiplier, -1 to 1); clamping to 1.0.");
            cfg.set("course.walkSpeed", 1.0);
        }
        if (cfg.getLong("course.maxRunTicks", 0) < 60) {
            log.warning("course.maxRunTicks must be >= 60; using default of 300.");
            cfg.set("course.maxRunTicks", 300L);
        }
    }

    // ---- command -------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("airspace.use")) {
            sender.sendMessage(colour("You need permission: airspace.use"));
            return true;
        }
        if (args.length == 0) {
            showStatus(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        switch (sub) {
            case "start":
                handleStart(sender);
                break;
            case "end":
                handleEnd(sender);
                break;
            case "preview":
                handlePreview(sender);
                break;
            case "help":
                showHelp(sender);
                break;
            default:
                sender.sendMessage(colour("Unknown subcommand: " + sub + ". Try /airspace start or /airspace help."));
                return true;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("airspace.use")) {
            return List.of();
        }
        if (args.length < 1) {
            return List.of("start", "end", "preview", "help");
        }
        return List.of();
    }

    private void handleStart(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(colour("This command is for players."));
            return;
        }
        if (engine == null) {
            sender.sendMessage(colour("The course is not running."));
            return;
        }
        if (engine.rings().isEmpty()) {
            sender.sendMessage(colour("No course is configured yet. Ask a staff member to define the rings."));
            return;
        }
        // The player must be opted in and not already in a run.
        if (activePlayers.containsKey(p.getUniqueId())) {
            sender.sendMessage(colour("You are already on the course."));
            return;
        }
        engine.register(p.getUniqueId(), p.getName());
        AirspaceEngine.Run run = engine.startRun(p.getUniqueId(), currentTick(p));
        if (run == null) {
            sender.sendMessage(colour("Could not start a run."));
            return;
        }
        // Capture the original flight state, then enter gentle flight.
        enterFlight(p);
        sender.sendMessage(colour("Takeoff! Deliver " + engine.rings().size() + " rings in order."));
        sender.sendMessage(colour("Next ring: " + describeNextRing(p)));
        // A short snowflakes cue at the player.
        p.spawnParticle(Particle.SNOWFLAKE, p.getLocation(), 16);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 1.0f, 1.0f);
        showRoutePreview(p);
    }

    private void handleEnd(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(colour("This command is for players."));
            return;
        }
        if (engine == null || !activePlayers.containsKey(p.getUniqueId())) {
            sender.sendMessage(colour("You are not on the course."));
            return;
        }
        // An early end is an aborted run: close it, restore flight, but do not
        // record a personal best (only completed runs do).
        abortRun(p, currentTick(p));
    }

    private void handlePreview(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(colour("This command is for players."));
            return;
        }
        showRoutePreview(p);
    }

    private void showStatus(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(colour("This command is for players."));
            return;
        }
        if (engine == null) {
            sender.sendMessage(colour("The course is not running."));
            return;
        }
        registerPlayer(p);
        UUID uuid = p.getUniqueId();
        if (!activePlayers.containsKey(uuid)) {
            // Not in a run: show the course overview and their best.
            StringBuilder sb = new StringBuilder();
            sb.append("North Pole Airspace\n");
            sb.append("  Rings on course: ").append(engine.rings().size()).append('\n');
            sb.append("  Your personal best: ").append(formatBest(engine.bestMs(uuid))).append('\n');
            sender.sendMessage(sb.toString());
            return;
        }
        // In a run: show progress.
        StringBuilder sb = new StringBuilder();
        sb.append("On the course: ").append(engine.ringsRemaining(uuid)).append(" ring(s) left\n");
        sb.append("Next ring: ").append(describeNextRing(p)).append('\n');
        sb.append("Personal best: ").append(formatBest(engine.bestMs(uuid))).append('\n');
        sender.sendMessage(sb.toString());
    }

    private void showHelp(CommandSender sender) {
        sender.sendMessage(colour("Airspace commands:"));
        sender.sendMessage(colour("  /airspace        Show your course status"));
        sender.sendMessage(colour("  /airspace start  Opt in and begin a run (gentle flight)"));
        sender.sendMessage(colour("  /airspace end    Quit the run early (flight restored)"));
        sender.sendMessage(colour("  /airspace preview  Show the route preview again"));
        sender.sendMessage(colour("  /airspace help   This help"));
    }

    // ---- tick ----------------------------------------------------------------------

    private void tick() {
        if (engine == null) {
            return;
        }
        long nowTicks = currentTick();
        // Check the run-time cap: any run that exceeded maxRunTicks is force-finished,
        // and its player's flight is restored.
        List<UUID> timedOut = engine.tick(nowTicks);
        for (UUID uuid : timedOut) {
            Player p = getServer().getPlayer(uuid);
            if (p != null) {
                restoreFlight(p);
                p.sendMessage(colour("Your run timed out. Flight restored."));
            } else {
                // The engine already force-finished the run; drop the stale
                // flight capture so the player can opt in again after rejoining.
                activePlayers.remove(uuid);
            }
        }
    }

    // ---- flight state management ------------------------------------------------------

    /**
     * Enter gentle flight for the player: capture their original flight settings,
     * then allow flight with the course's limited fly speed and walk speed.
     */
    private void enterFlight(Player p) {
        FlightState original = new FlightState(
                p.getAllowFlight(),
                p.getFlySpeed(),
                p.getWalkSpeed());
        activePlayers.put(p.getUniqueId(), original);
        p.setAllowFlight(true);
        p.setFlySpeed(engine.config().flySpeed);
        p.setWalkSpeed(engine.config().walkSpeed);
    }

    /**
     * Restore the player's original flight state and drop them from the active set.
     * Called on every exit path: command end, quit, world change, timeout, disable.
     */
    private void restoreFlight(Player p) {
        UUID uuid = p.getUniqueId();
        FlightState original = activePlayers.remove(uuid);
        if (original == null) {
            // Not tracked; but if they are currently flying, we should not
            // touch it (it may be a legitimate player setting).
            return;
        }
        p.setAllowFlight(original.allowFlight);
        p.setFlySpeed(original.flySpeed);
        p.setWalkSpeed(original.walkSpeed);
    }

    private void finishRun(Player p, long nowTicks) {
        UUID uuid = p.getUniqueId();
        long best = 0;
        if (engine != null) {
            // engine.finishRun returns false when the run already finished and
            // recorded the best (e.g. the final ring delivery did it), so the
            // "new best" announcement falls back to the engine's flag, which is
            // reset by any later non-record run.
            boolean newBest = engine.finishRun(uuid, nowTicks) || engine.lastRunSetBest(uuid);
            best = engine.bestMs(uuid);
            if (newBest) {
                p.sendMessage(colour("New personal best! " + formatBest(best)));
            }
        }
        restoreFlight(p);
        p.spawnParticle(Particle.SNOWFLAKE, p.getLocation(), 16);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 1.0f, 1.0f);
        p.sendMessage(colour("Run complete. Best: " + formatBest(best)));
    }

    /**
     * Close an early-ended run without recording a personal best, restore
     * flight, and confirm the delivery to the player.
     */
    private void abortRun(Player p, long nowTicks) {
        UUID uuid = p.getUniqueId();
        if (engine != null) {
            // Close the in-flight run (best preserved); no best is recorded
            // for an aborted run.
            engine.clearRun(uuid);
        }
        restoreFlight(p);
        p.sendMessage(colour("Run ended early. Best: " + formatBest(
                engine != null ? engine.bestMs(uuid) : 0L)));
    }

    // ---- route preview ------------------------------------------------------------------

    /**
     * Show the route preview to the player: a line of snowflake particles along
     * the ring positions, plus a title telling them the number of rings.
     * This is presentation only — it never affects timing.
     */
    private void showRoutePreview(Player p) {
        if (engine == null || engine.rings().isEmpty()) {
            return;
        }
        World world = p.getWorld();
        if (world == null) {
            return;
        }
        for (AirspaceEngine.Ring ring : engine.rings()) {
            Location ringLoc = new Location(world, ring.x(), ring.y(), ring.z());
            world.spawnParticle(Particle.SNOWFLAKE, ringLoc, 4);
        }
        p.sendTitle("North Pole Airspace", "Follow the snowflakes to " + engine.rings().size() + " rings", 1, 120, 5);
    }

    // ---- helpers ------------------------------------------------------------------------

    private void registerPlayer(Player p) {
        engine.register(p.getUniqueId(), p.getName());
    }

    private String formatBest(long ms) {
        if (ms <= 0) {
            return "—";
        }
        return String.format("%.1f", ms / 1000.0) + "s";
    }

    private String formatCoord(double v) {
        return String.format("%.1f", v);
    }
}

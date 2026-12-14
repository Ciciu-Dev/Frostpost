package dev.ciciu.aurora;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Particle;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Aurora: a small Christmas cinematic engine.
 *
 * Plays a configurable, ordered list of snow / sound / title / dialogue cues
 * ("timelines") for named viewers. The bundled "lost-star" scene tells the
 * story of a star that fell from the sky and asks viewers to help it find its
 * way home.
 */
public final class AuroraPlugin extends JavaPlugin implements Listener {

    private AuroraEngine engine;
    private final Map<String, Timeline> scenes = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadConfig();
        engine = new AuroraEngine(getLogger(), new BukkitSchedulerAdapter(this), new BuiltinRunner(getLogger()));
        // Commands registered in plugin.yml are dispatched to onCommand/
        // onTabComplete by the server; there is nothing to set here.
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Aurora enabled. Scenes: " + scenes.keySet());
    }

    @Override
    public void onDisable() {
        engine.stopAll();
    }

    private void loadConfig() {
        scenes.clear();
        ConfigurationSection scenesSection = getConfig().getConfigurationSection("scenes");
        if (scenesSection == null) {
            return;
        }
        for (String key : scenesSection.getKeys(false)) {
            List<?> rawCues = getConfig().getList("scenes." + key);
            if (rawCues == null) {
                continue;
            }
            try {
                Timeline timeline = TimelineParser.parse(rawCues);
                scenes.put(key, timeline);
            } catch (IllegalArgumentException e) {
                getLogger().warning("Skipping invalid scene '" + key + "': " + e.getMessage());
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("aurora.command")) {
            sender.sendMessage("You do not have permission to use Aurora.");
            return true;
        }
        if (args.length < 1) {
            sender.sendMessage("Usage: /aurora <play|stop|list> [scene]");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "play":
                return handlePlay(sender, args);
            case "stop":
                handleStop(sender);
                return true;
            case "list":
                handleList(sender);
                return true;
            default:
                sender.sendMessage("Unknown command: " + args[0] + ". Try: play, stop, list.");
                return true;
        }
    }

    private boolean handlePlay(CommandSender sender, String[] args) {
        String sceneName;
        if (args.length >= 2) {
            sceneName = args[1];
        } else {
            sceneName = "lost-star";
        }
        Timeline timeline = scenes.get(sceneName);
        if (timeline == null) {
            sender.sendMessage("Unknown scene: " + sceneName + ". See /aurora list.");
            return true;
        }
        if (sender instanceof Player player) {
            engine.start(new PlayerViewAdapter(player), timeline);
            sender.sendMessage("Aurora: playing '" + sceneName + "'.");
        } else {
            // Console: play for every connected player (a common use for testing).
            for (Player p : getServer().getOnlinePlayers()) {
                engine.start(new PlayerViewAdapter(p), timeline);
            }
            sender.sendMessage("Aurora: playing '" + sceneName + "' for " + getServer().getOnlinePlayers().size() + " player(s).");
        }
        return true;
    }

    private void handleStop(CommandSender sender) {
        // A player stops only their own scene; the console has no self, so it
        // stops every in-flight scene (the same convention as /aurora play).
        if (sender instanceof Player player) {
            engine.stop(player.getUniqueId());
        } else {
            engine.stopAll();
        }
        sender.sendMessage("Aurora: stopped.");
    }

    private void handleList(CommandSender sender) {
        if (scenes.isEmpty()) {
            sender.sendMessage("Aurora: no scenes configured.");
            return;
        }
        List<String> lines = new ArrayList<>();
        lines.add("Aurora scenes:");
        scenes.forEach((name, tl) -> lines.add("  - " + name + " (" + tl.size() + " cues, " + tl.lastTick() + " ticks)"));
        for (String line : lines) {
            sender.sendMessage(line);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        // Tab completion reveals scene names, so it needs the same permission as execution.
        if (!sender.hasPermission("aurora.command")) {
            return List.of();
        }
        if (args.length < 1) {
            return List.of("play", "stop", "list");
        }
        if (args.length == 2 && args[1].equalsIgnoreCase("play")) {
            List<String> out = new ArrayList<>();
            scenes.keySet().forEach(k -> out.add(k));
            return out;
        }
        return List.of();
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        engine.onPlayerQuit(event.getPlayer().getUniqueId());
    }

    /** Adapts a live {@link Player} to the minimal {@link PlayerView} the engine uses. */
    public static final class PlayerViewAdapter implements PlayerView {

        private final Player player;

        PlayerViewAdapter(Player player) {
            this.player = player;
        }

        @Override
        public UUID getUniqueId() {
            return player.getUniqueId();
        }

        @Override
        public String getName() {
            return player.getName();
        }
    }

    /**
     * The in-game cue runner. All methods run on the main thread (the engine
     * only calls them from the scheduler).
     */
    public static final class BuiltinRunner implements AuroraEngine.CueRunner {

        private final Logger logger;

        BuiltinRunner(Logger logger) {
            this.logger = logger;
        }

        @Override
        public void snow(PlayerView player, double x, double y, double z, int count) {
            if (!(player instanceof Player p)) {
                return;
            }
            Location location = new Location(p.getWorld(), x, y, z);
            p.spawnParticle(Particle.SNOWFLAKE, location, count);
        }

        @Override
        public void sound(PlayerView player, String name, float volume) {
            if (!(player instanceof Player p)) {
                return;
            }
            // Config uses dotted names ("block.note_block.harp"); the enum uses
            // underscores ("BLOCK_NOTE_BLOCK_HARP").
            String enumName = name.replace('.', '_').toUpperCase(Locale.ROOT);
            Sound sound;
            try {
                sound = Sound.valueOf(enumName);
            } catch (IllegalArgumentException e) {
                // Unknown sound name: skip the cue, don't kill the rest of the scene.
                logger.warning("Unknown sound name: " + name);
                return;
            }
            p.playSound(p.getLocation(), sound, SoundCategory.MUSIC, volume, 1.0f);
        }

        @Override
        public void title(PlayerView player, String text) {
            if (player instanceof Player p) {
                p.sendTitle(text, "", 5, 60, 10);
            }
        }

        @Override
        public void dialogue(PlayerView player, String text) {
            if (player instanceof Player p) {
                p.sendMessage("Star: " + text);
            }
        }

        @Override
        public void onEnd(PlayerView player) {
            if (player instanceof Player p) {
                p.resetTitle();
            }
        }

        @Override
        public void clear() {
            // The built-in runner fires effects but does not accumulate them;
            // there is nothing to reset on replay.
        }
    }
}

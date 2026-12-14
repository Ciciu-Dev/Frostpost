package dev.ciciu.workshop;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.configuration.Configuration;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.Particle;

/**
 * Santa's Workshop Tycoon: a small Christmas economy plugin.
 *
 * <p>Players gather wood and candy, place toy orders and wait for production
 * to finish (timed in ticks). Finished orders pay out coins. All rules live
 * in {@link PlayerWorkshop}; this class only translates between the server
 * and that model, keeping Bukkit work on the main thread.</p>
 */
public class WorkshopPlugin extends JavaPlugin {

    private WorkshopPersistence persistence;
    private final Map<UUID, PlayerWorkshop> players = new HashMap<>();

    @Override
    public void onEnable() {
        validateConfig();
        File dir = new File(getDataFolder(), "players");
        persistence = new WorkshopPersistence(dir);
        getServer().getPluginManager().registerEvents(new WorkshopListener(this), this);
    }

    /**
     * Validate the config values before anything is registered. Invalid
     * values are clamped to safe defaults and logged, so a bad config.yml
     * can never produce negative resources or an unbounded order limit.
     */
    private void validateConfig() {
        Configuration cfg = getConfig();
        Logger log = getLogger();
        if (cfg.getInt("startingCoins") < 0 || cfg.getInt("startingWood") < 0
            || cfg.getInt("startingCandy") < 0) {
            log.warning("Starting resources must be non-negative; using defaults.");
            cfg.set("startingCoins", 10);
            cfg.set("startingWood", 10);
            cfg.set("startingCandy", 10);
        }
        if (cfg.getInt("orderLimit") < 1) {
            log.warning("orderLimit must be >= 1; using default of 3.");
            cfg.set("orderLimit", 3);
        }
        if (cfg.getInt("upgradeCostMultiplier") < 1) {
            log.warning("upgradeCostMultiplier must be >= 1; using default of 10.");
            cfg.set("upgradeCostMultiplier", 10);
        }
    }

    @Override
    public void onDisable() {
        if (persistence != null) {
            for (Map.Entry<UUID, PlayerWorkshop> e : players.entrySet()) {
                if (!persistence.save(e.getKey(), e.getValue())) {
                    getLogger().warning("Failed to save player " + e.getKey() + " on disable.");
                }
            }
        }
        players.clear();
    }

    public WorkshopPersistence persistence() {
        if (persistence == null) {
            throw new IllegalStateException("Workshop plugin is not enabled");
        }
        return persistence;
    }

    public void forget(UUID uuid) {
        players.remove(uuid);
    }

    /**
     * Get (or lazily load) the workshop state for a player.
     */
    public PlayerWorkshop player(UUID uuid) {
        PlayerWorkshop w = players.get(uuid);
        if (w == null) {
            Map<String, Object> map = persistence.load(uuid);
            if (map != null) {
                w = PlayerWorkshop.fromMap(uuid, map, getConfig().getInt("startingCoins"));
            } else {
                w = new PlayerWorkshop(uuid,
                    getConfig().getInt("startingCoins"),
                    getConfig().getInt("startingWood"),
                    getConfig().getInt("startingCandy"));
            }
            w.setYieldBaseline(currentTick()); // resume yield from now; no offline credit
            players.put(uuid, w);
        }
        return w;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("workshop.use")) {
            sender.sendMessage("You need permission: workshop.use");
            return true;
        }
        if (args.length == 0) {
            showStatus(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        switch (sub) {
            case "order":
                handleOrder(sender, args);
                break;
            case "claim":
                handleClaim(sender);
                break;
            case "upgrade":
                handleUpgrade(sender);
                break;
            case "help":
                showHelp(sender);
                break;
            default:
                sender.sendMessage("Unknown subcommand. Try /workshop help.");
        }
        return true;
    }

    private void showStatus(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("This command is for players.");
            return;
        }
        PlayerWorkshop w = player(p.getUniqueId());
        w.applyYield(currentTick());
        StringBuilder sb = new StringBuilder();
        sb.append("Workshop: ").append(w.coins()).append(" coins, ");
        sb.append(w.wood()).append(" wood, ").append(w.candy()).append(" candy, ");
        sb.append("elf level ").append(w.elfLevel());
        if (w.pendingOrders() > 0) {
            sb.append(", ").append(w.pendingOrders()).append(" order(s) pending: ");
            for (PlayerWorkshop.PendingOrder order : w.orders().values()) {
                sb.append(order.toy().name()).append(' ');
            }
            sb.append('.');
        }
        sender.sendMessage(sb.toString());
    }

    private void handleOrder(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("This command is for players.");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage("Usage: /workshop order <wreath|ornament|gift>");
            return;
        }
        ToyCatalog.Toy toy = ToyCatalog.byId(args[1].toLowerCase());
        if (toy == null) {
            sender.sendMessage("Unknown toy: " + args[1]);
            return;
        }
        PlayerWorkshop w = player(p.getUniqueId());
        long nowTicks = currentTick();
        w.applyYield(nowTicks);
        if (!w.placeOrder(toy, nowTicks, toy.durationTicks(), getConfig().getInt("orderLimit"))) {
            sender.sendMessage("Cannot place order for " + toy.name() +
                ". (Check resources, duplicate order, or order limit.)");
            return;
        }
        sender.sendMessage("Order placed for " + toy.name() + ".");
    }

    private void handleClaim(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("This command is for players.");
            return;
        }
        PlayerWorkshop w = player(p.getUniqueId());
        long nowTicks = currentTick();
        w.applyYield(nowTicks);
        boolean any = false;
        for (PlayerWorkshop.PendingOrder order : w.collectFinished(nowTicks)) {
            int coins = getRewardCoins(order.toy());
            w.collectGift(order.id(), coins);
            sender.sendMessage("Collected " + order.toy().name() + ": +" + coins + " coins");
            completeGiftEffect(p);
            any = true;
        }
        if (!any) {
            sender.sendMessage("No finished orders to claim.");
        }
    }

    private int getRewardCoins(ToyCatalog.Toy toy) {
        return toy.woodCost() * 2;
    }

    private void handleUpgrade(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("This command is for players.");
            return;
        }
        PlayerWorkshop w = player(p.getUniqueId());
        w.applyYield(currentTick());
        if (w.elfLevel() >= PlayerWorkshop.MAX_ELF_LEVEL) {
            sender.sendMessage("Your elves are already at max level.");
            return;
        }
        int cost = w.elfLevel() * getConfig().getInt("upgradeCostMultiplier");
        if (w.upgradeElf(cost)) {
            sender.sendMessage("Elves upgraded to level " + w.elfLevel() + ".");
        } else {
            sender.sendMessage("Not enough coins to upgrade (need " + cost + ").");
        }
    }

    /**
     * Cheap gift-completion effect: a short puff of snowflakes at the player.
     * Presentation only — never touches the game rules or timing.
     */
    private void completeGiftEffect(Player p) {
        p.spawnParticle(Particle.SNOWFLAKE, p.getLocation(), 8);
    }

    /**
     * Current game tick count, used as the game clock. The world's full time
     * advances once per server tick (50 ms); it is read on the main thread.
     * Falls back to 0 when no world is available yet, so the clock never
     * regresses into the past for an already-baselined player.
     */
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

    private void showHelp(CommandSender sender) {
        sender.sendMessage("Workshop commands:");
        sender.sendMessage("  /workshop              Show your status");
        sender.sendMessage("  /workshop order <toy>  Place a toy order (wreath|ornament|gift)");
        sender.sendMessage("  /workshop claim        Collect finished orders");
        sender.sendMessage("  /workshop upgrade      Upgrade your elves (costs coins)");
        sender.sendMessage("  /workshop help         This help");
    }
}

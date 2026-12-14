package dev.ciciu.workshop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * All gameplay state for one player.
 *
 * <p>Plain Java on purpose: this is the part the unit tests exercise without
 * a server. Bukkit objects (players, inventory, sounds) never appear here.</p>
 */
public final class PlayerWorkshop {

    /** A pending order: which toy, when it started and when it finishes. */
    public record PendingOrder(ToyCatalog.Toy toy, long startTicks, long finishTicks) {
        /** Stable id for this order, used to deduplicate gift collection. */
        public String id() {
            return toy.id() + "-" + finishTicks;
        }

        /** Whole ticks still left to produce (never negative). */
        public long ticksRemaining(long nowTicks) {
            return Math.max(0, finishTicks - nowTicks);
        }
    }

    public static final int MAX_ELF_LEVEL = 10;

    private final UUID uuid;
    private int coins;
    private int wood;
    private int candy;
    private int elfLevel;
    private long lastYieldTick;
    private final Map<String, PendingOrder> orders;
    private final Map<String, Boolean> collectedGifts;

    public PlayerWorkshop(UUID uuid, int startingCoins, int startingWood, int startingCandy) {
        this(uuid, startingCoins, startingWood, startingCandy, 1);
    }

    public PlayerWorkshop(UUID uuid, int startingCoins, int startingWood, int startingCandy, int elfLevel) {
        this.uuid = uuid;
        this.coins = startingCoins;
        this.wood = startingWood;
        this.candy = startingCandy;
        this.elfLevel = Math.max(1, Math.min(MAX_ELF_LEVEL, elfLevel));
        this.lastYieldTick = 0;
        this.orders = new HashMap<>();
        this.collectedGifts = new HashMap<>();
    }

    public UUID uuid() {
        return uuid;
    }

    public int coins() {
        return coins;
    }

    public int wood() {
        return wood;
    }

    public int candy() {
        return candy;
    }

    public int elfLevel() {
        return elfLevel;
    }

    /**
     * Upgrade the elf level, paying the coin cost. The level is capped at
     * {@link #MAX_ELF_LEVEL}. The cost grows with each level so the upgrade
     * path always has a finite endpoint.
     *
     * @return true when the upgrade succeeded
     */
    public boolean upgradeElf(int costCoins) {
        if (elfLevel >= MAX_ELF_LEVEL) {
            return false;
        }
        if (coins < costCoins) {
            return false;
        }
        coins -= costCoins;
        elfLevel++;
        return true;
    }

    /** Wood yielded per tick by the current elf level. */
    public int woodYield() {
        return 1 + (elfLevel - 1);
    }

    /** Candy yielded per tick by the current elf level. */
    public int candyYield() {
        return 1 + (elfLevel - 1);
    }

    /**
     * Apply the resource yield the elves produced since the last call.
     * Yield is computed from elapsed ticks, so it is safe to call only when
     * the player issues a command — no per-tick timer is needed. The first
     * call measures elapsed time from the moment the state was loaded.
     */
    public void applyYield(long nowTicks) {
        long delta = nowTicks - lastYieldTick;
        if (delta <= 0) {
            return;
        }
        addWood((int) (delta * woodYield()));
        addCandy((int) (delta * candyYield()));
        lastYieldTick = nowTicks;
    }

    /**
     * Establish the yield baseline at the current tick, without granting any
     * yield. Called when a player's state is first loaded so that the large
     * wall-clock tick count is not converted into a huge resource grant.
     */
    public void setYieldBaseline(long nowTicks) {
        lastYieldTick = nowTicks;
    }

    public int pendingOrders() {
        return orders.size();
    }

    /** The current pending orders (read-only copy). */
    public Map<String, PendingOrder> orders() {
        // Defensive copy: callers must not mutate the internal map.
        return new HashMap<>(orders);
    }

    /** A toy can have at most one pending order at a time. */
    public PendingOrder pendingFor(ToyCatalog.Toy toy) {
        if (toy == null) {
            return null;
        }
        return orders.get(toy.id());
    }

    /**
     * Start producing a toy. The costs are deducted only when the toy is
     * known, there is no pending order for it, the order limit is not hit,
     * and the resources are affordable.
     *
     * @return true when the order was placed
     */
    public boolean placeOrder(ToyCatalog.Toy toy, long nowTicks, int productionTicks, int orderLimit) {
        if (toy == null || productionTicks < 0) {
            return false;
        }
        if (pendingFor(toy) != null) {
            return false;
        }
        if (orders.size() >= orderLimit) {
            return false;
        }
        if (wood < toy.woodCost() || candy < toy.candyCost()) {
            return false;
        }
        wood -= toy.woodCost();
        candy -= toy.candyCost();
        orders.put(toy.id(), new PendingOrder(toy, nowTicks, nowTicks + productionTicks));
        return true;
    }

    /**
     * Advance production and collect any orders that finished on or before
     * {@code nowTicks}. Returns the orders that finished this step.
     *
     * <p>Finished orders are removed before the return value is used, so the
     * same order can never be collected twice — even if the step is called
     * again with a later clock.</p>
     */
    public List<PendingOrder> collectFinished(long nowTicks) {
        List<PendingOrder> finished = new ArrayList<>();
        orders.entrySet().removeIf(e -> {
            if (e.getValue().finishTicks() <= nowTicks) {
                finished.add(e.getValue());
                return true;
            }
            return false;
        });
        return finished;
    }

    /**
     * Credit one collected gift, deduplicated by order id. Returns the
     * coins actually earned (0 on duplicate).
     */
    public int collectGift(String orderId, int rewardCoins) {
        Boolean seen = collectedGifts.put(orderId, true);
        if (seen != null) {
            return 0;
        }
        coins = Math.max(0, coins + rewardCoins);
        return rewardCoins;
    }

    public void addCoins(int delta) {
        coins = Math.max(0, coins + delta);
    }

    public void addWood(int delta) {
        wood = Math.max(0, wood + delta);
    }

    public void addCandy(int delta) {
        candy = Math.max(0, candy + delta);
    }

    /**
     * Serialize to a plain map for YAML persistence. Every value is one of
     * the known shapes, so a corrupt file can only ever reload into a valid
     * state, never into an arbitrary object.
     */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new HashMap<>();
        map.put("coins", coins);
        map.put("wood", wood);
        map.put("candy", candy);
        map.put("elfLevel", elfLevel);
        map.put("lastYieldTick", lastYieldTick);
        Map<String, Object> orderMap = new HashMap<>();
        for (PendingOrder p : orders.values()) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("toy", p.toy().id());
            entry.put("finish", p.finishTicks());
            orderMap.put(p.toy().id(), entry);
        }
        map.put("orders", orderMap);
        map.put("collected", new ArrayList<>(collectedGifts.keySet()));
        return map;
    }

    /**
     * Rebuild from a persisted map. Unparseable entries are dropped, the rest
     * is kept. {@code startingCoins} is the balance when the file is empty or
     * corrupt.
     */
    public static PlayerWorkshop fromMap(UUID uuid, Map<String, Object> map, int startingCoins) {
        if (map == null) {
            return new PlayerWorkshop(uuid, startingCoins, 0, 0);
        }
        int coins = asInt(map.get("coins"), startingCoins);
        int wood = asInt(map.get("wood"), 0);
        int candy = asInt(map.get("candy"), 0);
        int elfLevel = asInt(map.get("elfLevel"), 1);
        long lastYieldTick = asLong(map.get("lastYieldTick"), 0);
        PlayerWorkshop w = new PlayerWorkshop(uuid, coins, wood, candy, elfLevel);
        w.setYieldBaseline(lastYieldTick);
        if (map.get("orders") instanceof Map<?, ?> rawOrders) {
            for (Map.Entry<?, ?> e : rawOrders.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> order) {
                    ToyCatalog.Toy toy = ToyCatalog.byId(asString(order.get("toy"), ""));
                    long finish = asLong(order.get("finish"), 0);
                    if (toy != null && finish > 0) {
                        w.orders.put(toy.id(), new PendingOrder(toy, 0, finish));
                    }
                }
            }
        }
        if (map.get("collected") instanceof Iterable<?> rawCollected) {
            for (Object o : rawCollected) {
                if (o instanceof String s) {
                    w.collectedGifts.put(s, true);
                }
            }
        }
        return w;
    }

    private static int asInt(Object o, int def) {
        if (o instanceof Integer i) {
            return Math.max(0, Math.min(Integer.MAX_VALUE, i));
        }
        if (o instanceof Long l) {
            if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
                return def;
            }
            return Math.max(0, l.intValue());
        }
        return def;
    }

    private static long asLong(Object o, long def) {
        if (o instanceof Long l) {
            return Math.max(0, l);
        }
        if (o instanceof Integer i) {
            return Math.max(0, i);
        }
        return def;
    }

    private static String asString(Object o, String def) {
        return o instanceof String s ? s : def;
    }
}

package dev.ciciu.workshop;

import java.util.List;

/**
 * The fixed set of toys that can be ordered in the workshop.
 *
 * <p>Plain data: costs are integer coin amounts, durations are ticks. The
 * catalog is immutable; tests and the plugin read from this singleton.</p>
 */
public final class ToyCatalog {

    public record Toy(String id, String name, int woodCost, int candyCost, int durationTicks) {}

    private static final Toy WREATH = new Toy("wreath", "Yule Wreath", 5, 3, 600);
    private static final Toy ORNAMENT = new Toy("ornament", "Candy Ornament", 10, 10, 1200);
    private static final Toy GIFT = new Toy("gift", "Snowball Gift", 15, 25, 1800);

    private static final List<Toy> TOYS = List.of(WREATH, ORNAMENT, GIFT);

    private ToyCatalog() {
    }

    /** All toys, in display order. */
    public static List<Toy> all() {
        return TOYS;
    }

    /** Look up a toy by its id; null when unknown. */
    public static Toy byId(String id) {
        if (id == null) {
            return null;
        }
        for (Toy toy : TOYS) {
            if (toy.id().equals(id)) {
                return toy;
            }
        }
        return null;
    }
}

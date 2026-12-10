package io.nw.backineurope.backend;

import java.util.List;
import java.util.Map;

/** Server-side catalogue: what exists, what it costs and who sells it. */
final class Shop {
    static final int STACK_LIMIT = 99;
    static final int INVENTORY_SLOTS = 48;
    private static final Map<String, Integer> PRICES = Map.of("milk", 1, "not_milk", 1);
    private static final Map<String, List<String>> STOCK = Map.of("milkmaid", List.of("milk"));

    private Shop() {}

    static List<String> items() { return PRICES.keySet().stream().sorted().toList(); }
    static boolean known(String item) { return PRICES.containsKey(item); }
    static int price(String item) { return PRICES.get(item); }
    static List<String> stock(String character) { return STOCK.getOrDefault(character, List.of()); }
}

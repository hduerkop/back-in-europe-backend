package io.nw.backineurope.backend;

import java.util.List;
import java.util.Map;

record ChatRequest(String character, String language, String message, List<Turn> history, Shopper shopper) {
    ChatRequest(String character, String language, String message, List<Turn> history) {
        this(character, language, message, history, null);
    }

    record Turn(String role, String content) {}

    /** What the player can currently pay and carry: coins, and how many more of each item fit. */
    record Shopper(Long coins, Map<String, Integer> room, Map<String, Integer> owned, Map<String, Integer> resale) {
        Shopper(Long coins, Map<String, Integer> room) { this(coins, room, Map.of(), Map.of()); }
        Shopper(Long coins, Map<String, Integer> room, Map<String, Integer> owned) { this(coins, room, owned, Map.of()); }
    }
}

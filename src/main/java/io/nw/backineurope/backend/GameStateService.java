package io.nw.backineurope.backend;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Stores one validated save game per anonymous player id. */
@Service
class GameStateService {
    static final int MAX_SAVES = 1000;
    private static final double WORLD_LIMIT = 100;
    private static final int MAX_ENTITIES = 16;
    private static final Pattern ENTITY_ID = Pattern.compile("[A-Za-z0-9_]{1,24}");

    static final class Invalid extends RuntimeException {
        Invalid() { super("Invalid game state"); }
    }

    private final Path dir;
    private final ObjectMapper json;

    GameStateService(@Value("${game.save.dir}") String dir, ObjectMapper json) {
        this.dir = Path.of(dir).toAbsolutePath().normalize();
        this.json = json;
    }

    /** Returns the canonical player id, or null when it is not a UUID. */
    static String playerId(String raw) {
        try {
            String id = UUID.fromString(raw).toString();
            return id.equalsIgnoreCase(raw) ? id : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    synchronized Optional<String> load(String id) throws IOException {
        Path file = dir.resolve(id + ".json");
        return Files.isRegularFile(file) ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : Optional.empty();
    }

    /** @return false when the save quota is exhausted */
    synchronized boolean save(String id, JsonNode state) throws IOException {
        String clean = json.writeValueAsString(validate(state));
        Files.createDirectories(dir);
        Path file = dir.resolve(id + ".json");
        if (!Files.exists(file)) {
            try (Stream<Path> files = Files.list(dir)) {
                if (files.count() >= MAX_SAVES) return false;
            }
        }
        Path tmp = dir.resolve(id + ".tmp");
        Files.writeString(tmp, clean, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return true;
    }

    private static boolean number(JsonNode node) { return node != null && node.isNumber() && Double.isFinite(node.asDouble()); }

    private static double coordinate(JsonNode node) {
        if (!number(node) || Math.abs(node.asDouble()) > WORLD_LIMIT) throw new Invalid();
        return node.asDouble();
    }

    private static boolean flag(JsonNode node) {
        if (node == null || !node.isBoolean()) throw new Invalid();
        return node.asBoolean();
    }

    private static List<Map<String, Object>> animals(JsonNode node) {
        if (node == null || !node.isArray() || node.size() > MAX_ENTITIES) throw new Invalid();
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode entry : node) {
            if (!entry.isObject() || !entry.path("id").isString()
                    || !ENTITY_ID.matcher(entry.path("id").asString()).matches()
                    || !ids.add(entry.path("id").asString())) throw new Invalid();
            Map<String, Object> animal = new LinkedHashMap<>();
            animal.put("id", entry.path("id").asString());
            animal.put("x", coordinate(entry.get("x")));
            animal.put("z", coordinate(entry.get("z")));
            out.add(animal);
        }
        return out;
    }

    Map<String, Object> validate(JsonNode state) {
        if (state == null || !state.isObject()) throw new Invalid();
        Map<String, Object> out = new LinkedHashMap<>();
        JsonNode coins = state.get("coins");
        if (coins == null || !coins.isIntegralNumber() || coins.asLong() < 0 || coins.asLong() > 1_000_000_000_000L)
            throw new Invalid();
        out.put("coins", coins.asLong());
        JsonNode player = state.get("player");
        if (player == null || !player.isObject()) throw new Invalid();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("x", coordinate(player.get("x")));
        p.put("z", coordinate(player.get("z")));
        if (!number(player.get("yaw"))) throw new Invalid();
        p.put("yaw", player.get("yaw").asDouble());
        JsonNode mounted = player.get("mounted");
        if (mounted == null || mounted.isNull()) p.put("mounted", null);
        else if (mounted.isString() && ENTITY_ID.matcher(mounted.asString()).matches()) p.put("mounted", mounted.asString());
        else throw new Invalid();
        out.put("player", p);
        JsonNode gate = state.get("gate");
        if (gate == null || !gate.isObject()) throw new Invalid();
        out.put("gate", Map.of("open", flag(gate.get("open")), "bridge", flag(gate.get("bridge"))));
        out.put("horses", animals(state.get("horses")));
        out.put("cows", animals(state.get("cows")));
        JsonNode inventory = state.get("inventory");
        if (inventory == null || !inventory.isArray() || inventory.size() > Shop.INVENTORY_SLOTS) throw new Invalid();
        List<Map<String, Object>> slots = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (JsonNode entry : inventory) {
            JsonNode slot = entry.get("slot"), count = entry.get("count"), item = entry.get("item");
            if (slot == null || !slot.isIntegralNumber() || slot.asInt() < 0 || slot.asInt() >= Shop.INVENTORY_SLOTS
                    || !used.add(slot.asInt()) || item == null || !item.isString() || !Shop.known(item.asString())
                    || count == null || !count.isIntegralNumber() || count.asInt() < 1 || count.asInt() > Shop.STACK_LIMIT)
                throw new Invalid();
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("slot", slot.asInt());
            s.put("item", item.asString());
            s.put("count", count.asInt());
            slots.add(s);
        }
        out.put("inventory", slots);
        JsonNode resale = state.get("resale");
        Map<String, Object> traders = new LinkedHashMap<>();
        if (resale != null && !resale.isNull()) {
            if (!resale.isObject() || resale.size() > 64) throw new Invalid();
            for (Map.Entry<String, JsonNode> trader : resale.properties()) {
                JsonNode goods = trader.getValue();
                if (!ENTITY_ID.matcher(trader.getKey()).matches() || !goods.isObject()
                        || goods.size() > Shop.items().size()) throw new Invalid();
                Map<String, Object> held = new LinkedHashMap<>();
                for (Map.Entry<String, JsonNode> good : goods.properties()) {
                    JsonNode count = good.getValue();
                    if (!Shop.known(good.getKey()) || !count.isIntegralNumber() || count.asLong() < 1
                            || count.asLong() > 1_000_000_000L) throw new Invalid();
                    held.put(good.getKey(), count.asInt());
                }
                if (!held.isEmpty()) traders.put(trader.getKey(), held);
            }
        }
        out.put("resale", traders);
        return out;
    }
}

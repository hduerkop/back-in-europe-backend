package io.nw.backineurope.backend;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class DialogueService {
    private static final Set<String> CHARACTERS =
            Set.of("blacksmith", "stable_boy", "milkmaid", "innkeeper", "innkeeper_wife",
                    "cow_one", "cow_two", "cow_three", "cow_four", "bull",
                    "horse_one", "horse_two", "horse_three", "gatekeeper_inner", "gatekeeper_outer");
    private static final Set<String> GATEKEEPERS = Set.of("gatekeeper_inner", "gatekeeper_outer");
    static final List<String> GATE_ACTIONS = List.of("open_gate", "close_gate", "raise_bridge", "lower_bridge");
    private static final Set<String> COWS = Set.of("cow_one", "cow_two", "cow_three", "cow_four", "bull");
    private static final Set<String> HORSES = Set.of("horse_one", "horse_two", "horse_three");
    static final List<String> CATTLE_INTENTS = List.of("question", "affirmative", "confused", "other", "end");
    static final List<String> HORSE_INTENTS = List.of("approve", "other", "end");
    private final DialogueProvider provider;
    private final Deque<Long> requestTimes = new ArrayDeque<>();
    private boolean active;
    private final ObjectMapper json = new ObjectMapper();

    DialogueService(DialogueProvider provider) { this.provider = provider; }

    static final List<String> TRADE_ACTIONS = List.of("none", "list", "buy", "sell");

    record Result(String reply, String intent, List<String> actions, Map<String, Object> trade) {
        Result(String reply, String intent) { this(reply, intent, List.of(), null); }
        Result(String reply, String intent, List<String> actions) { this(reply, intent, actions, null); }
    }

    private static final class TradeRejected extends IllegalStateException {
        TradeRejected(String message) { super(message); }
    }

    Result reply(ChatRequest request) {
        validate(request);
        synchronized (this) {
            long now = System.currentTimeMillis();
            while (!requestTimes.isEmpty() && now - requestTimes.peekFirst() >= 60_000) requestTimes.removeFirst();
            if (active || requestTimes.size() >= 20) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
            active = true;
            requestTimes.addLast(now);
        }
        try {
            ResourceBundle strings = ResourceBundle.getBundle("dialogue", Locale.ENGLISH);
            boolean cow = COWS.contains(request.character());
            boolean horse = HORSES.contains(request.character());
            String instructions = horse ? strings.getString("horse_intent") : cow ? strings.getString("cow_intent")
                    : strings.getString("instructions") + "\n" + strings.getString(request.character());
            if (!cow && !horse) instructions += "\nReply in " + Locale.forLanguageTag(request.language()).getDisplayName(Locale.ENGLISH)
                    + ". Keep the character and historical rules.";
            if (GATEKEEPERS.contains(request.character())) instructions += "\n" + strings.getString("gate_actions");
            if ("bull".equals(request.character())) instructions += "\n" + strings.getString("bull_intent");
            if (!cow && !horse) instructions += "\n" + tradeInstructions(strings, request);
            String answer = provider.reply(instructions, request);
            if (!validText(answer, cow || horse ? 2000 : 16384)) throw new IllegalStateException("Invalid provider response");
            answer = answer.trim();
            if (cow || horse) {
                if (!(cow ? CATTLE_INTENTS : HORSE_INTENTS).contains(answer)) {
                    throw new IllegalStateException("Invalid animal intent");
                }
                return new Result(null, answer);
            }
            try {
                return human(answer, request, true);
            } catch (TradeRejected rejected) {
                // The model proposed a trade the player cannot make; correct it twice, then drop the trade.
                TradeRejected last = rejected;
                String corrected = answer;
                for (int attempt = 0; attempt < 2; attempt++) {
                    corrected = provider.reply(instructions + "\n"
                            + String.format(strings.getString("trade_retry"), last.getMessage()), request);
                    if (!validText(corrected, 16384)) throw new IllegalStateException("Invalid provider response");
                    try { return human(corrected.trim(), request, true); }
                    catch (TradeRejected again) { last = again; }
                }
                return human(corrected.trim(), request, false);
            }
        } finally {
            synchronized (this) { active = false; }
        }
    }

    private Result human(String answer, ChatRequest request, boolean strict) {
        boolean gatekeeper = GATEKEEPERS.contains(request.character());
        try {
            JsonNode result = json.readTree(answer);
            if (result == null || !result.isObject() || !result.path("intent").isString()
                    || !result.path("reply").isString()
                    || result.has("actions") != gatekeeper)
                throw new IllegalStateException("Invalid NPC response");
            for (var field : result.properties()) {
                if (!List.of("intent", "reply", "actions", "trade").contains(field.getKey()))
                    throw new IllegalStateException("Invalid NPC response");
            }
            String intent = result.path("intent").asString();
            String reply = result.path("reply").asString().trim();
            List<String> actions = new ArrayList<>();
            if (gatekeeper) {
                JsonNode requested = result.path("actions");
                if (!requested.isArray() || requested.size() > GATE_ACTIONS.size())
                    throw new IllegalStateException("Invalid NPC response");
                for (JsonNode action : requested) {
                    if (!action.isString() || !GATE_ACTIONS.contains(action.asString())
                            || actions.contains(action.asString()))
                        throw new IllegalStateException("Invalid NPC response");
                    actions.add(action.asString());
                }
            }
            Map<String, Object> trade;
            try { trade = trade(result.get("trade"), request); }
            catch (TradeRejected e) { if (strict) throw e; trade = null; }
            if ("end".equals(intent) && reply.isEmpty() && actions.isEmpty() && trade == null)
                return new Result(null, "end");
            if ("continue".equals(intent) && validText(reply, 2000))
                return new Result(reply, null, List.copyOf(actions), trade);
            throw new IllegalStateException("Invalid NPC response");
        } catch (tools.jackson.core.JacksonException e) {
            throw new IllegalStateException("Invalid NPC response", e);
        }
    }

    private static long coins(ChatRequest request) {
        return request.shopper() == null || request.shopper().coins() == null ? 0 : request.shopper().coins();
    }

    private static int room(ChatRequest request, String item) {
        if (request.shopper() == null || request.shopper().room() == null) return 0;
        return request.shopper().room().getOrDefault(item, 0);
    }

    private static int owned(ChatRequest request, String item) {
        if (request.shopper() == null || request.shopper().owned() == null) return 0;
        Integer count = request.shopper().owned().get(item);
        return count == null ? 0 : count;
    }

    /** Items the player earlier sold to this character, which they now offer again. */
    private static int resale(ChatRequest request, String item) {
        if (request.shopper() == null || request.shopper().resale() == null) return 0;
        Integer count = request.shopper().resale().get(item);
        return count == null ? 0 : count;
    }

    /** Everything this character offers: their own unlimited stock plus anything resold to them. */
    private static List<String> offered(ChatRequest request) {
        List<String> base = Shop.stock(request.character());
        return Shop.items().stream().filter(item -> base.contains(item) || resale(request, item) > 0).toList();
    }

    /** Items this character would take from the player: everything known that they do not sell themselves. */
    private static List<String> wanted(String character) {
        List<String> stock = Shop.stock(character);
        return Shop.items().stream().filter(item -> !stock.contains(item)).toList();
    }

    private static String tradeInstructions(ResourceBundle strings, ChatRequest request) {
        List<String> base = Shop.stock(request.character());
        List<String> stock = offered(request);
        StringBuilder text = new StringBuilder(strings.getString("trade_rules")).append('\n');
        if (stock.isEmpty()) text.append(strings.getString("trade_empty")).append('\n');
        StringBuilder wares = new StringBuilder(), room = new StringBuilder();
        for (String item : stock) {
            if (!wares.isEmpty()) { wares.append(", "); room.append(", "); }
            wares.append(item).append(" for ").append(Shop.price(item)).append(" coin(s) each");
            if (!base.contains(item)) wares.append(" (only ").append(resale(request, item)).append(" available)");
            room.append(item).append(": ").append(room(request, item));
        }
        if (!stock.isEmpty()) {
            text.append(String.format(strings.getString("trade_stock"), wares)).append('\n')
                    .append(String.format(strings.getString("trade_shopper"), coins(request), room)).append('\n');
        }
        StringBuilder bought = new StringBuilder(), owned = new StringBuilder();
        for (String item : wanted(request.character())) {
            if (!bought.isEmpty()) { bought.append(", "); owned.append(", "); }
            bought.append(item).append(" for ").append(Shop.price(item)).append(" coin(s) each");
            owned.append(item).append(": ").append(owned(request, item));
        }
        if (bought.isEmpty()) return text.append(strings.getString("trade_no_buying")).toString();
        return text.append(String.format(strings.getString("trade_buying"), bought, owned)).toString();
    }

    /** Validates the model's trade proposal against the catalogue and the player's means. */
    private static Map<String, Object> trade(JsonNode node, ChatRequest request) {
        if (node == null || node.isNull()) return null;
        if (!node.isObject() || !node.path("action").isString()
                || !TRADE_ACTIONS.contains(node.path("action").asString()))
            throw new IllegalStateException("Invalid NPC response");
        String action = node.path("action").asString();
        List<String> stock = offered(request);
        if ("none".equals(action)) return null;
        if ("list".equals(action)) {
            if (stock.isEmpty()) throw new TradeRejected("You have nothing for sale, so the list action is not allowed.");
            List<Map<String, Object>> offers = new ArrayList<>();
            for (String item : stock) {
                Map<String, Object> offer = new java.util.LinkedHashMap<>();
                offer.put("item", item);
                offer.put("price", Shop.price(item));
                offers.add(offer);
            }
            return Map.of("action", "list", "offers", offers);
        }
        String item = node.path("item").asString();
        if ("sell".equals(action)) {
            if (!wanted(request.character()).contains(item))
                throw new TradeRejected("You do not buy that item, so the sell action is not allowed.");
            int owns = owned(request, item);
            int count = node.path("quantity").isNumber() ? node.path("quantity").asInt(0) : 0;
            if (count == -1) count = owns;
            if (count < 1 || count > owns)
                throw new TradeRejected(owns <= 0 ? "The player has none of that item, so that sale is impossible. Choose trade action none and say so in character; do not claim a sale."
                        : "The player owns only " + owns + " of that item, so that sale is impossible. Choose trade action none"
                        + " (or a smaller valid quantity) and say in character why; do not claim a sale.");
            return Map.of("action", "sell", "item", item, "quantity", count, "price", Shop.price(item));
        }
        if (!stock.contains(item)) throw new TradeRejected("The requested item is not something you sell, so buy is not allowed.");
        int quantity = node.path("quantity").isNumber() ? node.path("quantity").asInt(0) : 0;
        long affordable = coins(request) / Shop.price(item);
        long most = Math.min(room(request, item), affordable);
        if (!Shop.stock(request.character()).contains(item)) most = Math.min(most, resale(request, item));
        if (quantity < 1 || quantity > most) throw rejection(most, affordable);
        return Map.of("action", "buy", "item", item, "quantity", quantity, "price", Shop.price(item));
    }

    private static TradeRejected rejection(long most, long affordable) {
        String why = most <= 0
                ? (affordable <= 0 ? "The player cannot afford it" : "The player's bags are full")
                : "The player can currently take at most " + most;
        return new TradeRejected(why + ", so that purchase is impossible. Choose trade action none (or a smaller valid"
                + " quantity if the player allows) and say in character why it cannot happen; do not claim a sale.");
    }

    static boolean isCattle(String character) { return COWS.contains(character); }
    static boolean isHorse(String character) { return HORSES.contains(character); }
    static boolean isGatekeeper(String character) { return GATEKEEPERS.contains(character); }

    private static void validate(ChatRequest request) {
        if (request == null || request.character() == null || !CHARACTERS.contains(request.character())
                || !TranslationService.validLocale(request.language()) || !validText(request.message(), 500)
                || request.history() == null || request.history().size() > 6 || request.history().size() % 2 != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        ChatRequest.Shopper shopper = request.shopper();
        if (shopper != null && (shopper.coins() == null || shopper.coins() < 0 || shopper.room() == null
                || shopper.room().size() > Shop.items().size()
                || shopper.room().entrySet().stream().anyMatch(e -> !Shop.known(e.getKey()) || e.getValue() == null
                        || e.getValue() < 0 || e.getValue() > Shop.STACK_LIMIT * Shop.INVENTORY_SLOTS))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (shopper != null && shopper.owned() != null && (shopper.owned().size() > Shop.items().size()
                || shopper.owned().entrySet().stream().anyMatch(e -> !Shop.known(e.getKey()) || e.getValue() == null
                        || e.getValue() < 0 || e.getValue() > Shop.STACK_LIMIT * Shop.INVENTORY_SLOTS))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (shopper != null && shopper.resale() != null && (shopper.resale().size() > Shop.items().size()
                || shopper.resale().entrySet().stream().anyMatch(e -> !Shop.known(e.getKey()) || e.getValue() == null
                        || e.getValue() < 0 || e.getValue() > 1_000_000_000))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<ChatRequest.Turn> history = request.history();
        for (int i = 0; i < history.size(); i++) {
            ChatRequest.Turn turn = history.get(i);
            String role = i % 2 == 0 ? "user" : "assistant";
            if (turn == null || !role.equals(turn.role())
                    || !validText(turn.content(), i % 2 == 0 ? 500 : 2000)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        }
    }

    private static boolean validText(String text, int limit) {
        return text != null && !text.isBlank() && text.length() <= limit;
    }
}

interface DialogueProvider {
    String reply(String instructions, ChatRequest request);
}

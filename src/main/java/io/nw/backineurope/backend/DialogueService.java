package io.nw.backineurope.backend;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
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

    record Result(String reply, String intent, List<String> actions) {
        Result(String reply, String intent) { this(reply, intent, List.of()); }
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
            String answer = provider.reply(instructions, request);
            if (!validText(answer, cow || horse ? 2000 : 16384)) throw new IllegalStateException("Invalid provider response");
            answer = answer.trim();
            if (cow || horse) {
                if (!(cow ? CATTLE_INTENTS : HORSE_INTENTS).contains(answer)) {
                    throw new IllegalStateException("Invalid animal intent");
                }
                return new Result(null, answer);
            }
            boolean gatekeeper = GATEKEEPERS.contains(request.character());
            try {
                JsonNode result = json.readTree(answer);
                if (result == null || !result.isObject() || result.size() != (gatekeeper ? 3 : 2)
                        || !result.path("intent").isString() || !result.path("reply").isString())
                    throw new IllegalStateException("Invalid NPC response");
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
                if ("end".equals(intent) && reply.isEmpty() && actions.isEmpty()) return new Result(null, "end");
                if ("continue".equals(intent) && validText(reply, 2000)) return new Result(reply, null, List.copyOf(actions));
                throw new IllegalStateException("Invalid NPC response");
            } catch (tools.jackson.core.JacksonException e) {
                throw new IllegalStateException("Invalid NPC response", e);
            }
        } finally {
            synchronized (this) { active = false; }
        }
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

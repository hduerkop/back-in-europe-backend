package io.nw.backineurope.backend;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ChatController {
    private static final Logger LOG = LoggerFactory.getLogger(ChatController.class);
    private final DialogueService dialogue;
    ChatController(DialogueService dialogue) { this.dialogue = dialogue; }

    @GetMapping("/health")
    Map<String, Boolean> health() { return Map.of("ok", true); }

    @PostMapping("/chat")
    Map<String, Object> chat(@RequestBody ChatRequest request) {
        try {
            DialogueService.Result result = dialogue.reply(request);
            if (result.intent() != null) return Map.of("intent", result.intent());
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("reply", result.reply());
            if (!result.actions().isEmpty()) body.put("actions", result.actions());
            if (result.trade() != null) body.put("trade", result.trade());
            return body;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            if (e instanceof IllegalStateException && "Invalid animal intent".equals(e.getMessage())) {
                LOG.warn("NPC response failed: invalid animal reaction");
            } else if (e instanceof IllegalStateException && "Invalid provider response".equals(e.getMessage())) {
                LOG.warn("NPC response failed: empty or oversized provider response");
            } else {
                LOG.warn("NPC response failed: {}", e.getClass().getSimpleName());
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
    }
}

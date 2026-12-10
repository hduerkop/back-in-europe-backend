package io.nw.backineurope.backend;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
class GameStateController {
    private final GameStateService states;

    GameStateController(GameStateService states) { this.states = states; }

    @GetMapping("/state/{playerId}")
    ResponseEntity<String> load(@PathVariable String playerId) throws IOException {
        String id = GameStateService.playerId(playerId);
        if (id == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return states.load(id)
                .map(body -> ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/state/{playerId}")
    ResponseEntity<Void> save(@PathVariable String playerId, @RequestBody JsonNode state) throws IOException {
        String id = GameStateService.playerId(playerId);
        if (id == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        try {
            if (!states.save(id, state)) throw new ResponseStatusException(HttpStatus.INSUFFICIENT_STORAGE);
        } catch (GameStateService.Invalid e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return ResponseEntity.noContent().build();
    }
}

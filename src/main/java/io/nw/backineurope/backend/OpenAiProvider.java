package io.nw.backineurope.backend;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class OpenAiProvider implements DialogueProvider {
    private static final Logger LOG = LoggerFactory.getLogger(OpenAiProvider.class);
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json;
    private final String key, model;
    private final URI endpoint;

    @Autowired
    OpenAiProvider(ObjectMapper json, @Value("${game.openai.api-key}") String key,
                   @Value("${game.openai.model}") String model) {
        this(json, key, model, URI.create("https://api.openai.com/v1/responses"));
    }

    OpenAiProvider(ObjectMapper json, String key, String model, URI endpoint) {
        this.json = json;
        this.key = key;
        this.model = model;
        this.endpoint = endpoint;
        if (key.isBlank()) throw new IllegalStateException("Set OPENAI_API_KEY before starting the server");
    }

    @Override public String reply(String instructions, ChatRequest request) {
        List<Map<String, String>> input = new ArrayList<>();
        for (ChatRequest.Turn turn : request.history()) input.add(Map.of("role", turn.role(), "content", turn.content()));
        input.add(Map.of("role", "user", "content", request.message()));
        Map<String, Object> parameters = new HashMap<>(Map.of("model", model, "instructions", instructions,
                "input", input, "max_output_tokens", 300, "store", false));
        if ("gpt-6-luna".equals(model)) parameters.put("reasoning", Map.of("effort", "none"));
        String payload = json.writeValueAsString(parameters);
        HttpRequest httpRequest = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(25))
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        try {
            HttpResponse<String> response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                LOG.warn("OpenAI returned HTTP {}", response.statusCode());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
            }
            JsonNode root = json.readTree(response.body());
            if (!"completed".equals(root.path("status").asString()) || !root.path("output").isArray()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
            }
            StringBuilder result = new StringBuilder();
            for (JsonNode item : root.path("output")) {
                if (!"message".equals(item.path("type").asString()) || !item.path("content").isArray()) continue;
                for (JsonNode part : item.path("content")) {
                    if ("output_text".equals(part.path("type").asString())) {
                        if (!result.isEmpty()) result.append('\n');
                        result.append(part.path("text").asString());
                    }
                }
            }
            return result.toString();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("OpenAI request interrupted");
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        } catch (java.io.IOException | tools.jackson.core.JacksonException e) {
            LOG.warn("OpenAI request failed: {}", e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
    }
}

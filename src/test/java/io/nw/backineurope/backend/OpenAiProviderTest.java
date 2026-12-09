package io.nw.backineurope.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class OpenAiProviderTest {
    @Test void sendsHistoryAndParsesResponsesWithoutCallingOpenAi() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/responses", exchange -> {
            sent.set(mapper.readTree(exchange.getRequestBody()));
            String text = "ui_translation".equals(sent.get().path("text").path("format").path("name").asString())
                    ? "{\"town\":\"Skalanes\"}" : "{\"intent\":\"continue\",\"reply\":\"Welcome.\"}";
            byte[] body = mapper.writeValueAsBytes(Map.of("status", "completed", "output", List.of(
                    Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", text))))));
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/responses");
            OpenAiProvider provider = new OpenAiProvider(mapper, "test-key", "test-model", uri);
            ChatRequest request = new ChatRequest("blacksmith", "en", "Hello",
                    List.of(new ChatRequest.Turn("user", "First"), new ChatRequest.Turn("assistant", "Second")));
            assertEquals("{\"intent\":\"continue\",\"reply\":\"Welcome.\"}", provider.reply("Stay in character", request));
            assertEquals("test-model", sent.get().path("model").asString());
            assertEquals("Stay in character", sent.get().path("instructions").asString());
            assertEquals(3, sent.get().path("input").size());
            assertTrue(!sent.get().path("store").asBoolean());
            JsonNode dialogueFormat = sent.get().path("text").path("format");
            assertEquals("npc_dialogue", dialogueFormat.path("name").asString());
            assertTrue(dialogueFormat.path("strict").asBoolean());
            assertEquals(2, dialogueFormat.path("schema").path("required").size());
            assertTrue(!dialogueFormat.path("schema").path("additionalProperties").asBoolean());
            assertEquals("continue", dialogueFormat.path("schema").path("properties").path("intent").path("enum").get(0).asString());
            assertEquals("end", dialogueFormat.path("schema").path("properties").path("intent").path("enum").get(1).asString());
            provider.reply("Gatekeeper", new ChatRequest("gatekeeper_outer", "en", "Open", List.of()));
            JsonNode actions = sent.get().path("text").path("format").path("schema").path("properties").path("actions");
            assertEquals("array", actions.path("type").asString());
            assertEquals(DialogueService.GATE_ACTIONS.size(), actions.path("items").path("enum").size());
            OpenAiProvider luna = new OpenAiProvider(mapper, "test-key", "gpt-6-luna", uri);
            assertEquals("{\"intent\":\"continue\",\"reply\":\"Welcome.\"}", luna.reply("Stay in character", request));
            assertEquals("none", sent.get().path("reasoning").path("effort").asString());
            assertEquals("{\"town\":\"Skalanes\"}", luna.translate("German", "{\"town\":\"Skalanes\"}"));
            JsonNode format = sent.get().path("text").path("format");
            assertEquals("ui_translation", format.path("name").asString());
            assertTrue(format.path("strict").asBoolean());
            assertEquals("string", format.path("schema").path("properties").path("town").path("type").asString());
            assertEquals(6000, sent.get().path("max_output_tokens").asInt());
        } finally { server.stop(0); }
    }

    @Test void requiresApiKey() {
        assertThrows(IllegalStateException.class, () -> new OpenAiProvider(new ObjectMapper(), "", "model",
                URI.create("http://127.0.0.1")));
    }

    @Test void requestsStructuredCattleIntentAndRejectsMalformedAnswers() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        AtomicReference<String> content = new AtomicReference<>("{\"intent\":\"end\"}");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/responses", exchange -> {
            sent.set(mapper.readTree(exchange.getRequestBody()));
            byte[] body = mapper.writeValueAsBytes(Map.of("status", "completed", "output", List.of(
                    Map.of("type", "message", "content", List.of(
                            Map.of("type", "output_text", "text", content.get()))))));
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/responses");
            OpenAiProvider provider = new OpenAiProvider(mapper, "test-key", "gpt-6-luna", uri);
            ChatRequest request = new ChatRequest("bull", "en", "ok then, I'll better be going.",
                    List.of(new ChatRequest.Turn("user", "Hello"), new ChatRequest.Turn("assistant", "MRROOO!")));
            assertEquals("end", provider.reply("Choose a reaction", request));
            JsonNode format = sent.get().path("text").path("format");
            assertEquals("json_schema", format.path("type").asString());
            assertTrue(format.path("strict").asBoolean());
            JsonNode values = format.path("schema").path("properties").path("intent").path("enum");
            assertEquals(DialogueService.CATTLE_INTENTS.size(), values.size());
            for (int i = 0; i < values.size(); i++)
                assertEquals(DialogueService.CATTLE_INTENTS.get(i), values.get(i).asString());
            for (String invalid : List.of("{\"intent\":\"angry\"}", "{\"intent\":\"end\",\"extra\":1}",
                    "{\"intent\":1}", "end", "")) {
                content.set(invalid);
                assertThrows(ResponseStatusException.class, () -> provider.reply("Choose a reaction", request));
            }
            ChatRequest horse = new ChatRequest("horse_one", "en", "Would you like an apple?", List.of());
            content.set("{\"intent\":\"approve\"}");
            assertEquals("approve", provider.reply("Choose a horse reaction", horse));
            format = sent.get().path("text").path("format");
            assertEquals("horse_reaction", format.path("name").asString());
            values = format.path("schema").path("properties").path("intent").path("enum");
            assertEquals(DialogueService.HORSE_INTENTS.size(), values.size());
            for (int i = 0; i < values.size(); i++)
                assertEquals(DialogueService.HORSE_INTENTS.get(i), values.get(i).asString());
            content.set("{\"intent\":\"question\"}");
            assertThrows(ResponseStatusException.class, () -> provider.reply("Choose a horse reaction", horse));
        } finally { server.stop(0); }
    }
}

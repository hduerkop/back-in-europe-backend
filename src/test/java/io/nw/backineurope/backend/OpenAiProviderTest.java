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
            byte[] body = ("{\"status\":\"completed\",\"output\":[{\"type\":\"message\","
                    + "\"content\":[{\"type\":\"output_text\",\"text\":\"Welcome.\"}]}]}")
                    .getBytes(StandardCharsets.UTF_8);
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
            assertEquals("Welcome.", provider.reply("Stay in character", request));
            assertEquals("test-model", sent.get().path("model").asString());
            assertEquals("Stay in character", sent.get().path("instructions").asString());
            assertEquals(3, sent.get().path("input").size());
            assertTrue(!sent.get().path("store").asBoolean());
            OpenAiProvider luna = new OpenAiProvider(mapper, "test-key", "gpt-6-luna", uri);
            assertEquals("Welcome.", luna.reply("Stay in character", request));
            assertEquals("none", sent.get().path("reasoning").path("effort").asString());
        } finally { server.stop(0); }
    }

    @Test void requiresApiKey() {
        assertThrows(IllegalStateException.class, () -> new OpenAiProvider(new ObjectMapper(), "", "model",
                URI.create("http://127.0.0.1")));
    }
}

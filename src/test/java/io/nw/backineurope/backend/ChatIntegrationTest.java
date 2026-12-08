package io.nw.backineurope.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatIntegrationTest {
    @LocalServerPort int port;
    @MockitoBean OpenAiProvider provider;
    @Autowired DialogueService service;

    @Test void servesRequestsAndRejectsInvalidInput() throws Exception {
        when(provider.reply(any(), any())).thenReturn("The forge is warm.");
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> health = client.send(HttpRequest.newBuilder(uri("/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, health.statusCode());
        HttpResponse<String> good = post(client,
                "{\"character\":\"blacksmith\",\"language\":\"en\",\"message\":\"Hello\",\"history\":[]}");
        assertEquals(200, good.statusCode());
        assertTrue(good.body().contains("The forge is warm."));
        verify(provider).reply(any(), any());
        assertEquals(400, post(client,
                "{\"character\":\"stranger\",\"language\":\"en\",\"message\":\"Hello\",\"history\":[]}").statusCode());
        assertEquals(400, post(client,
                "{\"character\":\"blacksmith\",\"language\":\"en\",\"message\":\"Hello\",\"history\":[{\"role\":\"assistant\",\"content\":\"Hi\"}]}").statusCode());
        assertEquals(400, post(client,
                "{\"character\":\"blacksmith\",\"language\":\"en\",\"message\":\"" + "x".repeat(501) + "\",\"history\":[]}").statusCode());
        assertEquals(400, post(client, "{").statusCode());
        assertEquals(413, post(client, "x".repeat(16385)).statusCode());
    }

    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }

    private HttpResponse<String> post(HttpClient client, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(uri("/chat")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

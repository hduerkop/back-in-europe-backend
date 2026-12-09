package io.nw.backineurope.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.contains;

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
        when(provider.reply(any(), any())).thenReturn("{\"intent\":\"continue\",\"reply\":\"The forge is warm.\"}");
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

    @Test void humanDialogueReturnsDistinctEndAndReply() throws Exception {
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"end\",\"reply\":\"\"}",
                "{\"intent\":\"continue\",\"reply\":\"end\"}");
        HttpClient client = HttpClient.newHttpClient();
        String request = "{\"character\":\"blacksmith\",\"language\":\"de\",\"message\":\"Auf Wiedersehen\",\"history\":[]}";
        HttpResponse<String> end = post(client, request);
        assertEquals(200, end.statusCode());
        assertEquals("{\"intent\":\"end\"}", end.body());
        HttpResponse<String> literal = post(client, request);
        assertEquals(200, literal.statusCode());
        assertEquals("{\"reply\":\"end\"}", literal.body());
    }

    @Test void gatekeepersReturnValidatedActions() throws Exception {
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"Aye.\",\"actions\":[\"lower_bridge\",\"open_gate\"]}",
                "{\"intent\":\"continue\",\"reply\":\"Closed.\",\"actions\":[]}");
        HttpClient client = HttpClient.newHttpClient();
        String body = "{\"character\":\"gatekeeper_outer\",\"language\":\"en\",\"message\":\"Lower it\",\"history\":[]}";
        String first = post(client, body).body();
        assertTrue(first.contains("\"actions\":[\"lower_bridge\",\"open_gate\"]") && first.contains("\"reply\":\"Aye.\""));
        assertEquals("{\"reply\":\"Closed.\"}", post(client, body).body());
    }

    @Test void translationEndpointReturnsEnglishWithoutProvider() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(uri("/translations?locale=en")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("\"town\":\"Skalanes\""));
        HttpResponse<String> invalid = client.send(
                HttpRequest.newBuilder(uri("/translations?locale=not-a-valid-locale")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(400, invalid.statusCode());
    }

    @Test void cowMessagesReturnValidatedIntentRatherThanHumanDialogue() throws Exception {
        when(provider.reply(contains("Choose a cow"), any()))
                .thenReturn("question", "end", "other", "affirmative", "confused", "unexpected");
        HttpClient client = HttpClient.newHttpClient();
        String[] messages = {"How are you", "Bye", "Hello", "Do you like grass", "What's a spaceship", "Something else"};
        String[] expected = {"question", "end", "other", "affirmative", "confused"};
        for (int i = 0; i < messages.length; i++) {
            HttpResponse<String> response = post(client, "{\"character\":\"cow_one\",\"language\":\"en\","
                    + "\"message\":\"" + messages[i] + "\",\"history\":[]}");
            if (i < expected.length) {
                assertEquals(200, response.statusCode());
                assertTrue(response.body().contains("\"intent\":\"" + expected[i] + "\""));
            } else {
                assertEquals(502, response.statusCode());
            }
        }
        verify(provider, org.mockito.Mockito.times(6)).reply(contains("Choose a cow"), any());
    }

    @Test void everyCowHasAValidClassificationRoute() throws Exception {
        when(provider.reply(contains("Choose a cow"), any())).thenReturn("end");
        HttpClient client = HttpClient.newHttpClient();
        for (String cow : new String[]{"cow_one", "cow_two", "cow_three", "cow_four", "bull"}) {
            assertEquals(200, post(client, "{\"character\":\"" + cow
                    + "\",\"language\":\"en\",\"message\":\"bye\",\"history\":[]}").statusCode());
        }
        verify(provider).reply(contains("short-tempered"), any());
    }

    @Test void horsesReturnOnlyHorseIntents() throws Exception {
        when(provider.reply(contains("Choose a horse"), any())).thenReturn("approve", "other", "end", "question");
        HttpClient client = HttpClient.newHttpClient();
        String[] horses = {"horse_one", "horse_two", "horse_three", "horse_one"};
        String[] intents = {"approve", "other", "end"};
        for (int i = 0; i < horses.length; i++) {
            HttpResponse<String> response = post(client, "{\"character\":\"" + horses[i]
                    + "\",\"language\":\"en\",\"message\":\"hello\",\"history\":[]}");
            if (i < intents.length) {
                assertEquals(200, response.statusCode());
                assertTrue(response.body().contains("\"intent\":\"" + intents[i] + "\""));
            } else {
                assertEquals(502, response.statusCode());
            }
        }
    }

    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }

    private HttpResponse<String> post(HttpClient client, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(uri("/chat")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

package io.nw.backineurope.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TradeAndStateTest {
    private static final Path SAVES = tempDir();
    @LocalServerPort int port;
    @MockitoBean OpenAiProvider provider;
    private final HttpClient client = HttpClient.newHttpClient();

    private static Path tempDir() {
        try { return Files.createTempDirectory("saves"); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }

    @DynamicPropertySource static void props(DynamicPropertyRegistry registry) {
        registry.add("game.save.dir", SAVES::toString);
    }

    private String chat(String character, String shopper) throws Exception {
        return send("POST", "/chat", "{\"character\":\"" + character + "\",\"language\":\"en\",\"message\":\"Milk?\","
                + "\"history\":[]" + shopper + "}").body();
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final String RICH = ",\"shopper\":{\"coins\":5,\"room\":{\"milk\":10}}";

    @Test void milkmaidListsAndSells() throws Exception {
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"Fresh milk.\",\"trade\":{\"action\":\"list\",\"item\":\"none\",\"quantity\":0}}",
                "{\"intent\":\"continue\",\"reply\":\"Gladly.\",\"trade\":{\"action\":\"buy\",\"item\":\"milk\",\"quantity\":3}}");
        String list = chat("milkmaid", RICH);
        assertTrue(list.contains("\"offers\":[{\"item\":\"milk\",\"price\":1}]"), list);
        String buy = chat("milkmaid", RICH);
        assertTrue(buy.contains("\"action\":\"buy\"") && buy.contains("\"quantity\":3"), buy);
    }

    @Test void impossibleSalesAreRetriedThenRejected() throws Exception {
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"Sure.\",\"trade\":{\"action\":\"buy\",\"item\":\"milk\",\"quantity\":1}}",
                "{\"intent\":\"continue\",\"reply\":\"Your bags are full.\",\"trade\":{\"action\":\"none\",\"item\":\"none\",\"quantity\":0}}");
        String full = chat("milkmaid", ",\"shopper\":{\"coins\":5,\"room\":{\"milk\":0}}");
        assertEquals("{\"reply\":\"Your bags are full.\"}", full);
        verify(provider, times(2)).reply(any(), any());
    }

    @Test void stubbornModelLosesItsTrade() throws Exception {
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"Sure.\",\"trade\":{\"action\":\"buy\",\"item\":\"milk\",\"quantity\":1}}");
        HttpResponse<String> response = send("POST", "/chat", "{\"character\":\"milkmaid\",\"language\":\"en\","
                + "\"message\":\"Milk\",\"history\":[],\"shopper\":{\"coins\":0,\"room\":{\"milk\":4}}}");
        assertEquals(200, response.statusCode());
        assertEquals("{\"reply\":\"Sure.\"}", response.body());
        verify(provider, times(3)).reply(any(), any());
    }

    @Test void othersHaveNothingToSell() throws Exception {
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"Sorry.\",\"trade\":{\"action\":\"list\",\"item\":\"none\",\"quantity\":0}}",
                "{\"intent\":\"continue\",\"reply\":\"Sorry, nothing.\",\"trade\":{\"action\":\"none\",\"item\":\"none\",\"quantity\":0}}");
        assertEquals("{\"reply\":\"Sorry, nothing.\"}", chat("blacksmith", RICH));
    }

    @Test void othersBuyItemsButSellersDoNot() throws Exception {
        String owns = ",\"shopper\":{\"coins\":0,\"room\":{\"milk\":10},\"owned\":{\"milk\":4}}";
        String sell = "{\"intent\":\"continue\",\"reply\":\"Deal.\",\"trade\":{\"action\":\"sell\",\"item\":\"milk\",\"quantity\":3}}";
        when(provider.reply(any(), any())).thenReturn(sell);
        String done = chat("blacksmith", owns);
        assertTrue(done.contains("\"action\":\"sell\"") && done.contains("\"quantity\":3") && done.contains("\"price\":1"), done);
        // the milkmaid never buys milk back; the second answer is the corrected one
        when(provider.reply(any(), any())).thenReturn(sell,
                "{\"intent\":\"continue\",\"reply\":\"No, thank you.\",\"trade\":{\"action\":\"none\",\"item\":\"none\",\"quantity\":0}}");
        assertEquals("{\"reply\":\"No, thank you.\"}", chat("milkmaid", owns));
        // selling more than owned is rejected as well
        when(provider.reply(any(), any())).thenReturn(sell,
                "{\"intent\":\"continue\",\"reply\":\"You lack milk.\",\"trade\":{\"action\":\"none\",\"item\":\"none\",\"quantity\":0}}");
        assertEquals("{\"reply\":\"You lack milk.\"}",
                chat("blacksmith", ",\"shopper\":{\"coins\":0,\"room\":{\"milk\":10},\"owned\":{\"milk\":2}}"));
    }

    @Test void resoldGoodsCanBeBoughtBack() throws Exception {
        String shop = ",\"shopper\":{\"coins\":9,\"room\":{\"milk\":10},\"owned\":{\"milk\":0},\"resale\":{\"milk\":4}}";
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"Take them.\",\"trade\":{\"action\":\"buy\",\"item\":\"milk\",\"quantity\":4}}");
        String bought = chat("blacksmith", shop);
        assertTrue(bought.contains("\"action\":\"buy\"") && bought.contains("\"quantity\":4"), bought);
        // more than was resold to him is rejected
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"Take them.\",\"trade\":{\"action\":\"buy\",\"item\":\"milk\",\"quantity\":5}}",
                "{\"intent\":\"continue\",\"reply\":\"Only four.\",\"trade\":{\"action\":\"none\",\"item\":\"none\",\"quantity\":0}}");
        assertEquals("{\"reply\":\"Only four.\"}", chat("blacksmith", shop));
    }

    @Test void sellingAllUsesTheOwnedAmount() throws Exception {
        when(provider.reply(any(), any())).thenReturn(
                "{\"intent\":\"continue\",\"reply\":\"All of it.\",\"trade\":{\"action\":\"sell\",\"item\":\"milk\",\"quantity\":-1}}");
        String done = chat("blacksmith", ",\"shopper\":{\"coins\":0,\"room\":{\"milk\":10},\"owned\":{\"milk\":453}}");
        assertTrue(done.contains("\"quantity\":453"), done);
    }

    @Test void rejectsBadShopper() throws Exception {
        assertEquals(400, send("POST", "/chat", "{\"character\":\"milkmaid\",\"language\":\"en\",\"message\":\"x\","
                + "\"history\":[],\"shopper\":{\"coins\":-1,\"room\":{}}}").statusCode());
        assertEquals(400, send("POST", "/chat", "{\"character\":\"milkmaid\",\"language\":\"en\",\"message\":\"x\","
                + "\"history\":[],\"shopper\":{\"coins\":1,\"room\":{\"gold\":1}}}").statusCode());
    }

    private static final String STATE = "{\"coins\":7,\"player\":{\"x\":1.5,\"z\":2,\"yaw\":0.5,\"mounted\":null},"
            + "\"gate\":{\"open\":false,\"bridge\":true},\"horses\":[{\"id\":\"freyr\",\"x\":1,\"z\":2}],"
            + "\"cows\":[{\"id\":\"cow1\",\"x\":3,\"z\":4}],\"inventory\":[{\"slot\":5,\"item\":\"milk\",\"count\":12}]}";

    @Test void savesAndLoadsState() throws Exception {
        String id = UUID.randomUUID().toString();
        assertEquals(404, send("GET", "/state/" + id, null).statusCode());
        assertEquals(204, send("PUT", "/state/" + id, STATE).statusCode());
        HttpResponse<String> loaded = send("GET", "/state/" + id, null);
        assertEquals(200, loaded.statusCode());
        assertTrue(loaded.body().contains("\"count\":12") && loaded.body().contains("\"coins\":7"), loaded.body());
        assertTrue(Files.exists(SAVES.resolve(id + ".json")));
        String withResale = STATE.replace("\"inventory\"", "\"resale\":{\"blacksmith\":{\"milk\":7}},\"inventory\"");
        assertEquals(204, send("PUT", "/state/" + id, withResale).statusCode());
        assertTrue(send("GET", "/state/" + id, null).body().contains("\"resale\":{\"blacksmith\":{\"milk\":7}}"));
        assertEquals(400, send("PUT", "/state/" + id, withResale.replace("\"milk\":7", "\"gold\":7")).statusCode());
    }

    @Test void rejectsInvalidStateAndIds() throws Exception {
        String id = UUID.randomUUID().toString();
        assertEquals(400, send("GET", "/state/not-a-uuid", null).statusCode());
        assertEquals(400, send("PUT", "/state/..%2Fevil", STATE).statusCode());
        assertEquals(400, send("PUT", "/state/" + id, STATE.replace("\"milk\"", "\"gold\"")).statusCode());
        assertEquals(400, send("PUT", "/state/" + id, STATE.replace("\"count\":12", "\"count\":100")).statusCode());
        assertEquals(400, send("PUT", "/state/" + id, STATE.replace("\"slot\":5", "\"slot\":48")).statusCode());
        assertEquals(400, send("PUT", "/state/" + id, STATE.replace("\"coins\":7", "\"coins\":-1")).statusCode());
        assertEquals(400, send("PUT", "/state/" + id, STATE.replace("\"x\":1.5", "\"x\":500")).statusCode());
        assertEquals(400, send("PUT", "/state/" + id, "[]").statusCode());
        assertFalse(Files.exists(SAVES.resolve(id + ".json")));
    }
}

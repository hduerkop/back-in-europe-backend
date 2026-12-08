package io.nw.backineurope.backend;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class TranslationServiceTest {
    @TempDir Path directory;
    ObjectMapper json = new ObjectMapper();

    @Test void generatesOncePersistsAndAllowsEditingWithoutOverwriting() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TranslationService service = new TranslationService(json, (language, source) -> {
            calls.incrementAndGet();
            return source;
        }, directory.toString());
        Map<String, String> english = service.get("en");
        assertEquals(0, calls.get());
        assertEquals(english, service.get("de"));
        assertEquals(1, calls.get());
        Path file = directory.resolve("de.json");
        var stored = json.readTree(Files.readString(file));
        ((tools.jackson.databind.node.ObjectNode) stored).put("town", "Edited town");
        Files.writeString(file, json.writeValueAsString(stored));
        assertEquals("Edited town", service.get("de").get("town"));
        assertEquals(1, calls.get());
        ((tools.jackson.databind.node.ObjectNode) stored).remove("settings");
        Files.writeString(file, json.writeValueAsString(stored));
        assertEquals("Edited town", service.get("de").get("town"));
        assertEquals(2, calls.get());
    }

    @Test void rejectsMalformedTranslationsAndUnsafeLocales() throws Exception {
        TranslationService service = new TranslationService(json, (language, source) -> "{}", directory.toString());
        assertThrows(ResponseStatusException.class, () -> service.get("de"));
        assertFalse(Files.exists(directory.resolve("de.json")));
        assertThrows(ResponseStatusException.class, () -> service.get("../de"));
        assertThrows(ResponseStatusException.class, () -> service.get("en-US-u-nu-latn"));
        assertTrue(TranslationService.validLocale("zh-Hant-TW"));
        assertTrue(TranslationService.validLocale("fil"));
    }

    @Test void rejectsEditedFilesWithBrokenPlaceholders() throws Exception {
        TranslationService service = new TranslationService(json, (language, source) -> source, directory.toString());
        service.get("de");
        Path file = directory.resolve("de.json");
        var stored = json.readTree(Files.readString(file));
        ((tools.jackson.databind.node.ObjectNode) stored).put("coins", "coins");
        Files.writeString(file, json.writeValueAsString(stored));
        assertThrows(ResponseStatusException.class, () -> service.get("de"));
    }
}

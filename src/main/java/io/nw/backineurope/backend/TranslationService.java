package io.nw.backineurope.backend;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IllformedLocaleException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.MissingResourceException;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.xml.sax.SAXException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

interface TranslationProvider {
    String translate(String language, String source);
}

@Service
class TranslationService {
    private static final Pattern PLACEHOLDER = Pattern.compile("%(?:\\d+\\$)?[a-zA-Z%]");
    private final Map<String, String> english;
    private final Path directory;
    private final ObjectMapper json;
    private final TranslationProvider provider;

    TranslationService(ObjectMapper json, TranslationProvider provider,
                       @Value("${game.translation.directory:translations}") String directory) {
        this.json = json;
        this.provider = provider;
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.english = readEnglish();
    }

    static boolean validLocale(String tag) {
        if (tag == null || tag.length() > 35 || !tag.matches("[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*")) return false;
        try {
            Locale locale = new Locale.Builder().setLanguageTag(tag).build();
            return !locale.getLanguage().isEmpty() && !locale.getISO3Language().isEmpty()
                    && locale.getExtensionKeys().isEmpty() && locale.getVariant().isEmpty();
        } catch (IllformedLocaleException | MissingResourceException e) {
            return false;
        }
    }

    synchronized Map<String, String> get(String tag) {
        if (!validLocale(tag)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        Locale locale = Locale.forLanguageTag(tag);
        if ("en".equals(locale.getLanguage())) return english;
        Path file = directory.resolve(locale.toLanguageTag() + ".json");
        Map<String, String> saved = new LinkedHashMap<>();
        try {
            if (Files.exists(file)) {
                JsonNode root = json.readTree(Files.readString(file, StandardCharsets.UTF_8));
                saved.putAll(readValues(root));
                for (String key : saved.keySet()) {
                    if (english.containsKey(key) && !validValue(english.get(key), saved.get(key)))
                        throw new IllegalArgumentException("Invalid stored translation");
                }
            }
            Map<String, String> missing = new LinkedHashMap<>();
            english.forEach((key, value) -> { if (!saved.containsKey(key)) missing.put(key, value); });
            if (!missing.isEmpty()) {
                String raw = provider.translate(locale.getDisplayName(Locale.ENGLISH), json.writeValueAsString(missing));
                Map<String, String> generated = readValues(json.readTree(raw));
                if (!generated.keySet().equals(missing.keySet()))
                    throw new IllegalArgumentException("Incorrect translated keys");
                for (String key : missing.keySet()) {
                    if (!validValue(missing.get(key), generated.get(key)))
                        throw new IllegalArgumentException("Invalid translated value");
                }
                saved.putAll(generated);
                Files.createDirectories(directory);
                Path temp = Files.createTempFile(directory, "translation-", ".tmp");
                try {
                    Files.writeString(temp, json.writerWithDefaultPrettyPrinter().writeValueAsString(saved), StandardCharsets.UTF_8);
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            return Map.copyOf(saved);
        } catch (IOException | tools.jackson.core.JacksonException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Translation unavailable", e);
        }
    }

    private static Map<String, String> readValues(JsonNode root) {
        if (root == null || !root.isObject()) throw new IllegalArgumentException("Invalid translation document");
        Map<String, String> values = new LinkedHashMap<>();
        root.properties().forEach(entry -> {
            if (!entry.getValue().isString()) throw new IllegalArgumentException("Invalid translation value");
            values.put(entry.getKey(), entry.getValue().asString());
        });
        return values;
    }

    private static boolean validValue(String original, String translated) {
        return translated != null && !translated.isBlank() && translated.length() <= 4000
                && !hasInvalidPercent(translated)
                && placeholders(original).equals(placeholders(translated));
    }

    private static boolean hasInvalidPercent(String text) {
        Matcher matcher = PLACEHOLDER.matcher(text);
        int from = 0;
        while (matcher.find()) {
            if (text.indexOf('%', from) != matcher.start()) return true;
            from = matcher.end();
        }
        return text.indexOf('%', from) >= 0;
    }

    private static List<String> placeholders(String text) {
        List<String> values = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) values.add(matcher.group());
        Collections.sort(values);
        return values;
    }

    private static Map<String, String> readEnglish() {
        try (InputStream input = TranslationService.class.getResourceAsStream("/ui_strings_en.xml")) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var nodes = factory.newDocumentBuilder().parse(input).getElementsByTagName("string");
            Map<String, String> strings = new LinkedHashMap<>();
            for (int i = 0; i < nodes.getLength(); i++) {
                var node = nodes.item(i);
                String key = node.getAttributes().getNamedItem("name").getNodeValue();
                if (!"speech_language".equals(key)) strings.put(key, node.getTextContent());
            }
            return Map.copyOf(strings);
        } catch (IOException | ParserConfigurationException | SAXException e) {
            throw new IllegalStateException("Cannot read English UI strings", e);
        }
    }
}

package io.nw.backineurope.backend;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TranslationController {
    private final TranslationService translations;
    TranslationController(TranslationService translations) { this.translations = translations; }

    @GetMapping("/translations")
    Map<String, String> translations(@RequestParam String locale) { return translations.get(locale); }
}

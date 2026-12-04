package com.lexicard.dictionary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TranslationClient {

    private static final Logger log = LoggerFactory.getLogger(TranslationClient.class);
    public static final String TRANSLATION_SOURCE = "Google";

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final int timeoutMs;
    private final String userAgent;
    private final Map<String, Optional<String>> cache = new ConcurrentHashMap<>();

    public TranslationClient(
            ObjectMapper objectMapper,
            @Value("${translation.timeout-ms:6500}") int timeoutMs,
            @Value("${dictionary.user-agent:Mozilla/5.0}") String userAgent
    ) {
        this.objectMapper = objectMapper;
        this.timeoutMs = timeoutMs;
        this.userAgent = userAgent;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
    }

    /**
     * Translates the complete sentence rather than an isolated headword. This keeps
     * pronouns, negation and the word sense carried by the sentence context intact.
     */
    public Optional<String> translateToRussian(String englishText) {
        if (englishText == null || englishText.isBlank()) {
            return Optional.empty();
        }
        String text = englishText.trim();
        Optional<String> cached = cache.get(text);
        if (cached != null) {
            return cached;
        }
        Optional<String> translated = requestTranslation(text);
        translated.ifPresent(value -> cache.put(text, Optional.of(value)));
        return translated;
    }

    private Optional<String> requestTranslation(String text) {
        try {
            String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=ru&dt=t&q="
                    + URLEncoder.encode(text, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("User-Agent", userAgent)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            JsonNode segments = root.path(0);
            if (!segments.isArray()) {
                return Optional.empty();
            }
            StringBuilder translation = new StringBuilder();
            for (JsonNode segment : segments) {
                String part = segment.path(0).asText("");
                if (!part.isBlank()) {
                    translation.append(part);
                }
            }
            String result = translation.toString().replaceAll("\\s+", " ").trim();
            return result.isEmpty() ? Optional.empty() : Optional.of(result);
        } catch (Exception e) {
            log.debug("Example translation failed: {}", e.getMessage());
            return Optional.empty();
        }
    }
}

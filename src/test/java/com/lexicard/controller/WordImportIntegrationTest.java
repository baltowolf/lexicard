package com.lexicard.controller;

import com.lexicard.dictionary.DictionaryClient;
import com.lexicard.dictionary.DictionaryModels.AggregatedLookup;
import com.lexicard.dictionary.DictionaryModels.RankedSense;
import com.lexicard.dictionary.TranslationClient;
import com.lexicard.model.WordEntity;
import com.lexicard.model.WordSenseEntity;
import com.lexicard.repository.WordRepository;
import com.lexicard.repository.WordSenseRepository;
import com.lexicard.service.WordService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class WordImportIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DictionaryClient dictionaryClient;

    @MockitoBean
    private TranslationClient translationClient;

    @Autowired
    private WordRepository wordRepository;

    @Autowired
    private WordService wordService;

    @Autowired
    private WordSenseRepository senseRepository;

    @Test
    void importsPhrasesAndSentencesAndSkipsDuplicates() throws Exception {
        String body = """
                {"items":[
                  {"text":"Someone was weeping in the cemetery.","translation":"На кладбище кто-то плакал.","lang":"en-ru"},
                  {"text":"cemetery","translation":"кладбище","lang":"en-ru"},
                  {"text":"верность","translation":"fidelity","lang":"ru-en"},
                  {"text":"Someone was weeping in the cemetery.","translation":"На кладбище кто-то плакал.","lang":"en-ru"}
                ]}
                """;

        mockMvc.perform(post("/api/words/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.imported").value(3))
                .andExpect(jsonPath("$.duplicates").value(1))
                .andExpect(jsonPath("$.skipped").value(0));

        // Saved translation of a sentence is searchable and becomes the only sense.
        mockMvc.perform(get("/api/words").param("q", "На кладбище"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].headword").value("Someone was weeping in the cemetery."))
                .andExpect(jsonPath("$[0].phrase").value(true))
                .andExpect(jsonPath("$[0].sources[0]").value("Yandex"))
                .andExpect(jsonPath("$[0].senses[0].definition").value("На кладбище кто-то плакал."))
                .andExpect(jsonPath("$[0].senses[0].source").value("Yandex"))
                .andExpect(jsonPath("$[0].senses[0].examples[0].text").value("Someone was weeping in the cemetery."))
                .andExpect(jsonPath("$[0].senses[0].examples[0].translation").value("На кладбище кто-то плакал."));

        // ru-en records use the translation side as the English headword.
        mockMvc.perform(get("/api/words").param("q", "fidelity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].headword").value("fidelity"))
                .andExpect(jsonPath("$[0].note").value("верность"))
                .andExpect(jsonPath("$[0].senses[0].definition").value("верность"));
    }

    @Test
    void extractsRareWordAsSeparateLinkedCardAndTranslatesItsExamples() throws Exception {
        mockMvc.perform(post("/api/words/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"text":"Someone was weeping in the cemetery.","translation":"На кладбище кто-то плакал.","lang":"en-ru"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1));

        when(dictionaryClient.fetchFrequencies(anyCollection())).thenAnswer(invocation -> {
            Map<String, Double> result = new LinkedHashMap<>();
            for (String term : invocation.<java.util.Collection<String>>getArgument(0)) {
                result.put(term, switch (term) {
                    case "weep" -> 3.014342;
                    case "cemetery" -> 7.761667;
                    default -> 10_000.0;
                });
            }
            return result;
        });
        AggregatedLookup weepLookup = new AggregatedLookup(
                "weep", false, null, null, null, null, "C1", List.of("Oxford"),
                List.of(), List.of("cry"), List.of(), List.of(
                new RankedSense("verb", "C1", null, "to cry", List.of("She was weeping."),
                        "Oxford", 80, List.of("cry"), List.of("laugh"))),
                List.of(), List.of("laugh"));
        when(dictionaryClient.lookupExact("weep")).thenReturn(Optional.of(weepLookup));
        when(translationClient.translateToRussian("She was weeping."))
                .thenReturn(Optional.of("Она плакала."));

        WordEntity source = wordRepository.findByHeadwordIgnoreCase("Someone was weeping in the cemetery.")
                .orElseThrow();
        assertThat(wordRepository.findIdsForEnrichment(
                Instant.now().plusSeconds(1), PageRequest.of(0, 10))).contains(source.getId());
        wordService.enrichCard(source.getId());
        wordService.enrichCard(source.getId()); // Idempotent: no second extracted card or relation.

        WordEntity extracted = wordRepository.findByHeadwordIgnoreCase("weep").orElseThrow();
        wordService.enrichCard(extracted.getId());

        mockMvc.perform(get("/api/words/" + source.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrichmentStatus").value("DONE"))
                .andExpect(jsonPath("$.senses[0].definition").value("На кладбище кто-то плакал."))
                .andExpect(jsonPath("$.relations.length()").value(1))
                .andExpect(jsonPath("$.relations[0].relationType").value("EXTRACTED"))
                .andExpect(jsonPath("$.relations[0].relatedWord").value("weep"));

        mockMvc.perform(get("/api/words/" + extracted.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headword").value("weep"))
                .andExpect(jsonPath("$.extractedFrom.id").value(source.getId()))
                .andExpect(jsonPath("$.antonyms[0]").value("laugh"))
                .andExpect(jsonPath("$.senses[0].synonyms[0]").value("cry"))
                .andExpect(jsonPath("$.senses[0].antonyms[0]").value("laugh"))
                .andExpect(jsonPath("$.senses[0].examples[0].text").value("She was weeping."))
                .andExpect(jsonPath("$.senses[0].examples[0].translation").value("Она плакала."));
    }

    @Test
    void translatesLegacyStringExamplesWithoutReplacingDictionaryContent() throws Exception {
        WordEntity word = new WordEntity();
        word.setHeadword("legacy");
        word.setSourcesJson("[\"Oxford\"]");
        word.setDictionaryEnrichedAt(Instant.now());
        WordEntity saved = wordRepository.save(word);

        WordSenseEntity sense = new WordSenseEntity();
        sense.setWord(saved);
        sense.setSortOrder(1);
        sense.setPartOfSpeech("noun");
        sense.setDefinition("something left by earlier generations");
        sense.setExamplesJson("[\"The legacy was preserved.\"]");
        sense.setSource("Oxford");
        senseRepository.save(sense);
        when(translationClient.translateToRussian("The legacy was preserved."))
                .thenReturn(Optional.of("Наследие было сохранено."));

        wordService.enrichCard(saved.getId());

        mockMvc.perform(get("/api/words/" + saved.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrichmentStatus").value("DONE"))
                .andExpect(jsonPath("$.senses[0].definition").value("something left by earlier generations"))
                .andExpect(jsonPath("$.senses[0].examples[0].text").value("The legacy was preserved."))
                .andExpect(jsonPath("$.senses[0].examples[0].translation").value("Наследие было сохранено."));
    }
}

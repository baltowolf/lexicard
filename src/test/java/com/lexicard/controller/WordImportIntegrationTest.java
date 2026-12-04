package com.lexicard.controller;

import com.lexicard.dictionary.DictionaryClient;
import com.lexicard.dictionary.DictionaryModels.AggregatedLookup;
import com.lexicard.dictionary.DictionaryModels.ParsedRelated;
import com.lexicard.dictionary.DictionaryModels.RankedSense;
import com.lexicard.dictionary.TranslationClient;
import com.lexicard.model.EnrichmentStatus;
import com.lexicard.model.WordEntity;
import com.lexicard.model.WordRelationEntity;
import com.lexicard.model.WordSenseEntity;
import com.lexicard.repository.WordRelationRepository;
import com.lexicard.repository.WordRepository;
import com.lexicard.repository.WordSenseRepository;
import com.lexicard.service.WordService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    @Autowired
    private WordRelationRepository relationRepository;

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
                .andExpect(jsonPath("$.imported").value(2))
                .andExpect(jsonPath("$.duplicates").value(2))
                .andExpect(jsonPath("$.skipped").value(0));

        // A sentence becomes an example on the hard-word card; the sentence card is not created.
        mockMvc.perform(get("/api/words").param("q", "На кладбище"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].headword").value("cemetery"))
                .andExpect(jsonPath("$[0].phrase").value(false))
                .andExpect(jsonPath("$[0].sources[0]").value("Extraction"))
                .andExpect(jsonPath("$[0].senses[0].source").value("Extraction"))
                .andExpect(jsonPath("$[0].senses[0].examples[0].text").value("Someone was weeping in the cemetery."))
                .andExpect(jsonPath("$[0].senses[0].examples[0].translation").value("На кладбище кто-то плакал."));

        assertThat(wordRepository.findByHeadwordIgnoreCase("Someone was weeping in the cemetery.")).isEmpty();

        // ru-en records use the translation side as the English headword.
        mockMvc.perform(get("/api/words").param("q", "fidelity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].headword").value("fidelity"))
                .andExpect(jsonPath("$[0].note").value("верность"))
                .andExpect(jsonPath("$[0].senses[0].definition").value("верность"));
    }

    @Test
    void normalizesImportedPhrasesBeforeDuplicateCheck() throws Exception {
        mockMvc.perform(post("/api/words/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[
                                  {"text":"gave up","translation":"сдался","lang":"en-ru"},
                                  {"text":"give up","translation":"сдаться","lang":"en-ru"}
                                ]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.duplicates").value(1));

        mockMvc.perform(get("/api/words").param("q", "give up"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].headword").value("give up"))
                .andExpect(jsonPath("$[0].originalInput").value("gave up"));
    }

    @Test
    void importsSentenceAsExampleOnHardWordCardAndKeepsItAfterEnrichment() throws Exception {
        mockMvc.perform(post("/api/words/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"text":"Someone was weeping in the cemetery.","translation":"На кладбище кто-то плакал.","lang":"en-ru"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1));

        assertThat(wordRepository.findByHeadwordIgnoreCase("Someone was weeping in the cemetery.")).isEmpty();
        WordEntity card = wordRepository.findByHeadwordIgnoreCase("cemetery").orElseThrow();
        assertThat(card.getExtractedFromId()).isNull();
        assertThat(senseRepository.findByWordIdOrderBySortOrderAsc(card.getId()))
                .singleElement()
                .satisfies(sense -> {
                    assertThat(sense.getDefinition()).isEqualTo("Значение уточняется по словарям");
                    assertThat(sense.getExamplesJson()).contains("На кладбище кто-то плакал.");
                });

        AggregatedLookup cemeteryLookup = new AggregatedLookup(
                "cemetery", false, null, null, null, null, "B1", List.of("Cambridge"),
                List.of(), List.of(), List.of(), List.of(
                new RankedSense("noun", "B1", null, "an area of ground where dead people are buried",
                        List.of(), "Cambridge", 80)),
                List.of(), List.of());
        when(dictionaryClient.lookupExact("cemetery")).thenReturn(Optional.of(cemeteryLookup));

        wordService.enrichCard(card.getId());

        mockMvc.perform(get("/api/words/" + card.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrichmentStatus").value("DONE"))
                .andExpect(jsonPath("$.senses.length()").value(1))
                .andExpect(jsonPath("$.senses[0].source").value("Cambridge"))
                .andExpect(jsonPath("$.senses[0].definition")
                        .value("an area of ground where dead people are buried"))
                .andExpect(jsonPath("$.senses[0].examples[0].text")
                        .value("Someone was weeping in the cemetery."))
                .andExpect(jsonPath("$.senses[0].examples[0].translation")
                        .value("На кладбище кто-то плакал."));
    }

    @Test
    void sentenceImportReusesExistingHardWordCard() throws Exception {
        WordEntity ally = new WordEntity();
        ally.setHeadword("ally");
        ally = wordRepository.save(ally);
        WordSenseEntity allySense = new WordSenseEntity();
        allySense.setWord(ally);
        allySense.setSortOrder(1);
        allySense.setDefinition("a person who helps and supports someone");
        allySense.setSource("Cambridge");
        senseRepository.save(allySense);

        mockMvc.perform(post("/api/words/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"text":"You've become an ally.","translation":"Ты стал моим союзником.","lang":"en-ru"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1));

        assertThat(wordRepository.findByHeadwordIgnoreCase("become")).isEmpty();
        mockMvc.perform(get("/api/words/" + ally.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].examples[0].text").value("You've become an ally."))
                .andExpect(jsonPath("$.senses[0].examples[0].translation").value("Ты стал моим союзником."));
    }

    @Test
    void consolidatesLegacySentenceCardIntoHardWordExample() {
        WordEntity target = new WordEntity();
        target.setHeadword("cemetery");
        target.setSourcesJson("[\"Cambridge\"]");
        target = wordRepository.save(target);
        WordSenseEntity targetSense = new WordSenseEntity();
        targetSense.setWord(target);
        targetSense.setSortOrder(1);
        targetSense.setDefinition("an area of ground where dead people are buried");
        targetSense.setSource("Cambridge");
        senseRepository.save(targetSense);

        WordEntity source = new WordEntity();
        source.setHeadword("Someone was weeping in the cemetery.");
        source.setYandexImport(true);
        source.setSourcesJson("[\"Yandex\"]");
        source = wordRepository.save(source);
        WordSenseEntity sourceSense = new WordSenseEntity();
        sourceSense.setWord(source);
        sourceSense.setSortOrder(1);
        sourceSense.setDefinition("На кладбище кто-то плакал.");
        sourceSense.setSource("Yandex");
        senseRepository.save(sourceSense);
        WordRelationEntity relation = new WordRelationEntity();
        relation.setWord(source);
        relation.setRelatedWord("cemetery");
        relation.setRelationType("EXTRACTED");
        relation.setExample(source.getHeadword());
        relation.setExampleTranslation("На кладбище кто-то плакал.");
        relationRepository.save(relation);

        int processed = wordService.consolidateSentenceCards();

        assertThat(processed).isEqualTo(1);
        assertThat(wordRepository.findByHeadwordIgnoreCase(source.getHeadword())).isEmpty();
        assertThat(senseRepository.findByWordIdOrderBySortOrderAsc(target.getId()))
                .singleElement()
                .satisfies(sense -> {
                    assertThat(sense.getExamplesJson()).contains("Someone was weeping in the cemetery.");
                    assertThat(sense.getExamplesJson()).contains("На кладбище кто-то плакал.");
                });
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

    @Test
    void emptyDictionaryLookupIsRetryableAndDoesNotEraseExistingSense() {
        WordEntity word = new WordEntity();
        word.setHeadword("legacy-empty");
        word.setSourcesJson("[\"Oxford\"]");
        WordEntity saved = wordRepository.save(word);
        WordSenseEntity sense = new WordSenseEntity();
        sense.setWord(saved);
        sense.setSortOrder(1);
        sense.setDefinition("existing definition");
        sense.setSource("Oxford");
        senseRepository.save(sense);
        when(dictionaryClient.lookupExact("legacy-empty")).thenReturn(Optional.empty());

        wordService.enrichCard(saved.getId());

        WordEntity refreshed = wordRepository.findById(saved.getId()).orElseThrow();
        assertThat(refreshed.getEnrichmentStatus()).isEqualTo(EnrichmentStatus.FAILED);
        assertThat(refreshed.getEnrichmentAttempts()).isEqualTo(1);
        assertThat(refreshed.getDictionaryEnrichedAt()).isNull();
        assertThat(senseRepository.findByWordIdOrderBySortOrderAsc(saved.getId()))
                .extracting(WordSenseEntity::getDefinition)
                .containsExactly("existing definition");
    }

    @Test
    void partialLookupMergesContentAndKeepsExistingSenseIdsAndRelations() {
        WordEntity word = new WordEntity();
        word.setHeadword("merge-word");
        word.setSourcesJson("[\"Oxford\"]");
        WordEntity saved = wordRepository.save(word);
        WordSenseEntity oldSense = new WordSenseEntity();
        oldSense.setWord(saved);
        oldSense.setSortOrder(1);
        oldSense.setDefinition("old sense");
        oldSense.setSynonymsJson("[\"old-synonym\"]");
        oldSense.setSource("Oxford");
        oldSense = senseRepository.save(oldSense);
        WordRelationEntity oldRelation = new WordRelationEntity();
        oldRelation.setWord(saved);
        oldRelation.setRelatedWord("old-family");
        oldRelation.setRelationType("DERIVATION");
        relationRepository.save(oldRelation);

        AggregatedLookup lookup = new AggregatedLookup(
                "merge-word", false, null, null, null, null, null, List.of("Cambridge"),
                List.of(), List.of(), List.of(),
                List.of(new RankedSense("noun", null, null, "new sense", List.of(), "Cambridge", 50)),
                List.of(new ParsedRelated("new-family", "noun", "DERIVATION", null, null, 1)),
                List.of());
        when(dictionaryClient.lookupExact("merge-word")).thenReturn(Optional.of(lookup));

        wordService.enrichCard(saved.getId());

        List<WordSenseEntity> senses = senseRepository.findByWordIdOrderBySortOrderAsc(saved.getId());
        assertThat(senses).hasSize(1);
        assertThat(senses.get(0).getDefinition()).isEqualTo("new sense");
        assertThat(senses.get(0).getSource()).isEqualTo("Cambridge");
        assertThat(relationRepository.findByWordIdOrderByFrequencyDescIdAsc(saved.getId()))
                .extracting(WordRelationEntity::getRelatedWord)
                .containsExactlyInAnyOrder("old-family", "new-family");
        assertThat(wordRepository.findById(saved.getId()).orElseThrow().getEnrichmentStatus())
                .isEqualTo(EnrichmentStatus.DONE);
    }

    @Test
    void normalizedHeadwordIsCaseInsensitivelyUniqueInDatabase() {
        WordEntity first = new WordEntity();
        first.setHeadword("CaseWord");
        wordRepository.saveAndFlush(first);

        WordEntity duplicate = new WordEntity();
        duplicate.setHeadword("caseword");
        assertThatThrownBy(() -> wordRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}

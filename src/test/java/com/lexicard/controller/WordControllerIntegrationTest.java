package com.lexicard.controller;

import com.lexicard.dictionary.DictionaryClient;
import com.lexicard.dictionary.DictionaryModels.*;
import com.lexicard.dictionary.TranslationClient;
import com.lexicard.dto.LexicardDtos.IdiomDto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class WordControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DictionaryClient dictionaryClient;

    @MockitoBean
    private TranslationClient translationClient;

    @Test
    void addsWordWithWordFamilyAndPrioritizesForgottenWordsInReview() throws Exception {
        AggregatedLookup reasonLookup = new AggregatedLookup(
                "reason",
                false,
                "/ˈriːzn/",
                "/ˈriːzn/",
                null,
                null,
                "A1",
                List.of("Oxford", "Cambridge"),
                List.of("good reason"),
                List.of("cause", "motive"),
                List.of(new IdiomDto("by reason of", "because of", "He was excused by reason of his age.")),
                List.of(new RankedSense("noun", "A1", "[C]", "a cause or explanation",
                        List.of("She gave no reason."), "Oxford", 80,
                        List.of("cause", "motive"), List.of("effect"))),
                List.of(new ParsedRelated("reasonable", "adjective", "DERIVATION",
                        "fair and sensible", "a reasonable price", 30.1)),
                List.of("effect")
        );

        AggregatedLookup giveUpLookup = new AggregatedLookup(
                "give up",
                true,
                "/ɡɪv ʌp/",
                "/ɡɪv ʌp/",
                null,
                null,
                "B1",
                List.of("Cambridge"),
                List.of(),
                List.of("quit"),
                List.of(),
                List.of(new RankedSense("phrasal verb", "B1", null, "to stop trying",
                        List.of("Never give up!"), "Cambridge", 76)),
                List.of()
        );

        when(dictionaryClient.lookup("reasons")).thenReturn(Optional.of(reasonLookup));
        when(dictionaryClient.lookup("give up")).thenReturn(Optional.of(giveUpLookup));
        when(dictionaryClient.lookup("look forward for")).thenReturn(Optional.empty());
        when(dictionaryClient.findSimilarSuggestions("look forward for")).thenReturn(List.of("look forward to"));

        // 1. Add inflected word -> normalized to "reason" with word family
        String reasonRes = mockMvc.perform(post("/api/words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"reasons\",\"force\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(jsonPath("$.card.headword").value("reason"))
                .andExpect(jsonPath("$.card.antonyms[0]").value("effect"))
                .andExpect(jsonPath("$.card.senses[0].synonyms[0]").value("cause"))
                .andExpect(jsonPath("$.card.senses[0].antonyms[0]").value("effect"))
                .andExpect(jsonPath("$.card.relations[0].relatedWord").value("reasonable"))
                .andReturn().getResponse().getContentAsString();

        var reasonJson = new com.fasterxml.jackson.databind.ObjectMapper().readTree(reasonRes).path("card");
        long reasonId = reasonJson.path("id").asLong();
        long reasonSenseId = reasonJson.path("senses").get(0).path("id").asLong();

        when(translationClient.translateToRussian("She gave no reason."))
                .thenReturn(Optional.of("Она не объяснила причины."));
        mockMvc.perform(post("/api/words/" + reasonId + "/example-translation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"senseId\":" + reasonSenseId + ",\"exampleIndex\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("She gave no reason."))
                .andExpect(jsonPath("$.translation").value("Она не объяснила причины."));
        mockMvc.perform(get("/api/words/" + reasonId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].examples[0].translation").value("Она не объяснила причины."));

        long relationId = reasonJson.path("relations").get(0).path("id").asLong();
        when(translationClient.translateToRussian("a reasonable price"))
                .thenReturn(Optional.of("разумная цена"));
        mockMvc.perform(post("/api/words/" + reasonId + "/example-translation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"relationId\":" + relationId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("разумная цена"));

        when(translationClient.translateToRussian("He was excused by reason of his age."))
                .thenReturn(Optional.of("Его освободили по возрасту."));
        mockMvc.perform(post("/api/words/" + reasonId + "/example-translation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idiomIndex\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("Его освободили по возрасту."));
        mockMvc.perform(get("/api/words/" + reasonId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.relations[0].exampleTranslation").value("разумная цена"))
                .andExpect(jsonPath("$.idioms[0].exampleTranslation").value("Его освободили по возрасту."));

        // 2. Add phrasal verb
        String giveUpRes = mockMvc.perform(post("/api/words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"give up\",\"force\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(jsonPath("$.card.headword").value("give up"))
                .andReturn().getResponse().getContentAsString();

        long giveUpId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(giveUpRes).path("card").path("id").asLong();

        // 3. Phrase without exact match returns similar suggestions
        mockMvc.perform(post("/api/words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"look forward for\",\"force\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.suggestions[0]").value("look forward to"));

        // 4. Rate "give up" GOOD and "reason" FORGOT -> "reason" must be prioritized next
        mockMvc.perform(post("/api/review/" + giveUpId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"GOOD\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/review/" + reasonId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"FORGOT\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/review/next"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueNow").value(true))
                .andExpect(jsonPath("$.card.headword").value("reason"));
    }
}

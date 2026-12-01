package com.lexicard.controller;

import com.lexicard.dictionary.DictionaryClient;
import com.lexicard.dictionary.DictionaryModels.*;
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
                List.of(),
                List.of(new RankedSense("noun", "A1", "[C]", "a cause or explanation",
                        List.of("She gave no reason."), "Oxford", 80)),
                List.of(new ParsedRelated("reasonable", "adjective", "DERIVATION",
                        "fair and sensible", "a reasonable price", 30.1))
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
                .andExpect(jsonPath("$.card.relations[0].relatedWord").value("reasonable"))
                .andReturn().getResponse().getContentAsString();

        long reasonId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(reasonRes).path("card").path("id").asLong();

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

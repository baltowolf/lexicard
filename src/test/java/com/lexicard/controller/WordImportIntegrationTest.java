package com.lexicard.controller;

import com.lexicard.dictionary.DictionaryClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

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
                .andExpect(jsonPath("$[0].senses[0].source").value("Yandex"));

        // ru-en records use the translation side as the English headword.
        mockMvc.perform(get("/api/words").param("q", "fidelity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].headword").value("fidelity"))
                .andExpect(jsonPath("$[0].note").value("верность"))
                .andExpect(jsonPath("$[0].senses[0].definition").value("верность"));
    }
}

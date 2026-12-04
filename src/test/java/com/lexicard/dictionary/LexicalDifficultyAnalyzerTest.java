package com.lexicard.dictionary;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LexicalDifficultyAnalyzerTest {

    private final DictionaryClient dictionaryClient = mock(DictionaryClient.class);
    private final LexicalDifficultyAnalyzer analyzer = new LexicalDifficultyAnalyzer(
            new WordNormalizer(), dictionaryClient);

    @Test
    void selectsRarestDictionaryWordInsteadOfFunctionWords() {
        stubFrequencies(Map.of("weep", 3.014342, "cemetery", 7.761667));

        Optional<String> result = analyzer.findHardestExpression(
                "Someone was weeping in the cemetery.",
                "Someone was weeping in the cemetery.",
                List.of("cemetery")
        );

        assertThat(result).contains("weep");
    }

    @Test
    void recognizesRareShortExpressionFromContext() {
        stubFrequencies(Map.of(
                "guilty plea", 0.4,
                "allegation", 5.0,
                "initially", 30.0,
                "deny", 40.0,
                "submit", 35.0,
                "april", 100.0
        ));

        Optional<String> result = analyzer.findHardestExpression(
                "While he initially denied the allegations, he submitted a guilty plea in April.",
                "While he initially denied the allegations, he submitted a guilty plea in April.",
                List.of()
        );

        assertThat(result).contains("guilty plea");
    }

    @Test
    void prefersExistingMultiwordExpressionAlreadyImportedFromYandex() {
        stubFrequencies(Map.of("make a go of it", 5.0, "sure", 100.0));

        Optional<String> result = analyzer.findHardestExpression(
                "I'm sure he's going to make a go of it.",
                "I'm sure he's going to make a go of it.",
                List.of("make a go of it")
        );

        assertThat(result).contains("make a go of it");
    }

    @Test
    void singleWordAlreadyIsTheDesiredCard() {
        assertThat(analyzer.findHardestExpression("fidelity", "fidelity", List.of())).isEmpty();
    }

    private void stubFrequencies(Map<String, Double> known) {
        when(dictionaryClient.fetchFrequencies(anyCollection())).thenAnswer(invocation -> {
            Map<String, Double> result = new LinkedHashMap<>();
            for (String term : invocation.<java.util.Collection<String>>getArgument(0)) {
                result.put(term, known.getOrDefault(term, 10_000.0));
            }
            return result;
        });
    }
}

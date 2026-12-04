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
    void usesCorrectLemmaForRegularPastForm() {
        stubFrequencies(Map.of("increase", 4.0));

        assertThat(analyzer.findHardestExpression("It increased.", "It increased.", List.of()))
                .contains("increase");
    }

    @Test
    void recognizesShortPrepositionalIdiom() {
        stubFrequencies(Map.of("in vain", 0.5, "vain", 2.0, "try", 50.0));

        assertThat(analyzer.findHardestExpression("He tried in vain.", "He tried in vain.", List.of()))
                .contains("in vain");
    }

    @Test
    void doesNotCreateDuplicatePhrasalVerbOrContiguousSubphrase() {
        assertThat(analyzer.findHardestExpression("gave up", "give up", List.of("give up")))
                .isEmpty();

        stubFrequencies(Map.of("care", 20.0, "take", 100.0, "take care", 30.0));
        assertThat(analyzer.findHardestExpression("take care of", "take care of", List.of("take care of")))
                .contains("care");
    }

    @Test
    void rejectsClausesAndOverlySimpleKnowAsExpressions() {
        stubFrequencies(Map.of("obstacle", 3.0, "change", 50.0, "love", 60.0));

        assertThat(analyzer.findHardestExpression(
                "There was some obstacle.", "There was some obstacle.", List.of()))
                .contains("obstacle");
        assertThat(analyzer.findHardestExpression(
                "Love can't change", "Love can't change", List.of()))
                .isNotEqualTo(Optional.of("love can't change"));
        assertThat(analyzer.findHardestExpression("You know", "You know", List.of()))
                .isEmpty();
    }

    @Test
    void doesNotExtractClauseFragmentInsteadOfRareWord() {
        stubFrequencies(Map.of("reluctant", 5.0, "leave", 80.0, "time", 500.0, "good", 900.0));

        assertThat(analyzer.findHardestExpression(
                "I was having such a good time I was reluctant to leave.",
                "I was having such a good time I was reluctant to leave.",
                List.of()))
                .contains("reluctant")
                .isNotEqualTo(Optional.of("time i was reluctant"));
    }

    @Test
    void doesNotTreatVerbWithAdverbAsPhrasalVerb() {
        stubFrequencies(Map.of("reluctant", 5.0, "openly", 20.0, "talk", 100.0, "children", 100.0));

        assertThat(analyzer.findHardestExpression(
                "Many parents feel reluctant to talk openly with their children.",
                "Many parents feel reluctant to talk openly with their children.",
                List.of()))
                .contains("reluctant")
                .isNotEqualTo(Optional.of("talk openly with"));
    }

    @Test
    void prefersRealSurfaceAdjectiveOverZeroFrequencyLemma() {
        stubFrequencies(Map.of(
                "unfaze", 0.0, "unfazed", 0.119149, "sudden", 24.634035,
                "success", 77.051738, "fame", 10.047409));

        assertThat(analyzer.findHardestExpressionCandidates(
                "She seems unfazed by her sudden success and fame.",
                "She seems unfazed by her sudden success and fame.",
                List.of()))
                .startsWith("unfazed");
    }

    @Test
    void ignoresVeryCommonWordWhenRareAlternativeExists() {
        stubFrequencies(Map.of("become", 214.85, "ally", 5.5));

        assertThat(analyzer.findHardestExpression(
                "You've become an ally.", "You've become an ally.", List.of()))
                .contains("ally");
    }

    @Test
    void ignoresWordsWithZeroCorpusFrequency() {
        stubFrequencies(Map.of("unfaze", 0.0, "success", 50.0, "fame", 30.0));

        assertThat(analyzer.findHardestExpression(
                "She seems unfazed by her sudden success and fame.",
                "She seems unfazed by her sudden success and fame.",
                List.of()))
                .isPresent()
                .isNotEqualTo(Optional.of("unfaze"));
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

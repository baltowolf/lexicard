package com.lexicard.dictionary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lexicard.dictionary.DictionaryModels.ParsedSense;
import com.lexicard.dictionary.DictionaryModels.RankedSense;
import com.lexicard.dictionary.DictionaryModels.SourceEntry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DictionaryClientLogicTest {

    private final DictionaryClient client = new DictionaryClient(
            new CambridgeOxfordParser(),
            new WordNormalizer(),
            new ObjectMapper(),
            3000,
            "test-agent"
    );

    @Test
    void detectsGenuineWordFamilyDerivativesOnly() {
        assertThat(DictionaryClient.isGenuineDerivative("reason", "reason", "reasonable")).isTrue();
        assertThat(DictionaryClient.isGenuineDerivative("reason", "reason", "unreasonable")).isTrue();
        assertThat(DictionaryClient.isGenuineDerivative("reason", "reason", "reasonably")).isTrue();
        assertThat(DictionaryClient.isGenuineDerivative("reason", "reason", "treason")).isFalse();
        assertThat(DictionaryClient.isGenuineDerivative("reason", "reason", "treasonous")).isFalse();
    }

    @Test
    void usesOnlyTheHighestPriorityDictionaryThatHasDefinitions() {
        SourceEntry cambridge = new SourceEntry();
        cambridge.sourceName = "Cambridge";
        cambridge.senses.add(new ParsedSense("noun", "B1", null, "Cambridge definition",
                List.of(), "Cambridge", 0));
        SourceEntry oxford = new SourceEntry();
        oxford.sourceName = "Oxford";
        oxford.senses.add(new ParsedSense("noun", "B2", null, "Oxford definition",
                List.of(), "Oxford", 0));
        SourceEntry emptyOxford = new SourceEntry();
        emptyOxford.sourceName = "Oxford";

        assertThat(DictionaryClient.selectPreferredEntries(List.of(emptyOxford, oxford, cambridge)))
                .containsExactly(cambridge);
        assertThat(DictionaryClient.selectPreferredEntries(List.of(emptyOxford, oxford)))
                .containsExactly(oxford);
    }

    @Test
    void ranksImportantSensesFirstWithoutDiscardingLexicalRelations() {
        SourceEntry oxford = new SourceEntry();
        oxford.sourceName = "Oxford";
        oxford.senses.add(new ParsedSense(
                "noun", "A1", "[C]", "primary cause", List.of("The main reason is cost."),
                "Oxford", 0, List.of("cause", "motive"), List.of("effect")));

        SourceEntry wiktionary = new SourceEntry();
        wiktionary.sourceName = "Wiktionary";
        wiktionary.senses.add(new ParsedSense("noun", null, null, "obscure architectural wall plate", List.of(), "Wiktionary", 5));

        List<RankedSense> ranked = client.rankAndEnsureExamples(List.of(wiktionary, oxford), List.of());

        assertThat(ranked).hasSize(2);
        assertThat(ranked.get(0).definition()).isEqualTo("primary cause");
        assertThat(ranked.get(0).examples()).containsExactly("The main reason is cost.");
        assertThat(ranked.get(0).synonyms()).containsExactly("cause", "motive");
        assertThat(ranked.get(0).antonyms()).containsExactly("effect");
    }
}

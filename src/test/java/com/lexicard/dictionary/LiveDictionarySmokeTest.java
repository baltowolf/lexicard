package com.lexicard.dictionary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lexicard.dictionary.DictionaryModels.AggregatedLookup;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("live")
class LiveDictionarySmokeTest {

    private final DictionaryClient client = new DictionaryClient(
            new CambridgeOxfordParser(),
            new WordNormalizer(),
            new ObjectMapper(),
            8000,
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    );

    @Test
    void fetchesRealWordWithExamplesAndWordFamily() {
        Optional<AggregatedLookup> res = client.lookup("reasons");
        assertThat(res).isPresent();
        AggregatedLookup data = res.get();
        System.out.println("HEADWORD: " + data.headword() + " SOURCES: " + data.sources() + " CEFR: " + data.cefrLevel());
        System.out.println("SENSES: " + data.senses().size() + " TOP: " + data.senses().get(0));
        System.out.println("RELATIONS: " + data.relations());

        assertThat(data.headword()).isEqualTo("reason");
        assertThat(data.sources()).isNotEmpty();
        assertThat(data.senses()).isNotEmpty();
        assertThat(data.senses()).anySatisfy(s -> assertThat(s.examples()).isNotEmpty());
        assertThat(data.relations()).anyMatch(r -> r.relatedWord().equals("reasonable"));
    }

    @Test
    void fetchesPhrasalVerbAndSuggestsAlternativesForMistypedPhrase() {
        Optional<AggregatedLookup> phrasal = client.lookup("gave up");
        assertThat(phrasal).isPresent();
        assertThat(phrasal.get().headword()).isEqualTo("give up");
        assertThat(phrasal.get().senses()).isNotEmpty();

        Optional<AggregatedLookup> miss = client.lookup("look forward for");
        assertThat(miss).isEmpty();
        List<String> suggestions = client.findSimilarSuggestions("look forward for");
        System.out.println("SUGGESTIONS for 'look forward for': " + suggestions);
        assertThat(suggestions).isNotEmpty();
    }
}

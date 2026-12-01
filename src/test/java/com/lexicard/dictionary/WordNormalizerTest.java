package com.lexicard.dictionary;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WordNormalizerTest {

    private final WordNormalizer normalizer = new WordNormalizer();

    @Test
    void normalizesInfinitivesAndInflections() {
        assertThat(normalizer.toBaseForm("to reason")).isEqualTo("reason");
        assertThat(normalizer.toBaseForm("went")).isEqualTo("go");
        assertThat(normalizer.toBaseForm("Running")).isEqualTo("run");
        assertThat(normalizer.toBaseForm("studied")).isEqualTo("study");
        assertThat(normalizer.toBaseForm("reasons")).isEqualTo("reason");
        assertThat(normalizer.toBaseForm("making")).isEqualTo("make");
        assertThat(normalizer.toBaseForm("gave up")).isEqualTo("give up");
        assertThat(normalizer.toBaseForm("to take off")).isEqualTo("take off");
    }

    @Test
    void preservesBaseWordsEndingInSOrIng() {
        assertThat(normalizer.toBaseForm("news")).isEqualTo("news");
        assertThat(normalizer.toBaseForm("building")).isEqualTo("building");
        assertThat(normalizer.toBaseForm("morning")).isEqualTo("morning");
        assertThat(normalizer.toBaseForm("series")).isEqualTo("series");
    }
}

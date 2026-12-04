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
    void restoresSilentEWithoutCorruptingRegularPastForms() {
        assertThat(normalizer.toBaseForm("increased")).isEqualTo("increase");
        assertThat(normalizer.toBaseForm("based")).isEqualTo("base");
        assertThat(normalizer.toBaseForm("released")).isEqualTo("release");
        assertThat(normalizer.toBaseForm("decreased")).isEqualTo("decrease");
        assertThat(normalizer.toBaseForm("surprised")).isEqualTo("surprise");
        assertThat(normalizer.toBaseForm("focused")).isEqualTo("focus");
        assertThat(normalizer.toBaseForm("passed")).isEqualTo("pass");
        assertThat(normalizer.toBaseForm("headaches")).isEqualTo("headache");
        assertThat(normalizer.toBaseForm("matches")).isEqualTo("match");
        assertThat(normalizer.toBaseForm("caches")).isEqualTo("cache");
        assertThat(normalizer.toBaseForm("called")).isEqualTo("call");
        assertThat(normalizer.toBaseForm("calling")).isEqualTo("call");
        assertThat(normalizer.toBaseForm("stopped")).isEqualTo("stop");
    }

    @Test
    void preservesBaseWordsEndingInSOrIng() {
        assertThat(normalizer.toBaseForm("news")).isEqualTo("news");
        assertThat(normalizer.toBaseForm("building")).isEqualTo("building");
        assertThat(normalizer.toBaseForm("morning")).isEqualTo("morning");
        assertThat(normalizer.toBaseForm("series")).isEqualTo("series");
    }
}

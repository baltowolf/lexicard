package com.lexicard.dictionary;

import com.lexicard.dto.LexicardDtos.IdiomDto;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class DictionaryModels {

    private DictionaryModels() {}

    public record ParsedSense(
            String partOfSpeech,
            String cefrLevel,
            String grammarInfo,
            String definition,
            List<String> examples,
            String source,
            int positionInSource,
            List<String> synonyms,
            List<String> antonyms
    ) {
        public ParsedSense(
                String partOfSpeech,
                String cefrLevel,
                String grammarInfo,
                String definition,
                List<String> examples,
                String source,
                int positionInSource
        ) {
            this(partOfSpeech, cefrLevel, grammarInfo, definition, examples, source, positionInSource, List.of(), List.of());
        }
    }

    public record ParsedRelated(
            String relatedWord,
            String partOfSpeech,
            String relationType,
            String shortDefinition,
            String example,
            double frequency
    ) {}

    public static final class SourceEntry {
        public String sourceName;
        public String resolvedHeadword;
        public String ipaUk;
        public String ipaUs;
        public String audioUkUrl;
        public String audioUsUrl;
        public List<ParsedSense> senses = new ArrayList<>();
        public Set<String> collocations = new LinkedHashSet<>();
        public Set<String> synonyms = new LinkedHashSet<>();
        public Set<String> antonyms = new LinkedHashSet<>();
        public List<IdiomDto> idioms = new ArrayList<>();
        public List<String> extraExamples = new ArrayList<>();
    }

    public record AggregatedLookup(
            String headword,
            boolean phrase,
            String ipaUk,
            String ipaUs,
            String audioUkUrl,
            String audioUsUrl,
            String cefrLevel,
            List<String> sources,
            List<String> collocations,
            List<String> synonyms,
            List<IdiomDto> idioms,
            List<RankedSense> senses,
            List<ParsedRelated> relations,
            List<String> antonyms
    ) {
        public AggregatedLookup(
                String headword,
                boolean phrase,
                String ipaUk,
                String ipaUs,
                String audioUkUrl,
                String audioUsUrl,
                String cefrLevel,
                List<String> sources,
                List<String> collocations,
                List<String> synonyms,
                List<IdiomDto> idioms,
                List<RankedSense> senses,
                List<ParsedRelated> relations
        ) {
            this(headword, phrase, ipaUk, ipaUs, audioUkUrl, audioUsUrl, cefrLevel, sources,
                    collocations, synonyms, idioms, senses, relations, List.of());
        }
    }

    public record RankedSense(
            String partOfSpeech,
            String cefrLevel,
            String grammarInfo,
            String definition,
            List<String> examples,
            String source,
            int importanceScore,
            List<String> synonyms,
            List<String> antonyms
    ) {
        public RankedSense(
                String partOfSpeech,
                String cefrLevel,
                String grammarInfo,
                String definition,
                List<String> examples,
                String source,
                int importanceScore
        ) {
            this(partOfSpeech, cefrLevel, grammarInfo, definition, examples, source, importanceScore, List.of(), List.of());
        }
    }

    public record LexicalRelations(List<String> synonyms, List<String> antonyms) {}
}

package com.lexicard.dto;

import com.lexicard.model.EnrichmentStatus;
import com.lexicard.model.ReviewRating;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class LexicardDtos {

    private LexicardDtos() {}

    public record AddWordRequest(
            @NotBlank(message = "Введите слово или словосочетание") String query,
            boolean force
    ) {}

    public record ReviewRequest(
            @NotNull(message = "Укажите оценку") ReviewRating rating
    ) {}

    public record UpdateNoteRequest(String note) {}

    public record TranslateExampleRequest(
            Long senseId,
            Long relationId,
            Integer idiomIndex,
            Integer exampleIndex
    ) {}

    public record ExampleDto(String text, String translation, String translationSource) {}

    public record ImportItem(String text, String translation, String lang) {}

    public record ImportWordsRequest(
            @NotNull(message = "Список для импорта пуст")
            @Size(max = 5000, message = "За один раз можно импортировать не более 5000 записей")
            List<ImportItem> items
    ) {}

    public record ImportWordsResponse(
            int total,
            int imported,
            int duplicates,
            int skipped
    ) {}

    public record SenseDto(
            Long id,
            int sortOrder,
            String partOfSpeech,
            String cefrLevel,
            String grammarInfo,
            String definition,
            List<ExampleDto> examples,
            String source,
            int importanceScore,
            List<String> synonyms,
            List<String> antonyms
    ) {}

    public record RelationDto(
            Long id,
            String relatedWord,
            String partOfSpeech,
            String relationType,
            String shortDefinition,
            String example,
            String exampleTranslation,
            Long existingCardId
    ) {}

    public record IdiomDto(
            String phrase,
            String definition,
            String example,
            String exampleTranslation
    ) {
        public IdiomDto(String phrase, String definition, String example) {
            this(phrase, definition, example, null);
        }
    }

    public record SourceCardDto(Long id, String headword) {}

    public record WordDto(
            Long id,
            String headword,
            String originalInput,
            boolean phrase,
            String ipaUk,
            String ipaUs,
            String audioUkUrl,
            String audioUsUrl,
            String cefrLevel,
            List<String> sources,
            List<String> collocations,
            List<String> synonyms,
            List<String> antonyms,
            List<IdiomDto> idioms,
            String note,
            int masteryScore,
            int reviewCount,
            int forgotCount,
            int intervalMinutes,
            ReviewRating lastRating,
            Instant nextReviewAt,
            Instant lastReviewedAt,
            Instant createdAt,
            List<SenseDto> senses,
            List<RelationDto> relations,
            SourceCardDto extractedFrom,
            EnrichmentStatus enrichmentStatus,
            String enrichmentError
    ) {}

    public record AddWordResponse(
            boolean created,
            boolean alreadyExists,
            String normalizedQuery,
            String message,
            WordDto card,
            List<String> suggestions
    ) {}

    public record ReviewNextResponse(
            boolean dueNow,
            long dueCount,
            long totalCount,
            WordDto card
    ) {}

    public record StatsDto(
            long total,
            long dueNow,
            long goodCount,
            long soSoCount,
            long forgotCount,
            long newCount
    ) {}
}

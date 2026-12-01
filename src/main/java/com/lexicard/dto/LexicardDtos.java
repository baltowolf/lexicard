package com.lexicard.dto;

import com.lexicard.model.ReviewRating;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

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

    public record SenseDto(
            Long id,
            int sortOrder,
            String partOfSpeech,
            String cefrLevel,
            String grammarInfo,
            String definition,
            List<String> examples,
            String source,
            int importanceScore
    ) {}

    public record RelationDto(
            Long id,
            String relatedWord,
            String partOfSpeech,
            String relationType,
            String shortDefinition,
            String example,
            Long existingCardId
    ) {}

    public record IdiomDto(
            String phrase,
            String definition,
            String example
    ) {}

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
            List<RelationDto> relations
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

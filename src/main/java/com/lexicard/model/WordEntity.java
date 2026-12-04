package com.lexicard.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Locale;

@Entity
@Table(name = "words")
public class WordEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String headword;

    @Column(name = "normalized_headword", nullable = false)
    private String normalizedHeadword;

    @Column(name = "original_input")
    private String originalInput;

    @Column(name = "is_phrase", nullable = false)
    private boolean phrase;

    @Column(name = "ipa_uk")
    private String ipaUk;

    @Column(name = "ipa_us")
    private String ipaUs;

    @Column(name = "audio_uk_url")
    private String audioUkUrl;

    @Column(name = "audio_us_url")
    private String audioUsUrl;

    @Column(name = "cefr_level")
    private String cefrLevel;

    @Column(name = "sources_json", nullable = false)
    private String sourcesJson = "[]";

    @Column(name = "collocations_json", nullable = false)
    private String collocationsJson = "[]";

    @Column(name = "synonyms_json", nullable = false)
    private String synonymsJson = "[]";

    @Column(name = "antonyms_json", nullable = false)
    private String antonymsJson = "[]";

    @Column(name = "idioms_json", nullable = false)
    private String idiomsJson = "[]";

    private String note;

    @Column(name = "mastery_score", nullable = false)
    private int masteryScore;

    @Column(name = "review_count", nullable = false)
    private int reviewCount;

    @Column(name = "forgot_count", nullable = false)
    private int forgotCount;

    @Column(name = "interval_minutes", nullable = false)
    private int intervalMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_rating")
    private ReviewRating lastRating;

    @Column(name = "next_review_at", nullable = false)
    private Instant nextReviewAt = Instant.now();

    @Column(name = "last_reviewed_at")
    private Instant lastReviewedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "yandex_import", nullable = false)
    private boolean yandexImport;

    @Column(name = "extracted_from_id")
    private Long extractedFromId;

    @Enumerated(EnumType.STRING)
    @Column(name = "enrichment_status", nullable = false)
    private EnrichmentStatus enrichmentStatus = EnrichmentStatus.PENDING;

    @Column(name = "enrichment_attempts", nullable = false)
    private int enrichmentAttempts;

    @Column(name = "enrichment_error")
    private String enrichmentError;

    @Column(name = "dictionary_enriched_at")
    private Instant dictionaryEnrichedAt;

    @Column(name = "next_enrichment_at", nullable = false)
    private Instant nextEnrichmentAt = Instant.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getHeadword() { return headword; }
    public void setHeadword(String headword) { this.headword = headword; }
    public String getOriginalInput() { return originalInput; }
    public void setOriginalInput(String originalInput) { this.originalInput = originalInput; }
    public boolean isPhrase() { return phrase; }
    public void setPhrase(boolean phrase) { this.phrase = phrase; }
    public String getIpaUk() { return ipaUk; }
    public void setIpaUk(String ipaUk) { this.ipaUk = ipaUk; }
    public String getIpaUs() { return ipaUs; }
    public void setIpaUs(String ipaUs) { this.ipaUs = ipaUs; }
    public String getAudioUkUrl() { return audioUkUrl; }
    public void setAudioUkUrl(String audioUkUrl) { this.audioUkUrl = audioUkUrl; }
    public String getAudioUsUrl() { return audioUsUrl; }
    public void setAudioUsUrl(String audioUsUrl) { this.audioUsUrl = audioUsUrl; }
    public String getCefrLevel() { return cefrLevel; }
    public void setCefrLevel(String cefrLevel) { this.cefrLevel = cefrLevel; }
    public String getSourcesJson() { return sourcesJson; }
    public void setSourcesJson(String sourcesJson) { this.sourcesJson = sourcesJson; }
    public String getCollocationsJson() { return collocationsJson; }
    public void setCollocationsJson(String collocationsJson) { this.collocationsJson = collocationsJson; }
    public String getSynonymsJson() { return synonymsJson; }
    public void setSynonymsJson(String synonymsJson) { this.synonymsJson = synonymsJson; }
    public String getAntonymsJson() { return antonymsJson; }
    public void setAntonymsJson(String antonymsJson) { this.antonymsJson = antonymsJson; }
    public String getIdiomsJson() { return idiomsJson; }
    public void setIdiomsJson(String idiomsJson) { this.idiomsJson = idiomsJson; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public int getMasteryScore() { return masteryScore; }
    public void setMasteryScore(int masteryScore) { this.masteryScore = masteryScore; }
    public int getReviewCount() { return reviewCount; }
    public void setReviewCount(int reviewCount) { this.reviewCount = reviewCount; }
    public int getForgotCount() { return forgotCount; }
    public void setForgotCount(int forgotCount) { this.forgotCount = forgotCount; }
    public int getIntervalMinutes() { return intervalMinutes; }
    public void setIntervalMinutes(int intervalMinutes) { this.intervalMinutes = intervalMinutes; }
    public ReviewRating getLastRating() { return lastRating; }
    public void setLastRating(ReviewRating lastRating) { this.lastRating = lastRating; }
    public Instant getNextReviewAt() { return nextReviewAt; }
    public void setNextReviewAt(Instant nextReviewAt) { this.nextReviewAt = nextReviewAt; }
    public Instant getLastReviewedAt() { return lastReviewedAt; }
    public void setLastReviewedAt(Instant lastReviewedAt) { this.lastReviewedAt = lastReviewedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public boolean isYandexImport() { return yandexImport; }
    public void setYandexImport(boolean yandexImport) { this.yandexImport = yandexImport; }
    public Long getExtractedFromId() { return extractedFromId; }
    public void setExtractedFromId(Long extractedFromId) { this.extractedFromId = extractedFromId; }
    public EnrichmentStatus getEnrichmentStatus() { return enrichmentStatus; }
    public void setEnrichmentStatus(EnrichmentStatus enrichmentStatus) { this.enrichmentStatus = enrichmentStatus; }
    public int getEnrichmentAttempts() { return enrichmentAttempts; }
    public void setEnrichmentAttempts(int enrichmentAttempts) { this.enrichmentAttempts = enrichmentAttempts; }
    public String getEnrichmentError() { return enrichmentError; }
    public void setEnrichmentError(String enrichmentError) { this.enrichmentError = enrichmentError; }
    public Instant getDictionaryEnrichedAt() { return dictionaryEnrichedAt; }
    public void setDictionaryEnrichedAt(Instant dictionaryEnrichedAt) { this.dictionaryEnrichedAt = dictionaryEnrichedAt; }
    public Instant getNextEnrichmentAt() { return nextEnrichmentAt; }
    public void setNextEnrichmentAt(Instant nextEnrichmentAt) { this.nextEnrichmentAt = nextEnrichmentAt; }
    public String getNormalizedHeadword() { return normalizedHeadword; }

    @PrePersist
    @PreUpdate
    void normalizeHeadword() {
        this.normalizedHeadword = headword == null ? null : headword.toLowerCase(Locale.ROOT);
    }
}

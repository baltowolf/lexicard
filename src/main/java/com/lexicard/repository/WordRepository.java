package com.lexicard.repository;

import com.lexicard.model.ReviewRating;
import com.lexicard.model.WordEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface WordRepository extends JpaRepository<WordEntity, Long> {

    Optional<WordEntity> findByHeadwordIgnoreCase(String headword);

    List<WordEntity> findAllByOrderByCreatedAtDesc();

    interface HeadwordInfo {
        Long getId();
        String getHeadword();
    }

    @Query("SELECT w.id AS id, w.headword AS headword FROM WordEntity w")
    List<HeadwordInfo> findAllHeadwordInfo();

    @Query("""
        SELECT w.id FROM WordEntity w
        WHERE w.enrichmentStatus <> com.lexicard.model.EnrichmentStatus.DONE
          AND w.nextEnrichmentAt <= :now
          AND w.enrichmentAttempts < 8
        ORDER BY w.nextEnrichmentAt ASC, w.id ASC
        """)
    List<Long> findIdsForEnrichment(@Param("now") Instant now, Pageable pageable);

    @Query("""
        SELECT w FROM WordEntity w
        WHERE LOWER(w.headword) LIKE LOWER(CONCAT('%', :q, '%'))
           OR LOWER(COALESCE(w.note, '')) LIKE LOWER(CONCAT('%', :q, '%'))
           OR EXISTS (
                SELECT 1 FROM WordSenseEntity s
                WHERE s.word = w
                  AND (LOWER(s.definition) LIKE LOWER(CONCAT('%', :q, '%'))
                       OR LOWER(s.examplesJson) LIKE LOWER(CONCAT('%', :q, '%')))
           )
        ORDER BY w.createdAt DESC
        """)
    List<WordEntity> search(@Param("q") String q);

    @Query("""
        SELECT w FROM WordEntity w
        WHERE w.nextReviewAt <= :now
        ORDER BY w.masteryScore ASC, w.forgotCount DESC, w.nextReviewAt ASC, w.id ASC
        """)
    List<WordEntity> findDueForReview(@Param("now") Instant now, Pageable pageable);

    @Query("""
        SELECT w FROM WordEntity w
        ORDER BY w.masteryScore ASC, w.forgotCount DESC, w.nextReviewAt ASC, w.id ASC
        """)
    List<WordEntity> findNextPriorityForPractice(Pageable pageable);

    long countByNextReviewAtLessThanEqual(Instant now);

    long countByLastRating(ReviewRating rating);

    long countByLastRatingIsNull();
}

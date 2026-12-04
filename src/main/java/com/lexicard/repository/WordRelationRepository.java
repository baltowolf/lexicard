package com.lexicard.repository;

import com.lexicard.model.WordRelationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WordRelationRepository extends JpaRepository<WordRelationEntity, Long> {
    List<WordRelationEntity> findByWordIdOrderByFrequencyDescIdAsc(Long wordId);
    boolean existsByWordIdAndRelationType(Long wordId, String relationType);
    Optional<WordRelationEntity> findByWordIdAndRelatedWordIgnoreCase(Long wordId, String relatedWord);
    void deleteByWordIdAndRelationType(Long wordId, String relationType);
    void deleteByRelatedWordIgnoreCaseAndRelationType(String relatedWord, String relationType);
    void deleteByWordId(Long wordId);
}

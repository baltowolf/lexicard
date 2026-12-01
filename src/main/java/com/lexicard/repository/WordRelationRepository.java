package com.lexicard.repository;

import com.lexicard.model.WordRelationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WordRelationRepository extends JpaRepository<WordRelationEntity, Long> {
    List<WordRelationEntity> findByWordIdOrderByFrequencyDescIdAsc(Long wordId);
    void deleteByWordId(Long wordId);
}

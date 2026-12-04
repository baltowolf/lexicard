package com.lexicard.repository;

import com.lexicard.model.WordSenseEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WordSenseRepository extends JpaRepository<WordSenseEntity, Long> {
    List<WordSenseEntity> findByWordIdOrderBySortOrderAsc(Long wordId);
    long countByWordId(Long wordId);
    void deleteByWordId(Long wordId);
}

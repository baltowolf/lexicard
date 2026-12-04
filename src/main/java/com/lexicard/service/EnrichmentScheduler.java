package com.lexicard.service;

import com.lexicard.repository.WordRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
@ConditionalOnProperty(name = "enrichment.enabled", havingValue = "true", matchIfMissing = true)
public class EnrichmentScheduler {

    private static final Logger log = LoggerFactory.getLogger(EnrichmentScheduler.class);

    private final WordRepository wordRepository;
    private final WordService wordService;
    private final int batchSize;
    private final ExecutorService executor;
    private boolean sentenceCardsConsolidated;

    public EnrichmentScheduler(
            WordRepository wordRepository,
            WordService wordService,
            @Value("${enrichment.concurrent-cards:3}") int concurrentCards
    ) {
        this.wordRepository = wordRepository;
        this.wordService = wordService;
        this.batchSize = Math.max(1, concurrentCards);
        this.executor = Executors.newFixedThreadPool(this.batchSize, runnable -> {
            Thread thread = new Thread(runnable, "lexicard-enrichment");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Scheduled(
            fixedDelayString = "${enrichment.poll-ms:2000}",
            initialDelayString = "${enrichment.initial-delay-ms:3000}"
    )
    public void processPendingCards() {
        if (!sentenceCardsConsolidated) {
            try {
                wordService.consolidateSentenceCards();
                sentenceCardsConsolidated = true;
            } catch (Exception e) {
                log.warn("Sentence card consolidation failed; will retry", e);
                return;
            }
        }
        List<Long> ids = wordRepository.findIdsForEnrichment(Instant.now(), PageRequest.of(0, batchSize));
        if (ids.isEmpty()) {
            return;
        }
        List<CompletableFuture<Void>> tasks = ids.stream()
                .map(id -> CompletableFuture.runAsync(() -> {
                    try {
                        wordService.enrichCard(id);
                    } catch (Exception e) {
                        log.warn("Enrichment worker could not process card {}: {}", id, e.getMessage());
                    }
                }, executor))
                .toList();
        CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).join();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}

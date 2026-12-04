package com.lexicard.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lexicard.dictionary.DictionaryClient;
import com.lexicard.dictionary.DictionaryModels.AggregatedLookup;
import com.lexicard.dictionary.DictionaryModels.ParsedRelated;
import com.lexicard.dictionary.DictionaryModels.RankedSense;
import com.lexicard.dictionary.LexicalDifficultyAnalyzer;
import com.lexicard.dictionary.TranslationClient;
import com.lexicard.dictionary.WordNormalizer;
import com.lexicard.dto.LexicardDtos.*;
import com.lexicard.model.EnrichmentStatus;
import com.lexicard.model.ReviewRating;
import com.lexicard.model.WordEntity;
import com.lexicard.model.WordRelationEntity;
import com.lexicard.model.WordSenseEntity;
import com.lexicard.repository.WordRelationRepository;
import com.lexicard.repository.WordRepository;
import com.lexicard.repository.WordSenseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class WordService {

    private static final Logger log = LoggerFactory.getLogger(WordService.class);
    private static final int MAX_HEADWORD_LENGTH = 255;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}");

    private final WordRepository wordRepository;
    private final WordSenseRepository senseRepository;
    private final WordRelationRepository relationRepository;
    private final DictionaryClient dictionaryClient;
    private final WordNormalizer normalizer;
    private final LexicalDifficultyAnalyzer difficultyAnalyzer;
    private final TranslationClient translationClient;
    private final ObjectMapper objectMapper;

    public WordService(
            WordRepository wordRepository,
            WordSenseRepository senseRepository,
            WordRelationRepository relationRepository,
            DictionaryClient dictionaryClient,
            WordNormalizer normalizer,
            LexicalDifficultyAnalyzer difficultyAnalyzer,
            TranslationClient translationClient,
            ObjectMapper objectMapper
    ) {
        this.wordRepository = wordRepository;
        this.senseRepository = senseRepository;
        this.relationRepository = relationRepository;
        this.dictionaryClient = dictionaryClient;
        this.normalizer = normalizer;
        this.difficultyAnalyzer = difficultyAnalyzer;
        this.translationClient = translationClient;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public AddWordResponse addWord(String rawQuery, boolean force) {
        String cleaned = normalizer.clean(rawQuery);
        if (cleaned.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Введите слово или словосочетание");
        }

        for (String candidate : normalizer.candidates(cleaned)) {
            Optional<WordEntity> existing = wordRepository.findByHeadwordIgnoreCase(candidate);
            if (existing.isPresent()) {
                return new AddWordResponse(
                        false, true, existing.get().getHeadword(),
                        "Карточка уже есть в вашем словаре", toDto(existing.get()), List.of()
                );
            }
        }

        Optional<AggregatedLookup> lookupOpt = dictionaryClient.lookup(cleaned);
        if (lookupOpt.isPresent()) {
            AggregatedLookup lookup = lookupOpt.get();
            Optional<WordEntity> existing = wordRepository.findByHeadwordIgnoreCase(lookup.headword());
            if (existing.isPresent()) {
                return new AddWordResponse(
                        false, true, existing.get().getHeadword(),
                        "Приведено к базовой форме «" + lookup.headword() + "» — карточка уже в словаре",
                        toDto(existing.get()), List.of()
                );
            }

            WordEntity entity = new WordEntity();
            entity.setHeadword(lookup.headword());
            entity.setOriginalInput(rawQuery.trim());
            entity.setDictionaryEnrichedAt(Instant.now());
            applyLookup(entity, lookup);
            WordEntity saved = wordRepository.save(entity);
            saveSensesAndRelations(saved, lookup, 1, Map.of());

            String msg = lookup.headword().equalsIgnoreCase(cleaned)
                    ? "Карточка добавлена; переводы примеров дополняются в фоне"
                    : "Приведено к начальной форме «" + lookup.headword() + "»; переводы примеров дополняются в фоне";

            return new AddWordResponse(true, false, saved.getHeadword(), msg, toDto(saved), List.of());
        }

        if (force) {
            String headword = normalizer.toBaseForm(cleaned);
            WordEntity entity = new WordEntity();
            entity.setHeadword(headword);
            entity.setOriginalInput(rawQuery.trim());
            entity.setPhrase(normalizer.isPhrase(headword));
            entity.setSourcesJson(writeJson(List.of("Custom")));
            WordEntity saved = wordRepository.save(entity);

            WordSenseEntity sense = new WordSenseEntity();
            sense.setWord(saved);
            sense.setSortOrder(1);
            sense.setPartOfSpeech(entity.isPhrase() ? "phrase" : "word");
            sense.setDefinition("Пользовательская карточка (без совпадений в открытых словарях)");
            sense.setExamplesJson(writeJson(List.of()));
            sense.setSource("Custom");
            sense.setImportanceScore(1);
            senseRepository.save(sense);

            return new AddWordResponse(true, false, headword, "Добавлено как своя карточка; идёт фоновое обогащение", toDto(saved), List.of());
        }

        List<String> suggestions = dictionaryClient.findSimilarSuggestions(cleaned);
        return new AddWordResponse(
                false,
                false,
                normalizer.toBaseForm(cleaned),
                suggestions.isEmpty()
                        ? "Совпадений в словарях не найдено"
                        : "Точных совпадений не найдено. Выберите похожий вариант:",
                null,
                suggestions
        );
    }

    @Transactional
    public ImportWordsResponse importWords(List<ImportItem> items) {
        int imported = 0;
        int duplicates = 0;
        int skipped = 0;
        Set<String> seen = new HashSet<>();

        for (ImportItem item : items) {
            boolean reverse = item.lang() != null && item.lang().toLowerCase(Locale.ROOT).startsWith("ru-");
            String english = collapseSpaces(reverse ? item.translation() : item.text());
            String russian = collapseSpaces(reverse ? item.text() : item.translation());

            if (english.isBlank() || english.length() > MAX_HEADWORD_LENGTH) {
                skipped++;
                continue;
            }
            if (!seen.add(english.toLowerCase(Locale.ROOT))) {
                duplicates++;
                continue;
            }

            boolean singleWord = !english.contains(" ");
            String headword = singleWord ? normalizer.clean(english) : english;
            if (headword.isBlank() || headword.length() > MAX_HEADWORD_LENGTH) {
                skipped++;
                continue;
            }

            if (wordRepository.findByHeadwordIgnoreCase(headword).isPresent()) {
                duplicates++;
                continue;
            }

            WordEntity entity = new WordEntity();
            entity.setHeadword(headword);
            entity.setOriginalInput(english);
            entity.setPhrase(headword.contains(" "));
            entity.setYandexImport(true);
            entity.setSourcesJson(writeJson(List.of("Yandex")));
            if (!entity.isPhrase()) {
                entity.setNote(russian.isBlank() ? null : russian);
            }
            WordEntity saved = wordRepository.save(entity);

            WordSenseEntity sense = new WordSenseEntity();
            sense.setWord(saved);
            sense.setSortOrder(1);
            sense.setPartOfSpeech(entity.isPhrase() ? "phrase" : "word");
            sense.setDefinition(russian.isBlank() ? "Импортировано из Яндекс.Переводчика" : russian);
            sense.setExamplesJson(writeJson(looksLikeSentence(english) && !russian.isBlank()
                    ? List.of(new ExampleDto(english, russian, "Yandex"))
                    : List.of()));
            sense.setSource("Yandex");
            sense.setImportanceScore(1);
            senseRepository.save(sense);
            imported++;
        }

        return new ImportWordsResponse(items.size(), imported, duplicates, skipped);
    }

    @Transactional(readOnly = true)
    public List<WordDto> listWords(String q) {
        List<WordEntity> words = (q == null || q.isBlank())
                ? wordRepository.findAllByOrderByCreatedAtDesc()
                : wordRepository.search(q.trim());
        return words.stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public WordDto getWord(Long id) {
        WordEntity w = wordRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        return toDto(w);
    }

    @Transactional
    public WordDto updateNote(Long id, String note) {
        WordEntity w = wordRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        w.setNote(note == null || note.isBlank() ? null : note.trim());
        return toDto(wordRepository.save(w));
    }

    @Transactional
    public void deleteWord(Long id) {
        if (!wordRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено");
        }
        wordRepository.deleteById(id);
    }

    @Transactional
    public WordDto refreshWord(Long id) {
        WordEntity w = wordRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        AggregatedLookup lookup = dictionaryClient.lookupExact(w.getHeadword())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Не удалось обновить данные из словарей"));

        replaceDictionaryContent(w, lookup);
        queueEnrichment(w);
        return toDto(w);
    }

    @Transactional
    public WordDto retryEnrichment(Long id) {
        WordEntity word = wordRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        queueEnrichment(word);
        return toDto(word);
    }

    /** Called by the scheduled worker. All progress is committed after every card. */
    @Transactional
    public void enrichCard(Long id) {
        WordEntity w = wordRepository.findById(id).orElse(null);
        if (w == null || w.getEnrichmentStatus() == EnrichmentStatus.DONE) {
            return;
        }
        w.setEnrichmentStatus(EnrichmentStatus.PROCESSING);
        w.setEnrichmentError(null);
        wordRepository.saveAndFlush(w);

        try {
            ensureImportedContextExample(w);
            if (w.getDictionaryEnrichedAt() == null) {
                if (shouldLookupDictionaries(w.getHeadword())) {
                    Optional<AggregatedLookup> lookup = dictionaryClient.lookupExact(w.getHeadword());
                    lookup.ifPresent(data -> replaceDictionaryContent(w, data));
                }
                w.setDictionaryEnrichedAt(Instant.now());
                wordRepository.save(w);
            }

            boolean translationsComplete = translateCardExamples(w);
            if (w.isYandexImport()) {
                extractHardestExpression(w);
            }

            if (translationsComplete) {
                w.setEnrichmentStatus(EnrichmentStatus.DONE);
                w.setEnrichmentError(null);
                w.setNextEnrichmentAt(Instant.now());
            } else {
                markEnrichmentFailure(w, "Не все примеры удалось перевести; запланирована повторная попытка");
            }
        } catch (Exception e) {
            log.warn("Card enrichment failed for {} ({}): {}", w.getId(), w.getHeadword(), e.getMessage());
            markEnrichmentFailure(w, e.getMessage() == null ? "Ошибка фонового обогащения" : e.getMessage());
        }
        wordRepository.save(w);
    }

    @Transactional
    public ExampleDto translateExample(Long wordId, TranslateExampleRequest request) {
        int targetCount = (request.senseId() == null ? 0 : 1)
                + (request.relationId() == null ? 0 : 1)
                + (request.idiomIndex() == null ? 0 : 1);
        if (targetCount != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите один пример для перевода");
        }

        if (request.senseId() != null) {
            WordSenseEntity sense = senseRepository.findById(request.senseId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Значение не найдено"));
            if (!sense.getWord().getId().equals(wordId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Пример принадлежит другой карточке");
            }
            List<ExampleDto> examples = new ArrayList<>(readExamples(sense.getExamplesJson()));
            int index = request.exampleIndex() == null ? -1 : request.exampleIndex();
            if (index < 0 || index >= examples.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Пример не найден");
            }
            ExampleDto translated = ensureTranslation(examples.get(index));
            examples.set(index, translated);
            sense.setExamplesJson(writeJson(examples));
            senseRepository.save(sense);
            return translated;
        }

        if (request.relationId() != null) {
            WordRelationEntity relation = relationRepository.findById(request.relationId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Связанное слово не найдено"));
            if (!relation.getWord().getId().equals(wordId) || relation.getExample() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Пример не найден");
            }
            ExampleDto translated = ensureTranslation(new ExampleDto(
                    relation.getExample(), relation.getExampleTranslation(), null));
            relation.setExampleTranslation(translated.translation());
            relationRepository.save(relation);
            return translated;
        }

        WordEntity word = wordRepository.findById(wordId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        List<IdiomDto> idioms = new ArrayList<>(readList(word.getIdiomsJson(), new TypeReference<>() {}));
        int idiomIndex = request.idiomIndex();
        if (idiomIndex < 0 || idiomIndex >= idioms.size() || idioms.get(idiomIndex).example() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Пример не найден");
        }
        IdiomDto idiom = idioms.get(idiomIndex);
        ExampleDto translated = ensureTranslation(new ExampleDto(
                idiom.example(), idiom.exampleTranslation(), null));
        idioms.set(idiomIndex, new IdiomDto(
                idiom.phrase(), idiom.definition(), idiom.example(), translated.translation()));
        word.setIdiomsJson(writeJson(idioms));
        wordRepository.save(word);
        return translated;
    }

    @Transactional(readOnly = true)
    public ReviewNextResponse nextReview(Long excludeId, boolean practiceAll) {
        Instant now = Instant.now();
        long total = wordRepository.count();
        long dueCount = wordRepository.countByNextReviewAtLessThanEqual(now);

        if (total == 0) {
            return new ReviewNextResponse(false, 0, 0, null);
        }

        List<WordEntity> dueList = wordRepository.findDueForReview(now, PageRequest.of(0, 5));
        Optional<WordEntity> picked = pickExcluding(dueList, excludeId);
        if (picked.isPresent()) {
            return new ReviewNextResponse(true, dueCount, total, toDto(picked.get()));
        }

        if (practiceAll) {
            List<WordEntity> priority = wordRepository.findNextPriorityForPractice(PageRequest.of(0, 5));
            Optional<WordEntity> fallback = pickExcluding(priority, excludeId);
            if (fallback.isPresent()) {
                return new ReviewNextResponse(false, dueCount, total, toDto(fallback.get()));
            }
        }

        return new ReviewNextResponse(false, dueCount, total, null);
    }

    @Transactional
    public WordDto submitReview(Long id, ReviewRating rating) {
        WordEntity w = wordRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        Instant now = Instant.now();
        w.setReviewCount(w.getReviewCount() + 1);
        w.setLastRating(rating);
        w.setLastReviewedAt(now);

        switch (rating) {
            case FORGOT -> {
                w.setForgotCount(w.getForgotCount() + 1);
                w.setMasteryScore(Math.max(-10, w.getMasteryScore() - 3));
                w.setIntervalMinutes(0);
                w.setNextReviewAt(now);
            }
            case SO_SO -> {
                if (w.getMasteryScore() < 0) {
                    w.setMasteryScore(w.getMasteryScore() + 1);
                }
                int prev = w.getIntervalMinutes();
                int nextMin = prev <= 0 ? 180 : Math.min(1440, Math.max(180, prev));
                w.setIntervalMinutes(nextMin);
                w.setNextReviewAt(now.plus(nextMin, ChronoUnit.MINUTES));
            }
            case GOOD -> {
                w.setMasteryScore(Math.min(20, w.getMasteryScore() + 2));
                int prev = w.getIntervalMinutes();
                int nextMin = prev < 60 ? 1440 : Math.min(60 * 24 * 60, (int) Math.round(prev * 2.2));
                w.setIntervalMinutes(nextMin);
                w.setNextReviewAt(now.plus(nextMin, ChronoUnit.MINUTES));
            }
        }
        return toDto(wordRepository.save(w));
    }

    @Transactional(readOnly = true)
    public StatsDto stats() {
        Instant now = Instant.now();
        return new StatsDto(
                wordRepository.count(),
                wordRepository.countByNextReviewAtLessThanEqual(now),
                wordRepository.countByLastRating(ReviewRating.GOOD),
                wordRepository.countByLastRating(ReviewRating.SO_SO),
                wordRepository.countByLastRating(ReviewRating.FORGOT),
                wordRepository.countByLastRatingIsNull()
        );
    }

    private void replaceDictionaryContent(WordEntity word, AggregatedLookup lookup) {
        Map<String, ExampleDto> knownTranslations = collectExampleTranslations(word);
        List<WordSenseEntity> preserved = senseRepository.findByWordIdOrderBySortOrderAsc(word.getId()).stream()
                .filter(s -> s.getSource().equals("Yandex") || s.getSource().equals("Custom") || s.getSource().equals("Extraction"))
                .map(this::copySense)
                .toList();

        senseRepository.deleteByWordId(word.getId());
        relationRepository.deleteByWordIdAndRelationType(word.getId(), "DERIVATION");
        senseRepository.flush();
        relationRepository.flush();

        applyLookup(word, lookup);
        word.setDictionaryEnrichedAt(Instant.now());
        wordRepository.save(word);

        int order = 1;
        for (WordSenseEntity sense : preserved) {
            sense.setWord(word);
            sense.setSortOrder(order++);
            senseRepository.save(sense);
        }
        saveSensesAndRelations(word, lookup, order, knownTranslations);
    }

    private void ensureImportedContextExample(WordEntity word) {
        if (!word.isYandexImport() || !looksLikeSentence(word.getHeadword())) {
            return;
        }
        for (WordSenseEntity sense : senseRepository.findByWordIdOrderBySortOrderAsc(word.getId())) {
            if (!sense.getSource().equals("Yandex")) {
                continue;
            }
            List<ExampleDto> examples = readExamples(sense.getExamplesJson());
            if (examples.isEmpty()) {
                String translation = usableRussianTranslation(sense.getDefinition()) ? sense.getDefinition() : null;
                sense.setExamplesJson(writeJson(List.of(
                        new ExampleDto(word.getHeadword(), translation, translation == null ? null : "Yandex"))));
                senseRepository.save(sense);
            }
            return;
        }
    }

    private boolean translateCardExamples(WordEntity word) {
        boolean complete = true;
        for (WordSenseEntity sense : senseRepository.findByWordIdOrderBySortOrderAsc(word.getId())) {
            List<ExampleDto> examples = new ArrayList<>(readExamples(sense.getExamplesJson()));
            boolean changed = false;
            for (int i = 0; i < examples.size(); i++) {
                ExampleDto example = examples.get(i);
                if (example.translation() != null && !example.translation().isBlank()) {
                    continue;
                }
                Optional<String> translated = translationClient.translateToRussian(example.text());
                if (translated.isPresent()) {
                    examples.set(i, new ExampleDto(example.text(), translated.get(), TranslationClient.TRANSLATION_SOURCE));
                    changed = true;
                } else {
                    complete = false;
                }
            }
            if (changed) {
                sense.setExamplesJson(writeJson(examples));
                senseRepository.save(sense);
            }
        }

        for (WordRelationEntity relation : relationRepository.findByWordIdOrderByFrequencyDescIdAsc(word.getId())) {
            if (relation.getExample() == null || relation.getExample().isBlank()
                    || relation.getExampleTranslation() != null && !relation.getExampleTranslation().isBlank()) {
                continue;
            }
            Optional<String> translated = translationClient.translateToRussian(relation.getExample());
            if (translated.isPresent()) {
                relation.setExampleTranslation(translated.get());
                relationRepository.save(relation);
            } else {
                complete = false;
            }
        }

        List<IdiomDto> idioms = new ArrayList<>(readList(word.getIdiomsJson(), new TypeReference<>() {}));
        boolean idiomsChanged = false;
        for (int i = 0; i < idioms.size(); i++) {
            IdiomDto idiom = idioms.get(i);
            if (idiom.example() == null || idiom.example().isBlank()
                    || idiom.exampleTranslation() != null && !idiom.exampleTranslation().isBlank()) {
                continue;
            }
            Optional<String> translated = translationClient.translateToRussian(idiom.example());
            if (translated.isPresent()) {
                idioms.set(i, new IdiomDto(idiom.phrase(), idiom.definition(), idiom.example(), translated.get()));
                idiomsChanged = true;
            } else {
                complete = false;
            }
        }
        if (idiomsChanged) {
            word.setIdiomsJson(writeJson(idioms));
            wordRepository.save(word);
        }
        return complete;
    }

    private void extractHardestExpression(WordEntity source) {
        if (relationRepository.existsByWordIdAndRelationType(source.getId(), "EXTRACTED")) {
            return;
        }
        Set<String> knownHeadwords = new HashSet<>(wordRepository.findAllHeadwords());
        Optional<String> candidateOpt = difficultyAnalyzer.findHardestExpression(
                source.getHeadword(), source.getHeadword(), knownHeadwords);
        if (candidateOpt.isEmpty()) {
            return;
        }
        String candidate = candidateOpt.get();
        if (normalizer.clean(candidate).equals(normalizer.clean(source.getHeadword()))) {
            return;
        }

        WordEntity target = wordRepository.findByHeadwordIgnoreCase(candidate).orElse(null);
        if (target == null) {
            target = createExtractedCard(source, candidate);
        }
        if (target == null || target.getId().equals(source.getId())) {
            return;
        }
        if (relationRepository.findByWordIdAndRelatedWordIgnoreCase(source.getId(), target.getHeadword()).isPresent()) {
            return;
        }

        WordRelationEntity relation = new WordRelationEntity();
        relation.setWord(source);
        relation.setRelatedWord(target.getHeadword());
        relation.setRelationType("EXTRACTED");
        relation.setShortDefinition("Самое сложное или редкое слово/выражение из этого контекста");
        relation.setExample(source.getHeadword());
        relation.setExampleTranslation(importedRussianTranslation(source));
        relation.setFrequency(1000);
        relationRepository.save(relation);
    }

    private WordEntity createExtractedCard(WordEntity source, String candidate) {
        Optional<AggregatedLookup> lookupOpt = dictionaryClient.lookupExact(candidate);
        String resolvedHeadword = lookupOpt.map(AggregatedLookup::headword).orElse(candidate);
        if (normalizer.clean(resolvedHeadword).equals(normalizer.clean(source.getHeadword()))) {
            return null;
        }
        Optional<WordEntity> existing = wordRepository.findByHeadwordIgnoreCase(resolvedHeadword);
        if (existing.isPresent()) {
            return existing.get();
        }

        WordEntity entity = new WordEntity();
        entity.setHeadword(resolvedHeadword);
        entity.setOriginalInput(candidate);
        entity.setExtractedFromId(source.getId());
        entity.setPhrase(normalizer.isPhrase(resolvedHeadword));
        entity.setEnrichmentStatus(EnrichmentStatus.PENDING);
        entity.setNextEnrichmentAt(Instant.now());

        if (lookupOpt.isPresent()) {
            entity.setDictionaryEnrichedAt(Instant.now());
            applyLookup(entity, lookupOpt.get());
            WordEntity saved = wordRepository.save(entity);
            saveSensesAndRelations(saved, lookupOpt.get(), 1, Map.of());
            return saved;
        }

        entity.setSourcesJson(writeJson(List.of("Extraction")));
        WordEntity saved = wordRepository.save(entity);
        WordSenseEntity sense = new WordSenseEntity();
        sense.setWord(saved);
        sense.setSortOrder(1);
        sense.setPartOfSpeech(saved.isPhrase() ? "phrase" : "word");
        sense.setDefinition(translationClient.translateToRussian(candidate)
                .orElse("Сложное слово или выражение из импортированного контекста"));
        sense.setExamplesJson(writeJson(List.of(new ExampleDto(
                source.getHeadword(), importedRussianTranslation(source),
                importedRussianTranslation(source) == null ? null : "Yandex"))));
        sense.setSource("Extraction");
        sense.setImportanceScore(100);
        senseRepository.save(sense);
        return saved;
    }

    private ExampleDto ensureTranslation(ExampleDto example) {
        if (example.translation() != null && !example.translation().isBlank()) {
            return example;
        }
        String translated = translationClient.translateToRussian(example.text())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY, "Перевод временно недоступен. Попробуйте ещё раз."));
        return new ExampleDto(example.text(), translated, TranslationClient.TRANSLATION_SOURCE);
    }

    private void queueEnrichment(WordEntity word) {
        word.setEnrichmentStatus(EnrichmentStatus.PENDING);
        word.setEnrichmentAttempts(0);
        word.setEnrichmentError(null);
        word.setNextEnrichmentAt(Instant.now());
        wordRepository.save(word);
    }

    private void markEnrichmentFailure(WordEntity word, String message) {
        int attempts = word.getEnrichmentAttempts() + 1;
        word.setEnrichmentAttempts(attempts);
        word.setEnrichmentStatus(EnrichmentStatus.FAILED);
        word.setEnrichmentError(message.length() > 1000 ? message.substring(0, 1000) : message);
        long delayMinutes = Math.min(60, 1L << Math.min(attempts, 6));
        word.setNextEnrichmentAt(Instant.now().plus(delayMinutes, ChronoUnit.MINUTES));
    }

    private boolean shouldLookupDictionaries(String headword) {
        return headword.trim().split("\\s+").length <= 6 && !looksLikeSentence(headword);
    }

    private static boolean looksLikeSentence(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        return trimmed.split("\\s+").length >= 7 || trimmed.matches(".*[.!?][\\\"']?$");
    }

    private static boolean usableRussianTranslation(String value) {
        return value != null && !value.isBlank() && CYRILLIC.matcher(value).find()
                && !value.startsWith("Импортировано из") && !value.startsWith("Сложное слово");
    }

    private String importedRussianTranslation(WordEntity source) {
        return senseRepository.findByWordIdOrderBySortOrderAsc(source.getId()).stream()
                .filter(s -> s.getSource().equals("Yandex"))
                .map(WordSenseEntity::getDefinition)
                .filter(WordService::usableRussianTranslation)
                .findFirst()
                .orElseGet(() -> usableRussianTranslation(source.getNote()) ? source.getNote() : null);
    }

    private Optional<WordEntity> pickExcluding(List<WordEntity> list, Long excludeId) {
        if (list.isEmpty()) {
            return Optional.empty();
        }
        if (excludeId != null && list.size() > 1) {
            for (WordEntity w : list) {
                if (!w.getId().equals(excludeId)) {
                    return Optional.of(w);
                }
            }
        }
        return Optional.of(list.get(0));
    }

    private void applyLookup(WordEntity entity, AggregatedLookup lookup) {
        entity.setPhrase(lookup.phrase());
        entity.setIpaUk(lookup.ipaUk());
        entity.setIpaUs(lookup.ipaUs());
        entity.setAudioUkUrl(lookup.audioUkUrl());
        entity.setAudioUsUrl(lookup.audioUsUrl());
        entity.setCefrLevel(lookup.cefrLevel());

        LinkedHashSet<String> sources = new LinkedHashSet<>();
        readList(entity.getSourcesJson(), new TypeReference<List<String>>() {}).stream()
                .filter(s -> s.equals("Yandex") || s.equals("Custom") || s.equals("Extraction"))
                .forEach(sources::add);
        sources.addAll(lookup.sources());
        entity.setSourcesJson(writeJson(sources));
        entity.setCollocationsJson(writeJson(lookup.collocations()));
        entity.setSynonymsJson(writeJson(lookup.synonyms()));
        entity.setAntonymsJson(writeJson(lookup.antonyms()));

        Map<String, String> oldIdiomTranslations = new HashMap<>();
        readList(entity.getIdiomsJson(), new TypeReference<List<IdiomDto>>() {})
                .forEach(i -> oldIdiomTranslations.put(i.example(), i.exampleTranslation()));
        entity.setIdiomsJson(writeJson(lookup.idioms().stream()
                .map(i -> new IdiomDto(i.phrase(), i.definition(), i.example(),
                        oldIdiomTranslations.get(i.example())))
                .toList()));
    }

    private void saveSensesAndRelations(
            WordEntity word,
            AggregatedLookup lookup,
            int firstOrder,
            Map<String, ExampleDto> knownTranslations
    ) {
        int order = firstOrder;
        for (RankedSense s : lookup.senses()) {
            WordSenseEntity se = new WordSenseEntity();
            se.setWord(word);
            se.setSortOrder(order++);
            se.setPartOfSpeech(s.partOfSpeech());
            se.setCefrLevel(s.cefrLevel());
            se.setGrammarInfo(s.grammarInfo());
            se.setDefinition(s.definition());
            se.setExamplesJson(writeJson(s.examples().stream()
                    .map(text -> knownTranslations.getOrDefault(text, new ExampleDto(text, null, null)))
                    .toList()));
            se.setSynonymsJson(writeJson(s.synonyms()));
            se.setAntonymsJson(writeJson(s.antonyms()));
            se.setSource(s.source());
            se.setImportanceScore(s.importanceScore());
            senseRepository.save(se);
        }

        for (ParsedRelated r : lookup.relations()) {
            WordRelationEntity re = new WordRelationEntity();
            re.setWord(word);
            re.setRelatedWord(r.relatedWord());
            re.setPartOfSpeech(r.partOfSpeech());
            re.setRelationType(r.relationType());
            re.setShortDefinition(r.shortDefinition());
            re.setExample(r.example());
            ExampleDto translated = knownTranslations.get(r.example());
            if (translated != null) {
                re.setExampleTranslation(translated.translation());
            }
            re.setFrequency(r.frequency());
            relationRepository.save(re);
        }
    }

    private WordSenseEntity copySense(WordSenseEntity source) {
        WordSenseEntity copy = new WordSenseEntity();
        copy.setPartOfSpeech(source.getPartOfSpeech());
        copy.setCefrLevel(source.getCefrLevel());
        copy.setGrammarInfo(source.getGrammarInfo());
        copy.setDefinition(source.getDefinition());
        copy.setExamplesJson(source.getExamplesJson());
        copy.setSynonymsJson(source.getSynonymsJson());
        copy.setAntonymsJson(source.getAntonymsJson());
        copy.setSource(source.getSource());
        copy.setImportanceScore(source.getImportanceScore());
        return copy;
    }

    private Map<String, ExampleDto> collectExampleTranslations(WordEntity word) {
        Map<String, ExampleDto> result = new HashMap<>();
        for (WordSenseEntity sense : senseRepository.findByWordIdOrderBySortOrderAsc(word.getId())) {
            for (ExampleDto example : readExamples(sense.getExamplesJson())) {
                if (example.translation() != null) {
                    result.put(example.text(), example);
                }
            }
        }
        for (WordRelationEntity relation : relationRepository.findByWordIdOrderByFrequencyDescIdAsc(word.getId())) {
            if (relation.getExample() != null && relation.getExampleTranslation() != null) {
                result.put(relation.getExample(), new ExampleDto(
                        relation.getExample(), relation.getExampleTranslation(), TranslationClient.TRANSLATION_SOURCE));
            }
        }
        return result;
    }

    private WordDto toDto(WordEntity w) {
        List<SenseDto> senses = senseRepository.findByWordIdOrderBySortOrderAsc(w.getId()).stream()
                .map(s -> new SenseDto(
                        s.getId(),
                        s.getSortOrder(),
                        s.getPartOfSpeech(),
                        s.getCefrLevel(),
                        s.getGrammarInfo(),
                        s.getDefinition(),
                        readExamples(s.getExamplesJson()),
                        s.getSource(),
                        s.getImportanceScore(),
                        readList(s.getSynonymsJson(), new TypeReference<>() {}),
                        readList(s.getAntonymsJson(), new TypeReference<>() {})
                ))
                .toList();

        List<RelationDto> relations = relationRepository.findByWordIdOrderByFrequencyDescIdAsc(w.getId()).stream()
                .map(r -> new RelationDto(
                        r.getId(),
                        r.getRelatedWord(),
                        r.getPartOfSpeech(),
                        r.getRelationType(),
                        r.getShortDefinition(),
                        r.getExample(),
                        r.getExampleTranslation(),
                        wordRepository.findByHeadwordIgnoreCase(r.getRelatedWord()).map(WordEntity::getId).orElse(null)
                ))
                .toList();

        SourceCardDto extractedFrom = w.getExtractedFromId() == null ? null : wordRepository.findById(w.getExtractedFromId())
                .map(source -> new SourceCardDto(source.getId(), source.getHeadword()))
                .orElse(null);

        return new WordDto(
                w.getId(),
                w.getHeadword(),
                w.getOriginalInput(),
                w.isPhrase(),
                w.getIpaUk(),
                w.getIpaUs(),
                w.getAudioUkUrl(),
                w.getAudioUsUrl(),
                w.getCefrLevel(),
                readList(w.getSourcesJson(), new TypeReference<>() {}),
                readList(w.getCollocationsJson(), new TypeReference<>() {}),
                readList(w.getSynonymsJson(), new TypeReference<>() {}),
                readList(w.getAntonymsJson(), new TypeReference<>() {}),
                readList(w.getIdiomsJson(), new TypeReference<>() {}),
                w.getNote(),
                w.getMasteryScore(),
                w.getReviewCount(),
                w.getForgotCount(),
                w.getIntervalMinutes(),
                w.getLastRating(),
                w.getNextReviewAt(),
                w.getLastReviewedAt(),
                w.getCreatedAt(),
                senses,
                relations,
                extractedFrom,
                w.getEnrichmentStatus(),
                w.getEnrichmentError()
        );
    }

    private List<ExampleDto> readExamples(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode array = objectMapper.readTree(json);
            if (!array.isArray()) {
                return List.of();
            }
            List<ExampleDto> examples = new ArrayList<>();
            for (JsonNode node : array) {
                if (node.isTextual()) {
                    examples.add(new ExampleDto(node.asText(), null, null));
                } else if (node.isObject() && node.hasNonNull("text")) {
                    examples.add(new ExampleDto(
                            node.path("text").asText(),
                            node.hasNonNull("translation") ? node.path("translation").asText() : null,
                            node.hasNonNull("translationSource") ? node.path("translationSource").asText() : null
                    ));
                }
            }
            return examples;
        } catch (Exception e) {
            return List.of();
        }
    }

    private String collapseSpaces(String value) {
        if (value == null) {
            return "";
        }
        return WHITESPACE.matcher(value.replace('’', '\'').replace('‘', '\'')).replaceAll(" ").trim();
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "[]";
        }
    }

    private <T> List<T> readList(String json, TypeReference<List<T>> ref) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, ref);
        } catch (Exception e) {
            return List.of();
        }
    }
}

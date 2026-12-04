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
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Service
public class WordService {

    private static final Logger log = LoggerFactory.getLogger(WordService.class);
    private static final int MAX_HEADWORD_LENGTH = 255;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}");
    private static final Set<String> SENTENCE_STARTERS = Set.of(
            "i", "you", "he", "she", "it", "we", "they", "there", "this", "that", "these", "those",
            "someone", "somebody", "something", "anyone", "anybody", "anything", "everyone", "everything"
    );
    private static final List<String> DICTIONARY_PRIORITY =
            List.of("Cambridge", "Oxford", "FreeDict", "Wiktionary");
    private static final String PLACEHOLDER_DEFINITION = "Значение уточняется по словарям";

    private final WordRepository wordRepository;
    private final WordSenseRepository senseRepository;
    private final WordRelationRepository relationRepository;
    private final DictionaryClient dictionaryClient;
    private final WordNormalizer normalizer;
    private final LexicalDifficultyAnalyzer difficultyAnalyzer;
    private final TranslationClient translationClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final Set<String> headwordCache = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> headwordIdCache = new ConcurrentHashMap<>();
    private final Map<String, Long> normalizedHeadwordIdCache = new ConcurrentHashMap<>();

    public WordService(
            WordRepository wordRepository,
            WordSenseRepository senseRepository,
            WordRelationRepository relationRepository,
            DictionaryClient dictionaryClient,
            WordNormalizer normalizer,
            LexicalDifficultyAnalyzer difficultyAnalyzer,
            TranslationClient translationClient,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate
    ) {
        this.wordRepository = wordRepository;
        this.senseRepository = senseRepository;
        this.relationRepository = relationRepository;
        this.dictionaryClient = dictionaryClient;
        this.normalizer = normalizer;
        this.difficultyAnalyzer = difficultyAnalyzer;
        this.translationClient = translationClient;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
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
            registerHeadword(saved);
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
            registerHeadword(saved);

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

            if (looksLikeSentence(english)) {
                if (createContextCard(english, english, russian) != null) {
                    imported++;
                } else {
                    skipped++;
                }
                continue;
            }

            boolean singleWord = !english.contains(" ");
            String firstToken = normalizer.clean(english).split("\\s+")[0];
            boolean lexicalPhrase = !singleWord && english.split("\\s+").length <= 6
                    && !SENTENCE_STARTERS.contains(firstToken);
            String headword = singleWord
                    ? normalizer.clean(english)
                    : lexicalPhrase ? normalizer.toBaseForm(english) : english;
            if (headword.isBlank() || headword.length() > MAX_HEADWORD_LENGTH) {
                skipped++;
                continue;
            }

            if (findExistingByNormalizedHeadword(headword) != null) {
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
            registerHeadword(saved);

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
        WordEntity word = wordRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        relationRepository.deleteByRelatedWordIgnoreCaseAndRelationType(word.getHeadword(), "EXTRACTED");
        wordRepository.delete(word);
        forgetHeadword(word);
    }

    @Transactional
    public WordDto refreshWord(Long id) {
        WordEntity w = wordRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Слово не найдено"));
        String lookupHeadword = shouldLookupDictionaries(w.getHeadword())
                ? normalizer.toBaseForm(w.getHeadword())
                : w.getHeadword();
        Optional<AggregatedLookup> lookup = dictionaryClient.lookupExact(lookupHeadword);
        if (lookup.isPresent()) {
            replaceDictionaryContent(w, lookup.get());
        }
        // Even when dictionaries are temporarily unavailable, the card stays readable
        // and the background worker retries instead of returning a 502 to the UI.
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

    /** Called by the scheduled worker. Failure bookkeeping uses a fresh transaction after a rollback. */
    public void enrichCard(Long id) {
        try {
            transactionTemplate.executeWithoutResult(transaction -> doEnrichCard(id));
        } catch (Exception e) {
            log.warn("Card enrichment failed for {}", id, e);
            transactionTemplate.executeWithoutResult(transaction -> {
                WordEntity word = wordRepository.findById(id).orElse(null);
                if (word != null) {
                    markEnrichmentFailure(word,
                            e.getMessage() == null ? "Ошибка фонового обогащения" : e.getMessage());
                    wordRepository.save(word);
                }
            });
        }
    }

    private void doEnrichCard(Long id) {
        WordEntity w = wordRepository.findById(id).orElse(null);
        if (w == null || w.getEnrichmentStatus() == EnrichmentStatus.DONE) {
            return;
        }
        w.setEnrichmentStatus(EnrichmentStatus.PROCESSING);
        w.setEnrichmentError(null);
        wordRepository.saveAndFlush(w);

        ensureImportedContextExample(w);
        boolean dictionaryComplete = true;
        if (w.getDictionaryEnrichedAt() == null) {
            if (shouldLookupDictionaries(w.getHeadword())) {
                String lookupHeadword = normalizer.toBaseForm(w.getHeadword());
                Optional<AggregatedLookup> lookup = dictionaryClient.lookupExact(lookupHeadword);
                if (lookup.isPresent()) {
                    replaceDictionaryContent(w, lookup.get());
                    w.setDictionaryEnrichedAt(Instant.now());
                } else {
                    dictionaryComplete = false;
                }
            } else {
                w.setDictionaryEnrichedAt(Instant.now());
            }
            wordRepository.save(w);
        }

        boolean translationsComplete = translateCardExamples(w);
        if (w.isYandexImport()) {
            extractHardestExpression(w);
        }

        if (translationsComplete && dictionaryComplete) {
            w.setEnrichmentStatus(EnrichmentStatus.DONE);
            w.setEnrichmentError(null);
            w.setNextEnrichmentAt(Instant.now());
        } else if (!dictionaryComplete) {
            markEnrichmentFailure(w, "Словари временно недоступны; запланирована повторная попытка");
        } else {
            markEnrichmentFailure(w, "Не все примеры удалось перевести; запланирована повторная попытка");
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
        applyLookup(word, lookup);
        mergeSensesAndRelations(word, lookup, 1, knownTranslations);
        keepPreferredDictionarySenses(word);
        mergePlaceholderSense(word);
        word.setDictionaryEnrichedAt(Instant.now());
        wordRepository.save(word);

        // Global synonym lists are useful for a single meaning only. For polysemous
        // cards the UI shows the sense-specific lists instead of mixing meanings.
        if (senseRepository.countByWordId(word.getId()) > 1) {
            word.setSynonymsJson("[]");
            word.setAntonymsJson("[]");
            wordRepository.save(word);
        }
    }

    /**
     * Only one dictionary supplies definitions for a card. Cambridge wins over Oxford,
     * then FreeDict and Wiktionary; lower-priority senses are removed after a merge.
     */
    private void keepPreferredDictionarySenses(WordEntity word) {
        List<WordSenseEntity> senses = senseRepository.findByWordIdOrderBySortOrderAsc(word.getId());
        List<WordSenseEntity> dictionarySenses = senses.stream()
                .filter(s -> dictionaryRank(s.getSource()) < 100)
                .toList();
        if (dictionarySenses.isEmpty()) {
            reconcileSources(word);
            return;
        }
        int bestRank = dictionarySenses.stream()
                .mapToInt(s -> dictionaryRank(s.getSource()))
                .min()
                .orElse(100);
        for (WordSenseEntity sense : dictionarySenses) {
            if (dictionaryRank(sense.getSource()) > bestRank) {
                senseRepository.delete(sense);
            }
        }
        reconcileSources(word);
    }

    private void mergePlaceholderSense(WordEntity word) {
        List<WordSenseEntity> senses = senseRepository.findByWordIdOrderBySortOrderAsc(word.getId());
        WordSenseEntity placeholder = senses.stream()
                .filter(s -> "Extraction".equals(s.getSource())
                        && PLACEHOLDER_DEFINITION.equals(s.getDefinition()))
                .findFirst()
                .orElse(null);
        WordSenseEntity target = senses.stream()
                .filter(s -> dictionaryRank(s.getSource()) < 100)
                .findFirst()
                .orElse(null);
        if (placeholder == null || target == null) {
            return;
        }
        List<ExampleDto> examples = new ArrayList<>(readExamples(target.getExamplesJson()));
        for (ExampleDto example : readExamples(placeholder.getExamplesJson())) {
            if (examples.stream().noneMatch(e -> e.text().equalsIgnoreCase(example.text()))) {
                examples.add(example);
            }
        }
        target.setExamplesJson(writeJson(examples));
        senseRepository.save(target);
        senseRepository.delete(placeholder);
        reconcileSources(word);
    }

    private void reconcileSources(WordEntity word) {
        Set<String> present = senseRepository.findByWordIdOrderBySortOrderAsc(word.getId()).stream()
                .map(WordSenseEntity::getSource)
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        LinkedHashSet<String> sources = new LinkedHashSet<>();
        for (String source : readList(word.getSourcesJson(), new TypeReference<List<String>>() {})) {
            if (dictionaryRank(source) >= 100 || present.contains(source)) {
                sources.add(source);
            }
        }
        for (String source : DICTIONARY_PRIORITY) {
            if (present.contains(source)) {
                sources.add(source);
            }
        }
        word.setSourcesJson(writeJson(sources));
    }

    private static int dictionaryRank(String source) {
        int index = DICTIONARY_PRIORITY.indexOf(source);
        return index < 0 ? 100 : index;
    }

    private void ensureImportedContextExample(WordEntity word) {
        String context = word.getOriginalInput() == null ? word.getHeadword() : word.getOriginalInput();
        if (!word.isYandexImport() || !looksLikeSentence(context)) {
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
                        new ExampleDto(context, translation, translation == null ? null : "Yandex"))));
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

    /**
     * One-time (idempotent) conversion of legacy Yandex sentence cards: the sentence
     * becomes an example of the hard word card, and the sentence card is removed.
     */
    public int consolidateSentenceCards() {
        List<Long> sentenceIds = wordRepository.findAll().stream()
                .filter(WordEntity::isYandexImport)
                .filter(w -> looksLikeSentence(w.getOriginalInput() == null
                        ? w.getHeadword() : w.getOriginalInput()))
                .map(WordEntity::getId)
                .toList();
        int processed = 0;
        for (Long id : sentenceIds) {
            try {
                transactionTemplate.executeWithoutResult(transaction -> consolidateSentenceCard(id));
                processed++;
            } catch (Exception e) {
                log.warn("Could not consolidate sentence card {}", id, e);
            }
        }
        if (processed > 0) {
            log.info("Converted {} sentence cards into examples", processed);
        }
        return processed;
    }

    private void consolidateSentenceCard(Long id) {
        WordEntity source = wordRepository.findById(id).orElse(null);
        if (source == null) {
            return;
        }
        String sentence = source.getOriginalInput() == null ? source.getHeadword() : source.getOriginalInput();
        if (!looksLikeSentence(sentence)) {
            return;
        }
        String translation = importedRussianTranslation(source);
        WordEntity target = findExtractedTarget(source);
        if (target == null) {
            target = createContextCard(sentence, source.getHeadword(), translation);
        }
        if (target == null || target.getId().equals(source.getId())) {
            return;
        }
        addExampleToFirstSense(target, sentence, translation, true);
        senseRepository.deleteByWordId(source.getId());
        relationRepository.deleteByWordId(source.getId());
        wordRepository.delete(source);
        forgetHeadword(source);
    }

    private WordEntity findExtractedTarget(WordEntity source) {
        for (WordRelationEntity relation : relationRepository.findByWordIdOrderByFrequencyDescIdAsc(source.getId())) {
            if ("EXTRACTED".equals(relation.getRelationType())) {
                WordEntity target = findExistingByNormalizedHeadword(relation.getRelatedWord());
                if (target != null) {
                    return target;
                }
            }
        }
        return null;
    }

    /**
     * Creates a card for the locally hardest candidate without waiting for network
     * dictionaries; background enrichment fills its definitions later.
     */
    private WordEntity createContextCard(String sentence, String originalHeadword, String translation) {
        List<String> candidates = new ArrayList<>(difficultyAnalyzer.findHardestLocalCandidates(
                sentence, originalHeadword, knownHeadwords()));
        if (candidates.isEmpty()) {
            candidates.addAll(localFallbackCandidates(sentence));
        }
        String sourceBase = normalizer.toBaseForm(originalHeadword);
        List<String> usable = candidates.stream()
                .map(normalizer::toBaseForm)
                .filter(headword -> !headword.isBlank() && headword.length() <= MAX_HEADWORD_LENGTH)
                .filter(headword -> !headword.equals(sourceBase) && !looksLikeSentence(headword))
                .distinct()
                .limit(8)
                .toList();

        // Reuse an existing card first, preferring the longest (most specific) match.
        List<String> existingFirst = usable.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        for (String headword : existingFirst) {
            WordEntity existing = findExistingByNormalizedHeadword(headword);
            if (existing != null) {
                addExampleToFirstSense(existing, sentence, translation, true);
                return existing;
            }
        }

        for (String headword : usable.stream().limit(5).toList()) {
            WordEntity entity = new WordEntity();
            entity.setHeadword(headword);
            entity.setOriginalInput(headword);
            entity.setPhrase(normalizer.isPhrase(headword));
            entity.setSourcesJson(writeJson(List.of("Extraction")));
            entity.setEnrichmentStatus(EnrichmentStatus.PENDING);
            entity.setNextEnrichmentAt(Instant.now());
            WordEntity saved = wordRepository.save(entity);
            registerHeadword(saved);
            addExampleToFirstSense(saved, sentence, translation, true);
            return saved;
        }
        return null;
    }

    private List<String> localFallbackCandidates(String sentence) {
        return Arrays.stream(normalizer.clean(sentence).split("\\s+"))
                .filter(token -> token.length() >= 3 && token.chars().anyMatch(Character::isLetter))
                .sorted(Comparator.comparingInt(String::length).reversed())
                .limit(3)
                .toList();
    }

    private void addExampleToFirstSense(WordEntity word, String sentence, String translation, boolean createPlaceholder) {
        if (sentence == null || sentence.isBlank()) {
            return;
        }
        List<WordSenseEntity> senses = senseRepository.findByWordIdOrderBySortOrderAsc(word.getId());
        if (senses.isEmpty()) {
            if (!createPlaceholder) {
                return;
            }
            WordSenseEntity sense = new WordSenseEntity();
            sense.setWord(word);
            sense.setSortOrder(1);
            sense.setPartOfSpeech(word.isPhrase() ? "phrase" : "word");
            sense.setDefinition(PLACEHOLDER_DEFINITION);
            sense.setSource("Extraction");
            sense.setImportanceScore(1);
            sense.setExamplesJson(writeJson(List.of(new ExampleDto(
                    sentence, translation, translation == null ? null : "Yandex"))));
            senseRepository.save(sense);
            return;
        }

        WordSenseEntity sense = senses.get(0);
        List<ExampleDto> examples = new ArrayList<>(readExamples(sense.getExamplesJson()));
        for (int i = 0; i < examples.size(); i++) {
            ExampleDto existing = examples.get(i);
            if (existing.text().equalsIgnoreCase(sentence)) {
                if ((existing.translation() == null || existing.translation().isBlank())
                        && translation != null && !translation.isBlank()) {
                    examples.set(i, new ExampleDto(existing.text(), translation, "Yandex"));
                    sense.setExamplesJson(writeJson(examples));
                    senseRepository.save(sense);
                }
                return;
            }
        }
        examples.add(0, new ExampleDto(sentence, translation, translation == null ? null : "Yandex"));
        sense.setExamplesJson(writeJson(examples));
        senseRepository.save(sense);
    }

    private void forgetHeadword(WordEntity word) {
        headwordCache.remove(word.getHeadword());
        headwordIdCache.remove(word.getHeadword().toLowerCase(Locale.ROOT));
        normalizedHeadwordIdCache.remove(normalizer.toBaseForm(word.getHeadword()));
    }

    private void extractHardestExpression(WordEntity source) {
        if (relationRepository.existsByWordIdAndRelationType(source.getId(), "EXTRACTED")) {
            return;
        }
        if (source.getHeadword().trim().split("\\s+").length < 2) {
            return;
        }
        Set<String> knownHeadwords = knownHeadwords();
        String context = source.getOriginalInput() == null ? source.getHeadword() : source.getOriginalInput();
        List<String> candidates = difficultyAnalyzer.findHardestExpressionCandidates(
                context, source.getHeadword(), knownHeadwords);
        String sourceBase = normalizer.toBaseForm(source.getHeadword());
        List<String> ordered = new ArrayList<>();
        candidates.stream()
                .filter(c -> !normalizer.toBaseForm(c).equals(sourceBase))
                .filter(c -> c.contains(" ") || c.length() >= 6)
                .filter(c -> findExistingByNormalizedHeadword(c) != null)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .limit(3)
                .forEach(ordered::add);
        candidates.stream()
                .filter(c -> !normalizer.toBaseForm(c).equals(sourceBase))
                .filter(c -> !ordered.contains(c))
                .forEach(ordered::add);

        for (String candidate : ordered.stream().limit(6).toList()) {
            WordEntity target = findExistingByNormalizedHeadword(candidate);
            if (target == null) {
                target = createExtractedCard(source, candidate);
            }
            if (target == null || target.getId().equals(source.getId())) {
                continue;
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
            return;
        }
    }

    private Set<String> knownHeadwords() {
        if (headwordCache.isEmpty()) {
            wordRepository.findAllHeadwordInfo().forEach(info -> {
                headwordCache.add(info.getHeadword());
                headwordIdCache.put(info.getHeadword().toLowerCase(Locale.ROOT), info.getId());
                normalizedHeadwordIdCache.putIfAbsent(
                        normalizer.toBaseForm(info.getHeadword()), info.getId());
            });
        }
        return headwordCache;
    }

    private void registerHeadword(WordEntity word) {
        headwordCache.add(word.getHeadword());
        headwordIdCache.put(word.getHeadword().toLowerCase(Locale.ROOT), word.getId());
        normalizedHeadwordIdCache.putIfAbsent(normalizer.toBaseForm(word.getHeadword()), word.getId());
    }

    private WordEntity findExistingByNormalizedHeadword(String candidate) {
        Optional<WordEntity> direct = wordRepository.findByHeadwordIgnoreCase(candidate);
        if (direct.isPresent()) {
            return direct.get();
        }
        knownHeadwords();
        Long id = normalizedHeadwordIdCache.get(normalizer.toBaseForm(candidate));
        return id == null ? null : wordRepository.findById(id).orElse(null);
    }

    private WordEntity createExtractedCard(WordEntity source, String candidate) {
        Optional<AggregatedLookup> lookupOpt = dictionaryClient.lookupExact(candidate);
        String resolvedHeadword = lookupOpt.map(AggregatedLookup::headword).orElse(candidate);
        if (!resolvedHeadword.contains(" ") && resolvedHeadword.endsWith("s")) {
            String singular = normalizer.toBaseForm(resolvedHeadword);
            if (!singular.isBlank() && !singular.equals(resolvedHeadword)) {
                resolvedHeadword = singular;
            }
        }
        if (normalizer.toBaseForm(resolvedHeadword).equals(normalizer.toBaseForm(source.getHeadword()))) {
            return null;
        }
        if (lookupOpt.isEmpty()) {
            // An unknown heuristic lemma or clause fragment must not become a card.
            return null;
        }
        WordEntity existing = findExistingByNormalizedHeadword(resolvedHeadword);
        if (existing != null) {
            return existing;
        }

        WordEntity entity = new WordEntity();
        entity.setHeadword(resolvedHeadword);
        entity.setOriginalInput(candidate);
        entity.setPhrase(normalizer.isPhrase(resolvedHeadword));
        entity.setEnrichmentStatus(EnrichmentStatus.PENDING);
        entity.setNextEnrichmentAt(Instant.now());

        AggregatedLookup lookup = lookupOpt.get();
        entity.setDictionaryEnrichedAt(Instant.now());
        applyLookup(entity, lookup);
        WordEntity saved = wordRepository.save(entity);
        registerHeadword(saved);
        saveSensesAndRelations(saved, lookup, 1, Map.of());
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
        String[] tokens = normalizer.clean(headword).split("\\s+");
        return tokens.length <= 6 && !SENTENCE_STARTERS.contains(tokens[0].toLowerCase(Locale.ROOT));
    }

    private static boolean looksLikeSentence(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        int tokens = trimmed.split("\\s+").length;
        return tokens >= 7 || (tokens >= 4 && trimmed.matches(".*[.!?][\\\"']?$"));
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
        entity.setPhrase(entity.isPhrase() || lookup.phrase());
        if (lookup.ipaUk() != null) entity.setIpaUk(lookup.ipaUk());
        if (lookup.ipaUs() != null) entity.setIpaUs(lookup.ipaUs());
        if (lookup.audioUkUrl() != null) entity.setAudioUkUrl(lookup.audioUkUrl());
        if (lookup.audioUsUrl() != null) entity.setAudioUsUrl(lookup.audioUsUrl());
        if (lookup.cefrLevel() != null) entity.setCefrLevel(lookup.cefrLevel());

        LinkedHashSet<String> sources = new LinkedHashSet<>(
                readList(entity.getSourcesJson(), new TypeReference<List<String>>() {}));
        sources.addAll(lookup.sources());
        entity.setSourcesJson(writeJson(sources));

        LinkedHashSet<String> collocations = new LinkedHashSet<>(
                readList(entity.getCollocationsJson(), new TypeReference<List<String>>() {}));
        collocations.addAll(lookup.collocations());
        entity.setCollocationsJson(writeJson(collocations.stream().limit(12).toList()));

        boolean singleMeaning = lookup.senses().size() <= 1
                && (entity.getId() == null || senseRepository.countByWordId(entity.getId()) <= 1);
        if (singleMeaning) {
            LinkedHashSet<String> synonyms = new LinkedHashSet<>(
                    readList(entity.getSynonymsJson(), new TypeReference<List<String>>() {}));
            synonyms.addAll(lookup.synonyms());
            entity.setSynonymsJson(writeJson(synonyms.stream().limit(12).toList()));
            LinkedHashSet<String> antonyms = new LinkedHashSet<>(
                    readList(entity.getAntonymsJson(), new TypeReference<List<String>>() {}));
            antonyms.addAll(lookup.antonyms());
            entity.setAntonymsJson(writeJson(antonyms.stream().limit(12).toList()));
        }

        Map<String, IdiomDto> idioms = new LinkedHashMap<>();
        readList(entity.getIdiomsJson(), new TypeReference<List<IdiomDto>>() {})
                .forEach(i -> idioms.put(i.phrase().toLowerCase(Locale.ROOT), i));
        for (IdiomDto incoming : lookup.idioms()) {
            String key = incoming.phrase().toLowerCase(Locale.ROOT);
            IdiomDto old = idioms.get(key);
            if (old == null) {
                idioms.put(key, incoming);
            } else {
                idioms.put(key, new IdiomDto(
                        old.phrase(),
                        incoming.definition() == null ? old.definition() : incoming.definition(),
                        incoming.example() == null ? old.example() : incoming.example(),
                        old.exampleTranslation()));
            }
        }
        entity.setIdiomsJson(writeJson(idioms.values()));
    }

    private void saveSensesAndRelations(
            WordEntity word,
            AggregatedLookup lookup,
            int firstOrder,
            Map<String, ExampleDto> knownTranslations
    ) {
        mergeSensesAndRelations(word, lookup, firstOrder, knownTranslations);
    }

    private void mergeSensesAndRelations(
            WordEntity word,
            AggregatedLookup lookup,
            int firstOrder,
            Map<String, ExampleDto> knownTranslations
    ) {
        List<WordSenseEntity> existingSenses = new ArrayList<>(
                senseRepository.findByWordIdOrderBySortOrderAsc(word.getId()));
        int order = Math.max(firstOrder, existingSenses.stream()
                .mapToInt(WordSenseEntity::getSortOrder).max().orElse(0) + 1);
        for (RankedSense incoming : lookup.senses()) {
            WordSenseEntity sense = existingSenses.stream()
                    .filter(old -> sameSense(old, incoming))
                    .findFirst()
                    .orElse(null);
            if (sense == null) {
                sense = new WordSenseEntity();
                sense.setWord(word);
                sense.setSortOrder(order++);
                sense.setPartOfSpeech(incoming.partOfSpeech());
                sense.setCefrLevel(incoming.cefrLevel());
                sense.setGrammarInfo(incoming.grammarInfo());
                sense.setDefinition(incoming.definition());
                sense.setSource(incoming.source());
                sense.setImportanceScore(incoming.importanceScore());
                existingSenses.add(sense);
            } else {
                if (sense.getCefrLevel() == null) sense.setCefrLevel(incoming.cefrLevel());
                if (sense.getGrammarInfo() == null) sense.setGrammarInfo(incoming.grammarInfo());
                if (sense.getPartOfSpeech() == null) sense.setPartOfSpeech(incoming.partOfSpeech());
                sense.setImportanceScore(Math.max(sense.getImportanceScore(), incoming.importanceScore()));
            }

            Map<String, ExampleDto> examples = new LinkedHashMap<>();
            readExamples(sense.getExamplesJson()).forEach(e -> examples.put(e.text(), e));
            for (String text : incoming.examples()) {
                examples.putIfAbsent(text, knownTranslations.getOrDefault(
                        text, new ExampleDto(text, null, null)));
            }
            sense.setExamplesJson(writeJson(examples.values()));

            LinkedHashSet<String> synonyms = new LinkedHashSet<>(
                    readList(sense.getSynonymsJson(), new TypeReference<List<String>>() {}));
            synonyms.addAll(incoming.synonyms());
            sense.setSynonymsJson(writeJson(synonyms.stream().limit(12).toList()));
            LinkedHashSet<String> antonyms = new LinkedHashSet<>(
                    readList(sense.getAntonymsJson(), new TypeReference<List<String>>() {}));
            antonyms.addAll(incoming.antonyms());
            sense.setAntonymsJson(writeJson(antonyms.stream().limit(12).toList()));
            senseRepository.save(sense);
        }

        for (ParsedRelated incoming : lookup.relations()) {
            WordRelationEntity relation = relationRepository
                    .findByWordIdAndRelatedWordIgnoreCase(word.getId(), incoming.relatedWord())
                    .orElse(null);
            if (relation != null && relation.getRelationType().equals("EXTRACTED")) {
                continue;
            }
            if (relation == null) {
                relation = new WordRelationEntity();
                relation.setWord(word);
                relation.setRelatedWord(incoming.relatedWord());
                relation.setRelationType(incoming.relationType());
            }
            if (incoming.partOfSpeech() != null) relation.setPartOfSpeech(incoming.partOfSpeech());
            if (incoming.shortDefinition() != null) relation.setShortDefinition(incoming.shortDefinition());
            if (incoming.example() != null && !incoming.example().equals(relation.getExample())) {
                relation.setExample(incoming.example());
                relation.setExampleTranslation(null);
            }
            ExampleDto translated = incoming.example() == null ? null : knownTranslations.get(incoming.example());
            if (translated != null) relation.setExampleTranslation(translated.translation());
            relation.setFrequency(Math.max(relation.getFrequency(), incoming.frequency()));
            relationRepository.save(relation);
        }
    }

    private boolean sameSense(WordSenseEntity sense, RankedSense incoming) {
        if (sense.getPartOfSpeech() != null && incoming.partOfSpeech() != null
                && !sense.getPartOfSpeech().equalsIgnoreCase(incoming.partOfSpeech())) {
            return false;
        }
        String left = sense.getDefinition().replaceAll("\\s+", " ").trim();
        String right = incoming.definition().replaceAll("\\s+", " ").trim();
        return left.equalsIgnoreCase(right);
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

        knownHeadwords();
        List<RelationDto> relations = relationRepository.findByWordIdOrderByFrequencyDescIdAsc(w.getId()).stream()
                .map(r -> new RelationDto(
                        r.getId(),
                        r.getRelatedWord(),
                        r.getPartOfSpeech(),
                        r.getRelationType(),
                        r.getShortDefinition(),
                        r.getExample(),
                        r.getExampleTranslation(),
                        headwordIdCache.get(r.getRelatedWord().toLowerCase(Locale.ROOT))
                ))
                .toList();

        Set<String> senseSources = senses.stream()
                .map(SenseDto::source)
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        LinkedHashSet<String> sources = new LinkedHashSet<>();
        for (String source : readList(w.getSourcesJson(), new TypeReference<List<String>>() {})) {
            if (dictionaryRank(source) >= 100 || senseSources.contains(source)) {
                sources.add(source);
            }
        }
        for (String source : DICTIONARY_PRIORITY) {
            if (senseSources.contains(source)) {
                sources.add(source);
            }
        }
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
                List.copyOf(sources),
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

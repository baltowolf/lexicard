package com.lexicard.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lexicard.dictionary.DictionaryClient;
import com.lexicard.dictionary.DictionaryModels.AggregatedLookup;
import com.lexicard.dictionary.DictionaryModels.ParsedRelated;
import com.lexicard.dictionary.DictionaryModels.RankedSense;
import com.lexicard.dictionary.WordNormalizer;
import com.lexicard.dto.LexicardDtos.*;
import com.lexicard.model.ReviewRating;
import com.lexicard.model.WordEntity;
import com.lexicard.model.WordRelationEntity;
import com.lexicard.model.WordSenseEntity;
import com.lexicard.repository.WordRelationRepository;
import com.lexicard.repository.WordRepository;
import com.lexicard.repository.WordSenseRepository;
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

    private static final int MAX_HEADWORD_LENGTH = 255;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final WordRepository wordRepository;
    private final WordSenseRepository senseRepository;
    private final WordRelationRepository relationRepository;
    private final DictionaryClient dictionaryClient;
    private final WordNormalizer normalizer;
    private final ObjectMapper objectMapper;

    public WordService(
            WordRepository wordRepository,
            WordSenseRepository senseRepository,
            WordRelationRepository relationRepository,
            DictionaryClient dictionaryClient,
            WordNormalizer normalizer,
            ObjectMapper objectMapper
    ) {
        this.wordRepository = wordRepository;
        this.senseRepository = senseRepository;
        this.relationRepository = relationRepository;
        this.dictionaryClient = dictionaryClient;
        this.normalizer = normalizer;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public AddWordResponse addWord(String rawQuery, boolean force) {
        String cleaned = normalizer.clean(rawQuery);
        if (cleaned.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Введите слово или словосочетание");
        }

        // Check existing candidates first to avoid unnecessary external calls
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
            applyLookup(entity, lookup);
            WordEntity saved = wordRepository.save(entity);
            saveSensesAndRelations(saved, lookup);

            String msg = lookup.headword().equalsIgnoreCase(cleaned)
                    ? "Карточка добавлена"
                    : "Приведено к начальной форме «" + lookup.headword() + "» и добавлено";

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

            return new AddWordResponse(true, false, headword, "Добавлено как своя карточка", toDto(saved), List.of());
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

            // The saved translation becomes the only sense. Single-word cards also keep it in the note,
            // because "refresh" replaces senses with dictionary data and would otherwise lose it.
            WordEntity entity = new WordEntity();
            entity.setHeadword(headword);
            entity.setPhrase(headword.contains(" "));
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
            sense.setExamplesJson(writeJson(List.of()));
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

        applyLookup(w, lookup);
        wordRepository.save(w);
        senseRepository.deleteByWordId(w.getId());
        relationRepository.deleteByWordId(w.getId());
        senseRepository.flush();
        relationRepository.flush();
        saveSensesAndRelations(w, lookup);
        return toDto(w);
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
        entity.setSourcesJson(writeJson(lookup.sources()));
        entity.setCollocationsJson(writeJson(lookup.collocations()));
        entity.setSynonymsJson(writeJson(lookup.synonyms()));
        entity.setIdiomsJson(writeJson(lookup.idioms()));
    }

    private void saveSensesAndRelations(WordEntity word, AggregatedLookup lookup) {
        int order = 1;
        for (RankedSense s : lookup.senses()) {
            WordSenseEntity se = new WordSenseEntity();
            se.setWord(word);
            se.setSortOrder(order++);
            se.setPartOfSpeech(s.partOfSpeech());
            se.setCefrLevel(s.cefrLevel());
            se.setGrammarInfo(s.grammarInfo());
            se.setDefinition(s.definition());
            se.setExamplesJson(writeJson(s.examples()));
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
            re.setFrequency(r.frequency());
            relationRepository.save(re);
        }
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
                        readList(s.getExamplesJson(), new TypeReference<>() {}),
                        s.getSource(),
                        s.getImportanceScore()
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
                        wordRepository.findByHeadwordIgnoreCase(r.getRelatedWord()).map(WordEntity::getId).orElse(null)
                ))
                .toList();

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
                relations
        );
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

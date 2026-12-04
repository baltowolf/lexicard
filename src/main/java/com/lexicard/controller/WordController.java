package com.lexicard.controller;

import com.lexicard.dto.LexicardDtos.*;
import com.lexicard.service.WordService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
public class WordController {

    private final WordService wordService;

    public WordController(WordService wordService) {
        this.wordService = wordService;
    }

    @GetMapping("/words")
    public List<WordDto> list(@RequestParam(required = false) String q) {
        return wordService.listWords(q);
    }

    @GetMapping("/words/{id}")
    public WordDto get(@PathVariable Long id) {
        return wordService.getWord(id);
    }

    @PostMapping("/words")
    public AddWordResponse add(@Valid @RequestBody AddWordRequest request) {
        return wordService.addWord(request.query(), request.force());
    }

    @PostMapping("/words/import")
    public ImportWordsResponse importWords(@Valid @RequestBody ImportWordsRequest request) {
        return wordService.importWords(request.items());
    }

    @PatchMapping("/words/{id}/note")
    public WordDto updateNote(@PathVariable Long id, @RequestBody UpdateNoteRequest request) {
        return wordService.updateNote(id, request.note());
    }

    @PostMapping("/words/{id}/refresh")
    public WordDto refresh(@PathVariable Long id) {
        return wordService.refreshWord(id);
    }

    @PostMapping("/words/{id}/enrich")
    public WordDto retryEnrichment(@PathVariable Long id) {
        return wordService.retryEnrichment(id);
    }

    @PostMapping("/words/{id}/example-translation")
    public ExampleDto translateExample(@PathVariable Long id, @RequestBody TranslateExampleRequest request) {
        return wordService.translateExample(id, request);
    }

    @DeleteMapping("/words/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        wordService.deleteWord(id);
    }

    @GetMapping("/review/next")
    public ReviewNextResponse nextReview(
            @RequestParam(required = false) Long excludeId,
            @RequestParam(defaultValue = "false") boolean practiceAll
    ) {
        return wordService.nextReview(excludeId, practiceAll);
    }

    @PostMapping("/review/{id}")
    public WordDto submitReview(@PathVariable Long id, @Valid @RequestBody ReviewRequest request) {
        return wordService.submitReview(id, request.rating());
    }

    @GetMapping("/stats")
    public StatsDto stats() {
        return wordService.stats();
    }
}

package com.lexicard.model;

import jakarta.persistence.*;

@Entity
@Table(name = "word_senses")
public class WordSenseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "word_id", nullable = false)
    private WordEntity word;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "part_of_speech")
    private String partOfSpeech;

    @Column(name = "cefr_level")
    private String cefrLevel;

    @Column(name = "grammar_info")
    private String grammarInfo;

    @Column(nullable = false)
    private String definition;

    @Column(name = "examples_json", nullable = false)
    private String examplesJson = "[]";

    @Column(name = "synonyms_json", nullable = false)
    private String synonymsJson = "[]";

    @Column(name = "antonyms_json", nullable = false)
    private String antonymsJson = "[]";

    @Column(nullable = false)
    private String source;

    @Column(name = "importance_score", nullable = false)
    private int importanceScore;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public WordEntity getWord() { return word; }
    public void setWord(WordEntity word) { this.word = word; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
    public String getPartOfSpeech() { return partOfSpeech; }
    public void setPartOfSpeech(String partOfSpeech) { this.partOfSpeech = partOfSpeech; }
    public String getCefrLevel() { return cefrLevel; }
    public void setCefrLevel(String cefrLevel) { this.cefrLevel = cefrLevel; }
    public String getGrammarInfo() { return grammarInfo; }
    public void setGrammarInfo(String grammarInfo) { this.grammarInfo = grammarInfo; }
    public String getDefinition() { return definition; }
    public void setDefinition(String definition) { this.definition = definition; }
    public String getExamplesJson() { return examplesJson; }
    public void setExamplesJson(String examplesJson) { this.examplesJson = examplesJson; }
    public String getSynonymsJson() { return synonymsJson; }
    public void setSynonymsJson(String synonymsJson) { this.synonymsJson = synonymsJson; }
    public String getAntonymsJson() { return antonymsJson; }
    public void setAntonymsJson(String antonymsJson) { this.antonymsJson = antonymsJson; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public int getImportanceScore() { return importanceScore; }
    public void setImportanceScore(int importanceScore) { this.importanceScore = importanceScore; }
}

package com.lexicard.model;

import jakarta.persistence.*;

@Entity
@Table(name = "word_relations")
public class WordRelationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "word_id", nullable = false)
    private WordEntity word;

    @Column(name = "related_word", nullable = false)
    private String relatedWord;

    @Column(name = "part_of_speech")
    private String partOfSpeech;

    @Column(name = "relation_type", nullable = false)
    private String relationType = "DERIVATION";

    @Column(name = "short_definition")
    private String shortDefinition;

    private String example;

    @Column(name = "example_translation")
    private String exampleTranslation;

    @Column(nullable = false)
    private double frequency;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public WordEntity getWord() { return word; }
    public void setWord(WordEntity word) { this.word = word; }
    public String getRelatedWord() { return relatedWord; }
    public void setRelatedWord(String relatedWord) { this.relatedWord = relatedWord; }
    public String getPartOfSpeech() { return partOfSpeech; }
    public void setPartOfSpeech(String partOfSpeech) { this.partOfSpeech = partOfSpeech; }
    public String getRelationType() { return relationType; }
    public void setRelationType(String relationType) { this.relationType = relationType; }
    public String getShortDefinition() { return shortDefinition; }
    public void setShortDefinition(String shortDefinition) { this.shortDefinition = shortDefinition; }
    public String getExample() { return example; }
    public void setExample(String example) { this.example = example; }
    public String getExampleTranslation() { return exampleTranslation; }
    public void setExampleTranslation(String exampleTranslation) { this.exampleTranslation = exampleTranslation; }
    public double getFrequency() { return frequency; }
    public void setFrequency(double frequency) { this.frequency = frequency; }
}

CREATE TABLE words (
    id              BIGSERIAL PRIMARY KEY,
    headword        VARCHAR(255) NOT NULL UNIQUE,
    original_input  VARCHAR(255),
    is_phrase       BOOLEAN NOT NULL DEFAULT FALSE,
    ipa_uk          VARCHAR(120),
    ipa_us          VARCHAR(120),
    audio_uk_url    TEXT,
    audio_us_url    TEXT,
    cefr_level      VARCHAR(10),
    sources_json    TEXT NOT NULL DEFAULT '[]',
    collocations_json TEXT NOT NULL DEFAULT '[]',
    synonyms_json   TEXT NOT NULL DEFAULT '[]',
    idioms_json     TEXT NOT NULL DEFAULT '[]',
    note            TEXT,
    mastery_score   INT NOT NULL DEFAULT 0,
    review_count    INT NOT NULL DEFAULT 0,
    forgot_count    INT NOT NULL DEFAULT 0,
    interval_minutes INT NOT NULL DEFAULT 0,
    last_rating     VARCHAR(16),
    next_review_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    last_reviewed_at TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_words_next_review ON words (next_review_at, mastery_score);
CREATE INDEX idx_words_created_at ON words (created_at DESC);

CREATE TABLE word_senses (
    id              BIGSERIAL PRIMARY KEY,
    word_id         BIGINT NOT NULL REFERENCES words(id) ON DELETE CASCADE,
    sort_order      INT NOT NULL,
    part_of_speech  VARCHAR(60),
    cefr_level      VARCHAR(10),
    grammar_info    VARCHAR(100),
    definition      TEXT NOT NULL,
    examples_json   TEXT NOT NULL DEFAULT '[]',
    source          VARCHAR(40) NOT NULL,
    importance_score INT NOT NULL DEFAULT 0
);

CREATE INDEX idx_word_senses_word_id ON word_senses (word_id, sort_order);

CREATE TABLE word_relations (
    id              BIGSERIAL PRIMARY KEY,
    word_id         BIGINT NOT NULL REFERENCES words(id) ON DELETE CASCADE,
    related_word    VARCHAR(255) NOT NULL,
    part_of_speech  VARCHAR(60),
    relation_type   VARCHAR(40) NOT NULL DEFAULT 'DERIVATION',
    short_definition TEXT,
    example         TEXT,
    frequency       DOUBLE PRECISION NOT NULL DEFAULT 0,
    CONSTRAINT uq_word_relations UNIQUE (word_id, related_word)
);

CREATE INDEX idx_word_relations_word_id ON word_relations (word_id);

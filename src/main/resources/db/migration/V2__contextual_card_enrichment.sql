ALTER TABLE words ADD COLUMN antonyms_json TEXT NOT NULL DEFAULT '[]';
ALTER TABLE words ADD COLUMN yandex_import BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE words ADD COLUMN extracted_from_id BIGINT;
ALTER TABLE words ADD COLUMN enrichment_status VARCHAR(16) NOT NULL DEFAULT 'PENDING';
ALTER TABLE words ADD COLUMN enrichment_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE words ADD COLUMN enrichment_error TEXT;
ALTER TABLE words ADD COLUMN dictionary_enriched_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE words ADD COLUMN next_enrichment_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW();

ALTER TABLE words
    ADD CONSTRAINT fk_words_extracted_from
    FOREIGN KEY (extracted_from_id) REFERENCES words(id) ON DELETE SET NULL;

CREATE INDEX idx_words_enrichment ON words (next_enrichment_at, enrichment_status, id);
CREATE INDEX idx_words_extracted_from ON words (extracted_from_id);

ALTER TABLE word_senses ADD COLUMN synonyms_json TEXT NOT NULL DEFAULT '[]';
ALTER TABLE word_senses ADD COLUMN antonyms_json TEXT NOT NULL DEFAULT '[]';

ALTER TABLE word_relations ADD COLUMN example_translation TEXT;

UPDATE words SET yandex_import = TRUE WHERE sources_json LIKE '%"Yandex"%';

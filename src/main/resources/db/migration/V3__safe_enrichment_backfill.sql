-- Some older imports were stored without the Yandex flag, only the sense carried the source.
UPDATE words
SET yandex_import = TRUE
WHERE yandex_import = FALSE
  AND EXISTS (
      SELECT 1
      FROM word_senses s
      WHERE s.word_id = words.id AND s.source = 'Yandex'
  );

-- Case-insensitive uniqueness is enforced by the database, not only by a pre-check in Java.
ALTER TABLE words ADD COLUMN normalized_headword VARCHAR(255);
UPDATE words SET normalized_headword = LOWER(headword);
ALTER TABLE words ALTER COLUMN normalized_headword SET NOT NULL;
CREATE UNIQUE INDEX uq_words_normalized_headword ON words (normalized_headword);

-- Cards completed by the previous, lossy algorithm must be rebuilt with the safe merge.
-- Cards that are still PENDING/PROCESSING were never touched by the old code and continue normally.
UPDATE words
SET enrichment_status = 'PENDING',
    enrichment_attempts = 0,
    enrichment_error = NULL,
    dictionary_enriched_at = NULL,
    next_enrichment_at = NOW()
WHERE enrichment_status IN ('DONE', 'FAILED');

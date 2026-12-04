-- Only one dictionary supplies definitions for a card. Cambridge has priority,
-- then Oxford, FreeDict and Wiktionary; lower-priority senses are removed.
DELETE FROM word_senses
WHERE source IN ('Cambridge', 'Oxford', 'FreeDict', 'Wiktionary')
  AND EXISTS (
      SELECT 1
      FROM word_senses preferred
      WHERE preferred.word_id = word_senses.word_id
        AND preferred.source IN ('Cambridge', 'Oxford', 'FreeDict', 'Wiktionary')
        AND CASE preferred.source
                WHEN 'Cambridge' THEN 1
                WHEN 'Oxford' THEN 2
                WHEN 'FreeDict' THEN 3
                ELSE 4
            END
          < CASE word_senses.source
                WHEN 'Cambridge' THEN 1
                WHEN 'Oxford' THEN 2
                WHEN 'FreeDict' THEN 3
                ELSE 4
            END
  );

-- Sentence cards are consolidated into examples of the hard-word card by the
-- application on startup. Clear obsolete links immediately.
UPDATE words
SET extracted_from_id = NULL
WHERE extracted_from_id IS NOT NULL;

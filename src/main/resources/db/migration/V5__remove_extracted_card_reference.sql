-- The "extracted from card" link is no longer shown: the source sentence or phrase
-- is stored directly as an example on the target card.
UPDATE words
SET extracted_from_id = NULL
WHERE extracted_from_id IS NOT NULL;

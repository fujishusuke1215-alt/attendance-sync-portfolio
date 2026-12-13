ALTER TABLE event_series
    ADD COLUMN last_occurrence_number bigint NOT NULL DEFAULT 0 CHECK (last_occurrence_number >= 0);

ALTER TABLE event_occurrences
    ADD COLUMN occurrence_number bigint,
    ADD COLUMN hidden_at timestamptz;

WITH numbered AS (
    SELECT id, row_number() OVER (PARTITION BY series_id ORDER BY start_date, id) AS number
    FROM event_occurrences
)
UPDATE event_occurrences o
SET occurrence_number = numbered.number
FROM numbered
WHERE numbered.id = o.id;

UPDATE event_series s
SET last_occurrence_number = existing.last_number
FROM (
    SELECT series_id, max(occurrence_number) AS last_number
    FROM event_occurrences
    GROUP BY series_id
) existing
WHERE existing.series_id = s.id;

ALTER TABLE event_occurrences
    ALTER COLUMN occurrence_number SET NOT NULL,
    ADD CHECK (occurrence_number > 0),
    ADD UNIQUE (series_id, occurrence_number);

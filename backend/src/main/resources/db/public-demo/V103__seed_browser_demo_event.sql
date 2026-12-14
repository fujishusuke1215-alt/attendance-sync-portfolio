INSERT INTO event_series (id, name, created_by)
VALUES (
    '30000000-0000-4000-8000-000000000001',
    '架空の月例イベント',
    '00000000-0000-4000-8000-000000000005'
);

WITH today_in_japan AS (
    SELECT (clock_timestamp() AT TIME ZONE 'Asia/Tokyo')::date AS event_date
)
INSERT INTO event_occurrences (
    id, series_id, occurrence_number, name, start_date, end_date, created_by
)
SELECT
    '40000000-0000-4000-8000-000000000001',
    '30000000-0000-4000-8000-000000000001',
    1,
    'ブラウザーデモ開催回',
    event_date,
    event_date,
    '00000000-0000-4000-8000-000000000005'
FROM today_in_japan;

UPDATE event_series
SET last_occurrence_number = 1
WHERE id = '30000000-0000-4000-8000-000000000001';

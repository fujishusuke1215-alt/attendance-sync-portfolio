ALTER TABLE event_series ADD COLUMN edit_revision bigint NOT NULL DEFAULT 0 CHECK (edit_revision >= 0);
ALTER TABLE event_occurrences ADD COLUMN edit_revision bigint NOT NULL DEFAULT 0 CHECK (edit_revision >= 0);

CREATE TABLE event_edit_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id uuid NOT NULL REFERENCES employees(id),
    series_id uuid NOT NULL REFERENCES event_series(id),
    occurrence_id uuid REFERENCES event_occurrences(id),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    previous_name text NOT NULL,
    new_name text NOT NULL,
    previous_start_date date,
    previous_end_date date,
    new_start_date date,
    new_end_date date,
    CHECK ((occurrence_id IS NULL AND previous_start_date IS NULL AND previous_end_date IS NULL
            AND new_start_date IS NULL AND new_end_date IS NULL)
        OR (occurrence_id IS NOT NULL AND previous_start_date IS NOT NULL AND previous_end_date IS NOT NULL
            AND new_start_date IS NOT NULL AND new_end_date IS NOT NULL))
);

CREATE INDEX event_edit_audit_series_idx ON event_edit_audit(series_id, id DESC);

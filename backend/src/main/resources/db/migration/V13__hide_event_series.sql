ALTER TABLE event_series ADD COLUMN hidden_at timestamptz;

CREATE TABLE event_series_visibility_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    series_id uuid NOT NULL REFERENCES event_series(id),
    actor_id uuid NOT NULL REFERENCES employees(id),
    action text NOT NULL CHECK (action IN ('hide', 'restore')),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX event_series_visibility_audit_series_idx
    ON event_series_visibility_audit (series_id, id DESC);

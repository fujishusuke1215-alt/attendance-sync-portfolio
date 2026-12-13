-- A null nonce permanently revokes this issuance while retaining its revision.
ALTER TABLE event_qrs ALTER COLUMN nonce DROP NOT NULL;

UPDATE event_qrs q SET nonce = NULL
FROM event_occurrences o
WHERE o.id = q.occurrence_id AND o.hidden_at IS NOT NULL;

CREATE TABLE event_occurrence_visibility_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurrence_id uuid NOT NULL REFERENCES event_occurrences(id),
    actor_id uuid NOT NULL REFERENCES employees(id),
    action text NOT NULL CHECK (action IN ('hide', 'restore')),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX event_occurrence_visibility_audit_occurrence_idx
    ON event_occurrence_visibility_audit (occurrence_id, id DESC);

CREATE TABLE event_qrs (
    occurrence_id uuid PRIMARY KEY REFERENCES event_occurrences(id),
    revision bigint NOT NULL CHECK (revision > 0),
    nonce uuid NOT NULL,
    issued_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE event_qr_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurrence_id uuid NOT NULL REFERENCES event_occurrences(id),
    actor_id uuid NOT NULL REFERENCES employees(id),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    action text NOT NULL CHECK (action IN ('issue', 'rotate')),
    outcome text NOT NULL CHECK (outcome IN ('changed', 'denied', 'conflict', 'ended')),
    revision bigint CHECK (revision >= 0),
    CHECK ((outcome = 'denied') = (revision IS NULL))
);

CREATE INDEX event_qr_audit_occurrence_idx ON event_qr_audit(occurrence_id, id DESC);

CREATE TABLE event_attendances (
    occurrence_id uuid NOT NULL REFERENCES event_occurrences(id),
    employee_id uuid NOT NULL REFERENCES employees(id),
    attendance_date date NOT NULL,
    recorded_at timestamptz NOT NULL,
    PRIMARY KEY (occurrence_id, employee_id, attendance_date),
    CHECK (attendance_date = (recorded_at AT TIME ZONE 'Asia/Tokyo')::date)
);

CREATE INDEX event_attendances_occurrence_date_idx
    ON event_attendances(occurrence_id, attendance_date);

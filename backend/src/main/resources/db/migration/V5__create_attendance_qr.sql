CREATE TABLE attendance_qr (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    revision bigint NOT NULL CHECK (revision >= 0),
    nonce uuid,
    issued_at timestamptz,
    CHECK ((revision = 0) = (nonce IS NULL)),
    CHECK ((nonce IS NULL) = (issued_at IS NULL))
);

INSERT INTO attendance_qr (revision) VALUES (0);

CREATE TABLE attendance_qr_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    action text NOT NULL CHECK (action IN ('issue', 'rotate')),
    outcome text NOT NULL CHECK (outcome IN ('changed', 'denied', 'conflict')),
    revision bigint,
    CHECK ((outcome = 'denied') = (revision IS NULL)),
    CHECK (revision >= 0)
);

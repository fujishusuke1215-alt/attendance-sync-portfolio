CREATE TABLE demo_workspace_sessions (
    workspace_id uuid PRIMARY KEY,
    cookie_hash char(64) NOT NULL UNIQUE,
    schema_name text NOT NULL UNIQUE,
    selected_employee text,
    status text NOT NULL CHECK (status IN ('initializing', 'ready')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    last_seen_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX demo_workspace_sessions_expiry_idx
    ON demo_workspace_sessions (last_seen_at)
    WHERE status = 'ready';

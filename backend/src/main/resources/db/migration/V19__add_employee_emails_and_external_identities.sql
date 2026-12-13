ALTER TABLE employees
    ADD COLUMN source_email_normalized text;

CREATE INDEX employees_source_email_normalized_idx
    ON employees (source_email_normalized)
    WHERE source_email_normalized IS NOT NULL;

CREATE TABLE employee_external_identities (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    object_id uuid NOT NULL,
    state text NOT NULL CHECK (state IN ('pending', 'linked', 'disabled')),
    employee_id uuid REFERENCES employees(id),
    verified_email_normalized text,
    display_name text NOT NULL CHECK (length(btrim(display_name)) > 0),
    merged_check_in_count integer NOT NULL DEFAULT 0 CHECK (merged_check_in_count >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    linked_at timestamptz,
    CONSTRAINT employee_external_identities_subject_unique UNIQUE (tenant_id, object_id),
    CONSTRAINT employee_external_identities_state_link_check CHECK (
        (state = 'pending' AND employee_id IS NULL)
        OR (state = 'linked' AND employee_id IS NOT NULL)
        OR state = 'disabled'
    )
);

CREATE UNIQUE INDEX employee_external_identities_employee_unique_idx
    ON employee_external_identities (employee_id)
    WHERE employee_id IS NOT NULL;

CREATE INDEX employee_external_identities_pending_email_idx
    ON employee_external_identities (verified_email_normalized)
    WHERE state = 'pending' AND verified_email_normalized IS NOT NULL;

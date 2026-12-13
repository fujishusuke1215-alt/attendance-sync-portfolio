CREATE TABLE permission_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    actor_id uuid,
    target_employee_id uuid,
    department_id text,
    action text NOT NULL CHECK (action IN (
        'permissions_read', 'audit_read', 'administrator_grant', 'administrator_revoke',
        'view_grant', 'view_revoke', 'recovery_grant'
    )),
    outcome text NOT NULL CHECK (outcome IN ('changed', 'denied', 'blocked')),
    CHECK ((actor_id IS NULL) = (action = 'recovery_grant')),
    CHECK (outcome = 'denied' OR target_employee_id IS NOT NULL),
    CHECK (action NOT IN ('permissions_read', 'audit_read') OR outcome = 'denied'),
    CHECK (outcome <> 'blocked' OR action = 'administrator_revoke'),
    CHECK (action <> 'recovery_grant' OR outcome = 'changed')
);

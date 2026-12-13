ALTER TABLE employees
    ADD COLUMN source_employee_code text,
    ADD COLUMN source_position_code text;

CREATE UNIQUE INDEX employees_source_employee_code_unique
    ON employees (source_employee_code)
    WHERE source_employee_code IS NOT NULL;

ALTER TABLE departments
    ADD COLUMN source_department_code text,
    ADD COLUMN active boolean NOT NULL DEFAULT true;

CREATE UNIQUE INDEX departments_source_department_code_unique
    ON departments (source_department_code)
    WHERE source_department_code IS NOT NULL;

ALTER TABLE employee_department_memberships
    ADD COLUMN active boolean NOT NULL DEFAULT true,
    ADD COLUMN deactivated_at timestamptz,
    ADD CONSTRAINT employee_department_memberships_state
        CHECK (active = (deactivated_at IS NULL));

CREATE INDEX employee_department_memberships_active_idx
    ON employee_department_memberships (department_id, employee_id)
    WHERE active = true;

CREATE TABLE department_sync_view_grants (
    viewer_id uuid NOT NULL REFERENCES employees (id),
    department_id text NOT NULL REFERENCES departments (id),
    source_position_code text NOT NULL CHECK (length(btrim(source_position_code)) > 0),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (viewer_id, department_id)
);

CREATE INDEX department_sync_view_grants_department_idx
    ON department_sync_view_grants (department_id, viewer_id);

CREATE OR REPLACE FUNCTION attendance_viewable_departments(requesting_employee uuid)
RETURNS TABLE (department_id text)
LANGUAGE sql
STABLE
AS $$
    WITH RECURSIVE direct_grants(department_id) AS (
        SELECT manual_grant.department_id
        FROM department_view_grants AS manual_grant
        WHERE manual_grant.viewer_id = requesting_employee
        UNION
        SELECT sync_grant.department_id
        FROM department_sync_view_grants AS sync_grant
        WHERE sync_grant.viewer_id = requesting_employee
    ), permitted(id) AS (
        SELECT direct_grant.department_id
        FROM direct_grants AS direct_grant
        JOIN departments AS department
            ON department.id = direct_grant.department_id AND department.active
        JOIN employees AS viewer
            ON viewer.id = requesting_employee AND viewer.active
        UNION
        SELECT child.id
        FROM departments AS child
        JOIN permitted AS parent ON child.parent_id = parent.id
        WHERE child.active
    )
    SELECT id FROM permitted;
$$;

CREATE OR REPLACE FUNCTION attendance_viewable_memberships(requesting_employee uuid)
RETURNS TABLE (employee_id uuid, department_id text)
LANGUAGE sql
STABLE
AS $$
    SELECT membership.employee_id, membership.department_id
    FROM attendance_viewable_departments(requesting_employee) AS permitted
    JOIN employee_department_memberships AS membership
        ON membership.department_id = permitted.department_id AND membership.active
    JOIN departments AS department
        ON department.id = membership.department_id AND department.active
    JOIN employees AS member
        ON member.id = membership.employee_id AND member.active;
$$;

DO $$
DECLARE
    constraint_name text;
BEGIN
    SELECT constraint_row.conname INTO constraint_name
    FROM pg_constraint AS constraint_row
    WHERE constraint_row.conrelid = 'permission_audit'::regclass
      AND constraint_row.contype = 'c'
      AND pg_get_constraintdef(constraint_row.oid) LIKE '%target_employee_id IS NOT NULL%'
    LIMIT 1;
    IF constraint_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE permission_audit DROP CONSTRAINT %I', constraint_name);
    END IF;

    SELECT constraint_row.conname INTO constraint_name
    FROM pg_constraint AS constraint_row
    WHERE constraint_row.conrelid = 'permission_audit'::regclass
      AND constraint_row.contype = 'c'
      AND position('blocked' IN pg_get_constraintdef(constraint_row.oid)) > 0
      AND position('administrator_revoke' IN pg_get_constraintdef(constraint_row.oid)) > 0
    LIMIT 1;
    IF constraint_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE permission_audit DROP CONSTRAINT %I', constraint_name);
    END IF;
END $$;

ALTER TABLE permission_audit DROP CONSTRAINT permission_audit_action_check;
ALTER TABLE permission_audit ADD CONSTRAINT permission_audit_action_check CHECK (action IN (
    'permissions_read', 'audit_read', 'administrator_grant', 'administrator_revoke',
    'view_grant', 'view_revoke', 'recovery_grant', 'event_organizer_grant',
    'event_organizer_revoke', 'employee_deactivated', 'employee_reactivated',
    'sync_scope_grant', 'sync_scope_revoke', 'organization_sync'
));
ALTER TABLE permission_audit ADD CONSTRAINT permission_audit_sync_target_check
    CHECK (outcome = 'denied' OR target_employee_id IS NOT NULL OR action = 'organization_sync');
ALTER TABLE permission_audit ADD CONSTRAINT permission_audit_blocked_action_check
    CHECK (outcome <> 'blocked' OR action IN ('administrator_revoke', 'organization_sync'));

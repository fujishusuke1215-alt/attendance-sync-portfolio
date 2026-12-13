CREATE TABLE employees (
    id uuid PRIMARY KEY,
    display_name text NOT NULL CHECK (length(btrim(display_name)) > 0),
    active boolean NOT NULL DEFAULT true
);

CREATE TABLE departments (
    id text PRIMARY KEY CHECK (length(btrim(id)) > 0),
    display_name text NOT NULL CHECK (length(btrim(display_name)) > 0),
    parent_id text REFERENCES departments (id),
    CHECK (id <> parent_id)
);

CREATE INDEX departments_parent_idx ON departments (parent_id);

CREATE TABLE employee_department_memberships (
    employee_id uuid NOT NULL REFERENCES employees (id),
    department_id text NOT NULL REFERENCES departments (id),
    PRIMARY KEY (employee_id, department_id)
);

CREATE INDEX employee_department_by_department_idx
    ON employee_department_memberships (department_id, employee_id);

CREATE TABLE employee_administrators (
    employee_id uuid PRIMARY KEY REFERENCES employees (id)
);

CREATE TABLE department_view_grants (
    viewer_id uuid NOT NULL REFERENCES employees (id),
    department_id text NOT NULL REFERENCES departments (id),
    PRIMARY KEY (viewer_id, department_id)
);

CREATE FUNCTION attendance_viewable_departments(requesting_employee uuid)
RETURNS TABLE (department_id text)
LANGUAGE sql
STABLE
AS $$
    WITH RECURSIVE permitted(id) AS (
        SELECT grants.department_id
        FROM department_view_grants AS grants
        JOIN employees AS viewer ON viewer.id = grants.viewer_id AND viewer.active
        WHERE grants.viewer_id = requesting_employee
        UNION
        SELECT child.id
        FROM departments AS child
        JOIN permitted AS parent ON child.parent_id = parent.id
    )
    SELECT id FROM permitted;
$$;

CREATE FUNCTION attendance_viewable_memberships(requesting_employee uuid)
RETURNS TABLE (employee_id uuid, department_id text)
LANGUAGE sql
STABLE
AS $$
    SELECT membership.employee_id, membership.department_id
    FROM attendance_viewable_departments(requesting_employee) AS permitted
    JOIN employee_department_memberships AS membership
        ON membership.department_id = permitted.department_id
    JOIN employees AS member ON member.id = membership.employee_id AND member.active;
$$;

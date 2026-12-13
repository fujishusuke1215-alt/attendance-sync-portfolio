CREATE TABLE event_organizers (
    employee_id uuid PRIMARY KEY REFERENCES employees (id)
);

CREATE FUNCTION event_attendance_is_organizer(requesting_employee uuid)
RETURNS boolean
LANGUAGE sql
STABLE
AS $$
    SELECT EXISTS (
        SELECT 1
        FROM event_organizers AS organizer
        JOIN employees AS employee ON employee.id = organizer.employee_id AND employee.active
        WHERE organizer.employee_id = requesting_employee
    );
$$;

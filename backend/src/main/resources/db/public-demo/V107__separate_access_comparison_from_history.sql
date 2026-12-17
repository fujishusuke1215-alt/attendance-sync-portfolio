-- V104 seeds two weekdays of history for the previous month. Near the start of
-- a month this can give even the entry-only example a check-in. Keep every
-- historical punch and use a free weekday of the same period for the example.
-- Browser workspaces are seeded once, before they become available.
WITH overlap AS (
    SELECT a.import_id, a.entry_date, i.period_start
    FROM access_log_entries a
    JOIN access_log_imports i ON i.id = a.import_id AND i.status = 'active'
    JOIN attendance_check_ins c ON c.employee_id = a.employee_id AND c.attendance_date = a.entry_date
    JOIN zac_attendance_sync_state s ON s.employee_id = c.employee_id AND s.attendance_date = c.attendance_date
    WHERE a.import_id = '50000000-0000-4000-8000-000000000001'
      AND a.employee_id = '00000000-0000-4000-8000-000000000017'
      AND s.state = 'succeeded' AND s.attempt_count = 0
), available AS (
    SELECT overlap.*, day::date AS sample_date FROM overlap
    CROSS JOIN LATERAL generate_series(
        period_start::timestamp, (entry_date - 1)::timestamp, interval '1 day'
    ) AS dates(day)
    WHERE EXTRACT(ISODOW FROM day) < 6
      AND NOT EXISTS (SELECT 1 FROM attendance_holidays WHERE holiday_date = day::date)
      AND NOT EXISTS (SELECT 1 FROM attendance_check_ins WHERE attendance_date = day::date)
    ORDER BY day DESC LIMIT 1
), moved AS (
    UPDATE access_log_entries a SET entry_date = d.sample_date,
        first_entry_at = (d.sample_date + (a.first_entry_at AT TIME ZONE 'Asia/Tokyo')::time)
                             AT TIME ZONE 'Asia/Tokyo'
    FROM available d WHERE a.import_id = d.import_id AND a.entry_date = d.entry_date
    RETURNING a.entry_date
), examples AS (
    INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)
    SELECT employee_id, entry_date, (entry_date + local_time) AT TIME ZONE 'Asia/Tokyo'
    FROM (SELECT DISTINCT entry_date FROM moved) day_to_compare
    CROSS JOIN (VALUES
        ('00000000-0000-4000-8000-000000000001'::uuid, time '09:02'),
        ('00000000-0000-4000-8000-000000000009'::uuid, time '09:00'),
        ('00000000-0000-4000-8000-000000000015'::uuid, time '09:00'),
        ('00000000-0000-4000-8000-000000000016'::uuid, time '09:05'),
        ('00000000-0000-4000-8000-000000000018'::uuid, time '09:00'),
        ('00000000-0000-4000-8000-000000000020'::uuid, time '09:00')
    ) AS sample(employee_id, local_time)
    RETURNING employee_id, attendance_date
)
INSERT INTO zac_attendance_sync_state (employee_id, attendance_date, state, attempt_count, last_result_category)
SELECT employee_id, attendance_date, 'succeeded', 0, 'succeeded' FROM examples;

UPDATE public_demo_sample_revision SET revision = 3 WHERE singleton;

-- Public browser-demo samples live only in each anonymous workspace schema.
-- They are intentionally independent from the local development and PC-demo seeds.
INSERT INTO employees (id, source_employee_code, display_name, active, source_position_code)
VALUES
    ('00000000-0000-4000-8000-000000000015', 'DEMO-015', '品質保証メンバーA', true, 'STAFF'),
    ('00000000-0000-4000-8000-000000000016', 'DEMO-016', '品質保証メンバーB', true, 'STAFF'),
    ('00000000-0000-4000-8000-000000000017', 'DEMO-017', '品質保証メンバーC', true, 'STAFF'),
    ('00000000-0000-4000-8000-000000000018', 'DEMO-018', '品質保証メンバーD', true, 'STAFF'),
    ('00000000-0000-4000-8000-000000000019', 'DEMO-019', '品質保証メンバーE', true, 'STAFF'),
    ('00000000-0000-4000-8000-000000000020', 'DEMO-020', '品質保証メンバーF', true, 'STAFF')
ON CONFLICT (id) DO NOTHING;

INSERT INTO employee_department_memberships (employee_id, department_id)
VALUES
    ('00000000-0000-4000-8000-000000000015', 'quality'),
    ('00000000-0000-4000-8000-000000000016', 'quality'),
    ('00000000-0000-4000-8000-000000000017', 'quality'),
    ('00000000-0000-4000-8000-000000000018', 'quality'),
    ('00000000-0000-4000-8000-000000000019', 'quality'),
    ('00000000-0000-4000-8000-000000000020', 'quality')
ON CONFLICT (employee_id, department_id) DO NOTHING;

INSERT INTO event_series (id, name, created_by)
VALUES
    ('30000000-0000-4000-8000-000000000002', '品質保証ナレッジ会', '00000000-0000-4000-8000-000000000005'),
    ('30000000-0000-4000-8000-000000000003', '営業企画フォーラム', '00000000-0000-4000-8000-000000000005'),
    ('30000000-0000-4000-8000-000000000004', '保管済みの架空シリーズ', '00000000-0000-4000-8000-000000000005')
ON CONFLICT (id) DO NOTHING;

WITH dates AS (
    SELECT (transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::date AS today
)
INSERT INTO event_occurrences
    (id, series_id, occurrence_number, name, start_date, end_date, created_by, hidden_at)
SELECT * FROM (
    SELECT
        '40000000-0000-4000-8000-000000000002'::uuid,
        '30000000-0000-4000-8000-000000000002'::uuid,
        1::bigint,
        '今日の品質レビュー会'::text,
        today,
        today,
        '00000000-0000-4000-8000-000000000005'::uuid,
        NULL::timestamptz
    FROM dates
    UNION ALL
    SELECT
        '40000000-0000-4000-8000-000000000003'::uuid,
        '30000000-0000-4000-8000-000000000002'::uuid,
        2::bigint,
        '複数日開催の設計会'::text,
        today - 1,
        today + 1,
        '00000000-0000-4000-8000-000000000005'::uuid,
        NULL::timestamptz
    FROM dates
    UNION ALL
    SELECT
        '40000000-0000-4000-8000-000000000004'::uuid,
        '30000000-0000-4000-8000-000000000002'::uuid,
        3::bigint,
        '来週の改善共有会'::text,
        today + 7,
        today + 7,
        '00000000-0000-4000-8000-000000000005'::uuid,
        NULL::timestamptz
    FROM dates
    UNION ALL
    SELECT
        '40000000-0000-4000-8000-000000000005'::uuid,
        '30000000-0000-4000-8000-000000000002'::uuid,
        4::bigint,
        '終了した振り返り会'::text,
        today - 7,
        today - 7,
        '00000000-0000-4000-8000-000000000005'::uuid,
        NULL::timestamptz
    FROM dates
    UNION ALL
    SELECT
        '40000000-0000-4000-8000-000000000006'::uuid,
        '30000000-0000-4000-8000-000000000002'::uuid,
        5::bigint,
        '非表示の品質レビュー会'::text,
        today,
        today,
        '00000000-0000-4000-8000-000000000005'::uuid,
        clock_timestamp()
    FROM dates
    UNION ALL
    SELECT
        '40000000-0000-4000-8000-000000000007'::uuid,
        '30000000-0000-4000-8000-000000000003'::uuid,
        1::bigint,
        '営業企画の情報交換'::text,
        today,
        today,
        '00000000-0000-4000-8000-000000000005'::uuid,
        NULL::timestamptz
    FROM dates
    UNION ALL
    SELECT
        '40000000-0000-4000-8000-000000000008'::uuid,
        '30000000-0000-4000-8000-000000000004'::uuid,
        1::bigint,
        '保管済みシリーズの開催回'::text,
        today,
        today,
        '00000000-0000-4000-8000-000000000005'::uuid,
        NULL::timestamptz
    FROM dates
) occurrences;

UPDATE event_series SET last_occurrence_number = 5
WHERE id = '30000000-0000-4000-8000-000000000002';
UPDATE event_series SET last_occurrence_number = 1
WHERE id IN (
    '30000000-0000-4000-8000-000000000003',
    '30000000-0000-4000-8000-000000000004'
);
UPDATE event_series SET hidden_at = clock_timestamp()
WHERE id = '30000000-0000-4000-8000-000000000004';

-- One shared eligible workday and its import period for all comparison samples.
CREATE TEMP TABLE demo_seed_access_window ON COMMIT DROP AS WITH access_window AS (
    SELECT (transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::date AS today
), candidates AS (
    SELECT generated.day::date AS sample_date
    FROM access_window
    CROSS JOIN LATERAL generate_series(
        (access_window.today - 14)::timestamp,
        (access_window.today - 1)::timestamp,
        interval '1 day'
    ) AS generated(day)
    WHERE EXTRACT(ISODOW FROM generated.day) < 6
), segmented AS (
    SELECT sample_date,
           CASE WHEN EXTRACT(DAY FROM sample_date) <= 10
                THEN date_trunc('month', sample_date)::date
                WHEN EXTRACT(DAY FROM sample_date) <= 20
                THEN date_trunc('month', sample_date)::date + 10
                ELSE date_trunc('month', sample_date)::date + 20
           END AS period_start,
           CASE WHEN EXTRACT(DAY FROM sample_date) <= 10
                THEN date_trunc('month', sample_date)::date + 9
                WHEN EXTRACT(DAY FROM sample_date) <= 20
                THEN date_trunc('month', sample_date)::date + 19
                ELSE (date_trunc('month', sample_date) + interval '1 month - 1 day')::date
           END AS period_end
    FROM candidates
), eligible AS (
    SELECT segmented.*,
           prior.day::date AS holiday_date
    FROM segmented
    CROSS JOIN LATERAL (
        SELECT generated.day
        FROM generate_series(
            segmented.period_start::timestamp,
            (segmented.sample_date - 1)::timestamp,
            interval '1 day'
        ) AS generated(day)
        WHERE EXTRACT(ISODOW FROM generated.day) < 6
        ORDER BY generated.day DESC
        LIMIT 1
    ) prior
) SELECT * FROM eligible ORDER BY sample_date DESC LIMIT 1;

WITH dates AS (
    SELECT
        (transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::date AS today,
        date_trunc('month', transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::date AS month_start
), sample_days AS (
    -- Use completed weekdays in both months. At the start of a month only
    -- the current day is available; never create a future check-in.
    SELECT day::date AS attendance_date FROM dates
    CROSS JOIN LATERAL (
        SELECT day FROM generate_series(
            (month_start - interval '1 month')::timestamp,
            (month_start - 1)::timestamp, interval '1 day'
        ) AS days(day)
        WHERE EXTRACT(ISODOW FROM day) < 6 ORDER BY day DESC LIMIT 2
    ) previous
    UNION ALL
    SELECT day::date FROM dates
    CROSS JOIN LATERAL (
        SELECT day FROM generate_series(
            month_start::timestamp, (today - 1)::timestamp, interval '1 day'
        ) AS days(day)
        WHERE EXTRACT(ISODOW FROM day) < 6 ORDER BY day DESC LIMIT 2
    ) current_days
), historical AS (
    SELECT employee.id AS employee_id, sample_days.attendance_date,
           time '09:00' + ((right(employee.id::text, 1)::integer
               + EXTRACT(DAY FROM sample_days.attendance_date)::integer % 5) * interval '1 minute') AS local_time
    FROM employees employee CROSS JOIN sample_days CROSS JOIN dates
    WHERE employee.active
      AND employee.id BETWEEN '00000000-0000-4000-8000-000000000001'::uuid
                          AND '00000000-0000-4000-8000-000000000020'::uuid
      AND (sample_days.attendance_date < dates.month_start OR employee.id IN (
          '00000000-0000-4000-8000-000000000005',
          '00000000-0000-4000-8000-000000000006',
          '00000000-0000-4000-8000-000000000011'
      ))
), today_samples AS (
    SELECT employee.id AS employee_id, dates.today AS attendance_date,
           LEAST(time '09:00' + (right(employee.id::text, 1)::integer * interval '1 minute'),
                 date_trunc('minute', transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::time) AS local_time
    FROM employees employee CROSS JOIN dates
    WHERE employee.id IN (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000004',
        '00000000-0000-4000-8000-000000000005',
        '00000000-0000-4000-8000-000000000006',
        '00000000-0000-4000-8000-000000000009',
        '00000000-0000-4000-8000-000000000011',
        '00000000-0000-4000-8000-000000000015',
        '00000000-0000-4000-8000-000000000016',
        '00000000-0000-4000-8000-000000000018'
    )
), chosen AS (SELECT * FROM demo_seed_access_window), check_ins AS (
    SELECT employee_id, attendance_date, local_time FROM historical
    UNION ALL
    SELECT employee_id, attendance_date, local_time FROM today_samples
    UNION ALL
    SELECT '00000000-0000-4000-8000-000000000001'::uuid, chosen.sample_date, time '09:02' FROM chosen
    UNION ALL
    SELECT '00000000-0000-4000-8000-000000000009'::uuid, chosen.sample_date, time '09:00' FROM chosen
    UNION ALL
    SELECT '00000000-0000-4000-8000-000000000015'::uuid, chosen.sample_date, time '09:00' FROM chosen
    UNION ALL
    SELECT '00000000-0000-4000-8000-000000000016'::uuid, chosen.sample_date, time '09:05' FROM chosen
    UNION ALL
    SELECT '00000000-0000-4000-8000-000000000018'::uuid, chosen.sample_date, time '09:00' FROM chosen
    UNION ALL
    SELECT '00000000-0000-4000-8000-000000000020'::uuid, chosen.sample_date, time '09:00' FROM chosen
    UNION ALL
    SELECT '00000000-0000-4000-8000-000000000019'::uuid, chosen.holiday_date, time '09:05' FROM chosen
)
INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)
SELECT employee_id, attendance_date,
       (attendance_date + local_time) AT TIME ZONE 'Asia/Tokyo'
FROM check_ins
ON CONFLICT (employee_id, attendance_date) DO NOTHING;

-- Seed comparison rows as already handled sample entries so they are not batch candidates.
INSERT INTO zac_attendance_sync_state
    (employee_id, attendance_date, state, attempt_count, last_result_category)
SELECT employee_id, attendance_date, 'succeeded', 0, 'succeeded'
FROM attendance_check_ins
WHERE employee_id BETWEEN '00000000-0000-4000-8000-000000000001'::uuid
                      AND '00000000-0000-4000-8000-000000000020'::uuid
ON CONFLICT (employee_id, attendance_date) DO NOTHING;

WITH chosen AS (SELECT * FROM demo_seed_access_window)
INSERT INTO attendance_holidays (holiday_date, display_name)
SELECT holiday_date, '架空の検証休日' FROM chosen
ON CONFLICT (holiday_date) DO NOTHING;

WITH chosen AS (SELECT * FROM demo_seed_access_window)
INSERT INTO access_log_imports
    (id, period_start, period_end, uploaded_by_employee_id, status,
     source_row_count, imported_entry_count, unresolved_card_count, parse_error_count)
SELECT '50000000-0000-4000-8000-000000000001', period_start, period_end,
       '00000000-0000-4000-8000-000000000005', 'active', 8, 7, 1, 0
FROM chosen
ON CONFLICT (id) DO NOTHING;

WITH chosen AS (SELECT * FROM demo_seed_access_window)
INSERT INTO access_log_entries (import_id, employee_id, entry_date, first_entry_at)
SELECT '50000000-0000-4000-8000-000000000001'::uuid, sample.employee_id, chosen.sample_date,
       (chosen.sample_date + sample.local_time) AT TIME ZONE 'Asia/Tokyo'
FROM chosen
CROSS JOIN LATERAL (VALUES
    ('00000000-0000-4000-8000-000000000001'::uuid, time '09:06'),
    ('00000000-0000-4000-8000-000000000008'::uuid, time '09:10'),
    ('00000000-0000-4000-8000-000000000009'::uuid, time '09:00:20'),
    ('00000000-0000-4000-8000-000000000015'::uuid, time '09:00:30'),
    ('00000000-0000-4000-8000-000000000017'::uuid, time '09:10'),
    ('00000000-0000-4000-8000-000000000018'::uuid, time '09:03')
) AS sample(employee_id, local_time)
UNION ALL
SELECT '50000000-0000-4000-8000-000000000001'::uuid,
       '00000000-0000-4000-8000-000000000019', chosen.holiday_date,
       (chosen.holiday_date + time '09:05') AT TIME ZONE 'Asia/Tokyo'
FROM chosen
ON CONFLICT (import_id, employee_id, entry_date) DO NOTHING;

INSERT INTO event_attendances (occurrence_id, employee_id, attendance_date, recorded_at)
SELECT '40000000-0000-4000-8000-000000000001', attendance.employee_id,
       occurrence.start_date,
       (occurrence.start_date + LEAST(
           time '09:04', date_trunc('minute', transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::time
       )) AT TIME ZONE 'Asia/Tokyo'
FROM event_occurrences occurrence
CROSS JOIN (VALUES
    ('00000000-0000-4000-8000-000000000015'::uuid)
) AS attendance(employee_id)
WHERE occurrence.id = '40000000-0000-4000-8000-000000000001'
ON CONFLICT DO NOTHING;

WITH dates AS (
    SELECT (transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::date AS today
)
INSERT INTO event_attendances (occurrence_id, employee_id, attendance_date, recorded_at)
SELECT attendance.occurrence_id, attendance.employee_id, attendance.attendance_date,
       (attendance.attendance_date + CASE
           WHEN attendance.attendance_date = dates.today
           THEN LEAST(attendance.local_time, date_trunc('minute', transaction_timestamp() AT TIME ZONE 'Asia/Tokyo')::time)
           ELSE attendance.local_time
       END) AT TIME ZONE 'Asia/Tokyo'
FROM dates
CROSS JOIN LATERAL (VALUES
    ('40000000-0000-4000-8000-000000000002'::uuid, '00000000-0000-4000-8000-000000000001'::uuid, dates.today, time '09:03'),
    ('40000000-0000-4000-8000-000000000002'::uuid, '00000000-0000-4000-8000-000000000008'::uuid, dates.today, time '09:06'),
    ('40000000-0000-4000-8000-000000000002'::uuid, '00000000-0000-4000-8000-000000000009'::uuid, dates.today, time '09:01'),
    ('40000000-0000-4000-8000-000000000002'::uuid, '00000000-0000-4000-8000-000000000015'::uuid, dates.today, time '09:05'),
    ('40000000-0000-4000-8000-000000000002'::uuid, '00000000-0000-4000-8000-000000000016'::uuid, dates.today, time '09:08'),
    ('40000000-0000-4000-8000-000000000002'::uuid, '00000000-0000-4000-8000-000000000002'::uuid, dates.today, time '09:10'),
    ('40000000-0000-4000-8000-000000000003'::uuid, '00000000-0000-4000-8000-000000000017'::uuid, dates.today - 1, time '09:15'),
    ('40000000-0000-4000-8000-000000000003'::uuid, '00000000-0000-4000-8000-000000000016'::uuid, dates.today, time '09:12'),
    ('40000000-0000-4000-8000-000000000005'::uuid, '00000000-0000-4000-8000-000000000018'::uuid, dates.today - 7, time '09:10'),
    ('40000000-0000-4000-8000-000000000007'::uuid, '00000000-0000-4000-8000-000000000008'::uuid, dates.today, time '09:11'),
    ('40000000-0000-4000-8000-000000000008'::uuid, '00000000-0000-4000-8000-000000000015'::uuid, dates.today, time '09:11')
) AS attendance(occurrence_id, employee_id, attendance_date, local_time)
ON CONFLICT DO NOTHING;

INSERT INTO event_qrs (occurrence_id, revision, nonce)
VALUES
    ('40000000-0000-4000-8000-000000000002', 2, gen_random_uuid()),
    ('40000000-0000-4000-8000-000000000003', 1, gen_random_uuid()),
    ('40000000-0000-4000-8000-000000000004', 1, gen_random_uuid()),
    ('40000000-0000-4000-8000-000000000005', 1, gen_random_uuid()),
    ('40000000-0000-4000-8000-000000000006', 1, NULL),
    ('40000000-0000-4000-8000-000000000008', 1, NULL)
ON CONFLICT (occurrence_id) DO NOTHING;

INSERT INTO event_qr_audit (occurrence_id, actor_id, occurred_at, action, outcome, revision)
VALUES
    ('40000000-0000-4000-8000-000000000002', '00000000-0000-4000-8000-000000000005', clock_timestamp() - interval '2 days', 'issue', 'changed', 1),
    ('40000000-0000-4000-8000-000000000002', '00000000-0000-4000-8000-000000000005', clock_timestamp() - interval '1 day', 'rotate', 'changed', 2),
    ('40000000-0000-4000-8000-000000000003', '00000000-0000-4000-8000-000000000005', clock_timestamp() - interval '1 day', 'issue', 'changed', 1),
    ('40000000-0000-4000-8000-000000000005', '00000000-0000-4000-8000-000000000005', clock_timestamp() - interval '8 days', 'issue', 'changed', 1)
ON CONFLICT DO NOTHING;

INSERT INTO event_occurrence_visibility_audit (occurrence_id, actor_id, action, occurred_at)
VALUES ('40000000-0000-4000-8000-000000000006', '00000000-0000-4000-8000-000000000005', 'hide', clock_timestamp() - interval '1 day');
INSERT INTO event_series_visibility_audit (series_id, actor_id, action, occurred_at)
VALUES ('30000000-0000-4000-8000-000000000004', '00000000-0000-4000-8000-000000000005', 'hide', clock_timestamp() - interval '1 day');

INSERT INTO permission_audit (occurred_at, actor_id, target_employee_id, department_id, action, outcome)
VALUES
    (clock_timestamp() - interval '2 days', '00000000-0000-4000-8000-000000000005', '00000000-0000-4000-8000-000000000006', 'quality', 'view_grant', 'changed'),
    (clock_timestamp() - interval '1 day', '00000000-0000-4000-8000-000000000005', NULL, NULL, 'organization_sync', 'changed');

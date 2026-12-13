-- Reset only the disposable database used by integration and browser tests.
TRUNCATE zac_attendance_sync_items, zac_attendance_sync_state, zac_attendance_sync_runs,
  access_log_entries, access_log_imports, attendance_check_ins, permission_audit,
  department_view_grants, department_sync_view_grants, employee_administrators,
  attendance_qr_audit, event_series_visibility_audit, qr_print_designs,
  qr_print_backgrounds, event_attendances, event_qr_audit, event_qrs,
  event_occurrence_visibility_audit, event_edit_audit, event_occurrences,
  event_series, event_organizers;
UPDATE employees SET active = true WHERE NOT active;
UPDATE departments SET active = true WHERE NOT active;
UPDATE attendance_qr SET revision = 0, nonce = NULL, issued_at = NULL WHERE singleton;
DELETE FROM attendance_holidays;
DELETE FROM employee_department_memberships;
DELETE FROM employee_external_identities;
UPDATE employees SET source_email_normalized = NULL WHERE source_employee_code IS NOT NULL;
DELETE FROM employees
WHERE source_employee_code IS NOT NULL
  AND source_employee_code NOT IN (
      'DEMO-001', 'DEMO-002', 'DEMO-003', 'DEMO-004', 'DEMO-005',
      'DEMO-006', 'DEMO-007', 'DEMO-008', 'DEMO-009'
  );
DELETE FROM departments
WHERE id NOT IN ('service', 'general', 'planning', 'operations', 'support');

UPDATE employees SET display_name = '社員A', active = true, source_position_code = NULL
WHERE id = '00000000-0000-4000-8000-000000000001';
UPDATE employees SET display_name = '社員B', active = true, source_position_code = NULL
WHERE id = '00000000-0000-4000-8000-000000000002';
UPDATE employees SET display_name = '閲覧テスト利用者', active = true, source_position_code = NULL
WHERE id = '00000000-0000-4000-8000-000000000003';
UPDATE employees SET display_name = '法人営業部長', active = true, source_position_code = 'DEPARTMENT_HEAD'
WHERE id = '00000000-0000-4000-8000-000000000004';
UPDATE employees SET display_name = '管理者', active = true, source_position_code = 'STAFF'
WHERE id = '00000000-0000-4000-8000-000000000005';
UPDATE employees SET display_name = '閲覧範囲付き管理者', active = true, source_position_code = 'TEAM_LEAD'
WHERE id = '00000000-0000-4000-8000-000000000006';
UPDATE employees SET display_name = '部署未割当社員', active = true, source_position_code = 'STAFF'
WHERE id = '00000000-0000-4000-8000-000000000007';
UPDATE employees SET display_name = '社員C', active = true, source_position_code = 'STAFF'
WHERE id = '00000000-0000-4000-8000-000000000008';
UPDATE employees SET display_name = '社員D', active = true, source_position_code = 'STAFF'
WHERE id = '00000000-0000-4000-8000-000000000009';

UPDATE departments SET display_name = '全社', parent_id = NULL, active = true WHERE id = 'service';
UPDATE departments SET display_name = '技術本部', parent_id = 'service', active = true WHERE id = 'general';
UPDATE departments SET display_name = '営業本部', parent_id = 'service', active = true WHERE id = 'planning';
UPDATE departments SET display_name = '法人営業部', parent_id = 'planning', active = true WHERE id = 'operations';
UPDATE departments SET display_name = '東日本営業課', parent_id = 'operations', active = true WHERE id = 'support';

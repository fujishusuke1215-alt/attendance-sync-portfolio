-- Rebase the development-only seed on fictional role codes and a fictional organization tree.
UPDATE departments SET
    display_name = '全社', parent_id = NULL, source_department_code = 'FICTIONAL-COMPANY', active = true
WHERE id = 'service';
UPDATE departments SET
    display_name = '技術本部', parent_id = 'service', source_department_code = 'FICTIONAL-TECH-HQ', active = true
WHERE id = 'general';
UPDATE departments SET
    display_name = '営業本部', parent_id = 'service', source_department_code = 'FICTIONAL-SALES-HQ', active = true
WHERE id = 'planning';
UPDATE departments SET
    display_name = '法人営業部', parent_id = 'planning', source_department_code = 'FICTIONAL-CORPORATE-SALES', active = true
WHERE id = 'operations';
UPDATE departments SET
    display_name = '東日本営業課', parent_id = 'operations', source_department_code = 'FICTIONAL-SALES-EAST', active = true
WHERE id = 'support';

INSERT INTO departments (id, display_name, parent_id, source_department_code, active) VALUES
    ('sales_planning', '営業企画部', 'planning', 'FICTIONAL-SALES-PLANNING', true),
    ('sales_west', '西日本営業課', 'operations', 'FICTIONAL-SALES-WEST', true),
    ('development', '開発部', 'general', 'FICTIONAL-DEVELOPMENT', true),
    ('quality', '品質保証部', 'general', 'FICTIONAL-QUALITY', true),
    ('app_development', 'アプリ開発課', 'development', 'FICTIONAL-APP-DEVELOPMENT', true),
    ('platform_development', '基盤開発課', 'development', 'FICTIONAL-PLATFORM-DEVELOPMENT', true)
ON CONFLICT (id) DO UPDATE SET
    display_name = EXCLUDED.display_name,
    parent_id = EXCLUDED.parent_id,
    source_department_code = EXCLUDED.source_department_code,
    active = EXCLUDED.active;

UPDATE employees SET source_position_code = 'STAFF'
WHERE id IN (
    '00000000-0000-4000-8000-000000000001',
    '00000000-0000-4000-8000-000000000002',
    '00000000-0000-4000-8000-000000000003',
    '00000000-0000-4000-8000-000000000005',
    '00000000-0000-4000-8000-000000000006',
    '00000000-0000-4000-8000-000000000007',
    '00000000-0000-4000-8000-000000000008',
    '00000000-0000-4000-8000-000000000009'
);
UPDATE employees SET display_name = '法人営業部長', source_position_code = 'DEPARTMENT_HEAD'
WHERE id = '00000000-0000-4000-8000-000000000004';
UPDATE employees SET display_name = '管理者（役職による閲覧権限なし）'
WHERE id = '00000000-0000-4000-8000-000000000005';
UPDATE employees SET display_name = '閲覧範囲付き管理者'
WHERE id = '00000000-0000-4000-8000-000000000006';
UPDATE employees SET display_name = '部署未割当社員'
WHERE id = '00000000-0000-4000-8000-000000000007';
UPDATE employees SET display_name = '社員C'
WHERE id = '00000000-0000-4000-8000-000000000008';

INSERT INTO employees (id, source_employee_code, display_name, active, source_position_code) VALUES
    ('00000000-0000-4000-8000-000000000012', 'DEMO-012', '技術本部長', true, 'DIVISION_HEAD'),
    ('00000000-0000-4000-8000-000000000013', 'DEMO-013', '東日本営業課長', true, 'SECTION_HEAD'),
    ('00000000-0000-4000-8000-000000000014', 'DEMO-014', '主任', true, 'TEAM_LEAD')
ON CONFLICT (id) DO UPDATE SET
    source_employee_code = EXCLUDED.source_employee_code,
    display_name = EXCLUDED.display_name,
    active = EXCLUDED.active,
    source_position_code = EXCLUDED.source_position_code;

DELETE FROM employee_department_memberships
WHERE employee_id IN (
    '00000000-0000-4000-8000-000000000001',
    '00000000-0000-4000-8000-000000000002',
    '00000000-0000-4000-8000-000000000003',
    '00000000-0000-4000-8000-000000000004',
    '00000000-0000-4000-8000-000000000005',
    '00000000-0000-4000-8000-000000000006',
    '00000000-0000-4000-8000-000000000007',
    '00000000-0000-4000-8000-000000000008',
    '00000000-0000-4000-8000-000000000009'
);
INSERT INTO employee_department_memberships (employee_id, department_id) VALUES
    ('00000000-0000-4000-8000-000000000001', 'support'),
    ('00000000-0000-4000-8000-000000000002', 'platform_development'),
    ('00000000-0000-4000-8000-000000000004', 'operations'),
    ('00000000-0000-4000-8000-000000000005', 'general'),
    ('00000000-0000-4000-8000-000000000008', 'sales_west'),
    ('00000000-0000-4000-8000-000000000009', 'sales_planning'),
    ('00000000-0000-4000-8000-000000000009', 'operations'),
    ('00000000-0000-4000-8000-000000000009', 'quality'),
    ('00000000-0000-4000-8000-000000000012', 'general'),
    ('00000000-0000-4000-8000-000000000013', 'support'),
    ('00000000-0000-4000-8000-000000000014', 'app_development')
ON CONFLICT (employee_id, department_id) DO NOTHING;

DELETE FROM department_view_grants
WHERE (viewer_id = '00000000-0000-4000-8000-000000000004' AND department_id IN ('service', 'operations'))
   OR (viewer_id = '00000000-0000-4000-8000-000000000006' AND department_id IN ('operations', 'quality'))
   OR (viewer_id = '00000000-0000-4000-8000-000000000011' AND department_id = 'service');
INSERT INTO department_view_grants (viewer_id, department_id)
VALUES ('00000000-0000-4000-8000-000000000006', 'quality')
ON CONFLICT DO NOTHING;

UPDATE employees
SET display_name = '法人営業部長兼イベント担当者'
WHERE id = '00000000-0000-4000-8000-000000000011';

-- Rebuild only synchronization-owned grants; manual assignments remain separate.
DELETE FROM department_sync_view_grants;
INSERT INTO department_sync_view_grants (viewer_id, department_id, source_position_code) VALUES
    ('00000000-0000-4000-8000-000000000004', 'operations', 'DEPARTMENT_HEAD'),
    ('00000000-0000-4000-8000-000000000012', 'general', 'DIVISION_HEAD'),
    ('00000000-0000-4000-8000-000000000013', 'support', 'SECTION_HEAD')
ON CONFLICT (viewer_id, department_id) DO UPDATE SET
    source_position_code = EXCLUDED.source_position_code,
    updated_at = clock_timestamp();

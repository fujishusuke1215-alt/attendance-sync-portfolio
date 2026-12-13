INSERT INTO employees (id, display_name) VALUES
    ('00000000-0000-4000-8000-000000000001', '社員A'),
    ('00000000-0000-4000-8000-000000000002', '社員B'),
    ('00000000-0000-4000-8000-000000000003', '閲覧テスト利用者'),
    ('00000000-0000-4000-8000-000000000004', '法人営業部長'),
    ('00000000-0000-4000-8000-000000000005', '管理者'),
    ('00000000-0000-4000-8000-000000000006', '閲覧範囲付き管理者'),
    ('00000000-0000-4000-8000-000000000007', '部署未割当社員'),
    ('00000000-0000-4000-8000-000000000008', '社員C'),
    ('00000000-0000-4000-8000-000000000009', '社員D')
ON CONFLICT DO NOTHING;

INSERT INTO departments (id, display_name, parent_id) VALUES
    ('service', '全社', NULL),
    ('general', '技術本部', 'service'),
    ('planning', '営業本部', 'service'),
    ('operations', '法人営業部', 'planning'),
    ('support', '東日本営業課', 'operations')
ON CONFLICT DO NOTHING;

INSERT INTO employee_department_memberships (employee_id, department_id) VALUES
    ('00000000-0000-4000-8000-000000000001', 'planning'),
    ('00000000-0000-4000-8000-000000000002', 'general'),
    ('00000000-0000-4000-8000-000000000004', 'service'),
    ('00000000-0000-4000-8000-000000000005', 'general'),
    ('00000000-0000-4000-8000-000000000008', 'support'),
    ('00000000-0000-4000-8000-000000000009', 'planning'),
    ('00000000-0000-4000-8000-000000000009', 'operations'),
    ('00000000-0000-4000-8000-000000000009', 'general')
ON CONFLICT DO NOTHING;

INSERT INTO employee_administrators (employee_id) VALUES
    ('00000000-0000-4000-8000-000000000005'),
    ('00000000-0000-4000-8000-000000000006')
ON CONFLICT DO NOTHING;

INSERT INTO department_view_grants (viewer_id, department_id) VALUES
    ('00000000-0000-4000-8000-000000000004', 'service'),
    ('00000000-0000-4000-8000-000000000004', 'operations'),
    ('00000000-0000-4000-8000-000000000006', 'operations')
ON CONFLICT DO NOTHING;

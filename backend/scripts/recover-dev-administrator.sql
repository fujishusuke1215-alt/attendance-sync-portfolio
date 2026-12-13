\set ON_ERROR_STOP on
BEGIN ISOLATION LEVEL READ COMMITTED;

DO $$
BEGIN
    IF current_database() <> 'attendance_backend_dev' OR session_user <> 'attendance_dev' THEN
        RAISE EXCEPTION 'Run only against the migrated local Compose development database.';
    END IF;
    IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
        IF EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '4' AND success) THEN
            RETURN;
        END IF;
    END IF;
    RAISE EXCEPTION 'Run only against the migrated local Compose development database.';
END;
$$;

LOCK TABLE public.employee_administrators IN SHARE ROW EXCLUSIVE MODE;

DO $$
DECLARE
    demo_admin constant uuid := '00000000-0000-4000-8000-000000000005';
BEGIN
    IF EXISTS (
        SELECT 1
        FROM public.employee_administrators a
        JOIN public.employees e ON e.id = a.employee_id
        WHERE e.active
    ) THEN
        RAISE EXCEPTION 'An active administrator already exists.';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM public.employees WHERE id = demo_admin AND active) THEN
        RAISE EXCEPTION 'The initial demo administrator must exist and be active.';
    END IF;

    INSERT INTO public.employee_administrators (employee_id) VALUES (demo_admin);
    INSERT INTO public.permission_audit (target_employee_id, action, outcome)
    VALUES (demo_admin, 'recovery_grant', 'changed');
END;
$$;

COMMIT;

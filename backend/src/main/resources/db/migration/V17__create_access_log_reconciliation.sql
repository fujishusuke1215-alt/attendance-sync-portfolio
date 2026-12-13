CREATE TABLE attendance_holidays (
    holiday_date date PRIMARY KEY,
    display_name text NOT NULL CHECK (length(btrim(display_name)) > 0)
);

CREATE TABLE access_log_imports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    period_start date NOT NULL,
    period_end date NOT NULL,
    uploaded_by_employee_id uuid NOT NULL REFERENCES employees(id),
    uploaded_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL CHECK (status IN ('active', 'superseded')),
    source_row_count integer NOT NULL CHECK (source_row_count >= 0),
    imported_entry_count integer NOT NULL CHECK (imported_entry_count >= 0),
    unresolved_card_count integer NOT NULL CHECK (unresolved_card_count >= 0),
    parse_error_count integer NOT NULL CHECK (parse_error_count >= 0),
    supersedes_import_id uuid REFERENCES access_log_imports(id),
    CONSTRAINT access_log_imports_period_order CHECK (period_start <= period_end),
    CONSTRAINT access_log_imports_canonical_period CHECK (
        (EXTRACT(DAY FROM period_start) = 1
            AND period_end = date_trunc('month', period_start)::date + 9)
        OR (EXTRACT(DAY FROM period_start) = 11
            AND period_end = date_trunc('month', period_start)::date + 19)
        OR (EXTRACT(DAY FROM period_start) = 21
            AND period_end = (date_trunc('month', period_start) + interval '1 month' - interval '1 day')::date)
    )
);

CREATE UNIQUE INDEX access_log_imports_one_active_period_idx
    ON access_log_imports(period_start, period_end)
    WHERE status = 'active';
CREATE INDEX access_log_imports_uploaded_at_idx ON access_log_imports(uploaded_at DESC, id DESC);

CREATE TABLE access_log_entries (
    import_id uuid NOT NULL REFERENCES access_log_imports(id),
    employee_id uuid NOT NULL REFERENCES employees(id),
    entry_date date NOT NULL,
    first_entry_at timestamptz NOT NULL,
    PRIMARY KEY (import_id, employee_id, entry_date),
    CONSTRAINT access_log_entries_jst_date
        CHECK (entry_date = (first_entry_at AT TIME ZONE 'Asia/Tokyo')::date)
);

CREATE INDEX access_log_entries_date_employee_idx ON access_log_entries(entry_date, employee_id);

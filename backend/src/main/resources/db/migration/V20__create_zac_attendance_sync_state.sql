CREATE TABLE zac_attendance_sync_runs (
    id uuid PRIMARY KEY,
    status text NOT NULL CHECK (status IN ('running', 'completed', 'completed_with_errors', 'outcome_unknown')),
    started_at timestamp with time zone NOT NULL DEFAULT clock_timestamp(),
    finished_at timestamp with time zone,
    waiting_for_member_code_count integer NOT NULL DEFAULT 0 CHECK (waiting_for_member_code_count >= 0),
    claimed_count integer NOT NULL DEFAULT 0 CHECK (claimed_count >= 0),
    submitted_count integer NOT NULL DEFAULT 0 CHECK (submitted_count >= 0),
    succeeded_count integer NOT NULL DEFAULT 0 CHECK (succeeded_count >= 0),
    already_recorded_count integer NOT NULL DEFAULT 0 CHECK (already_recorded_count >= 0),
    retryable_failure_count integer NOT NULL DEFAULT 0 CHECK (retryable_failure_count >= 0),
    retry_exhausted_count integer NOT NULL DEFAULT 0 CHECK (retry_exhausted_count >= 0),
    outcome_unknown_count integer NOT NULL DEFAULT 0 CHECK (outcome_unknown_count >= 0),
    not_submitted_count integer NOT NULL DEFAULT 0 CHECK (not_submitted_count >= 0),
    CONSTRAINT zac_attendance_sync_run_finish_check CHECK (
        (status = 'running' AND finished_at IS NULL)
        OR (status <> 'running' AND finished_at IS NOT NULL)
    )
);

CREATE TABLE zac_attendance_sync_state (
    employee_id uuid NOT NULL,
    attendance_date date NOT NULL,
    state text NOT NULL CHECK (
        state IN ('pending', 'claimed', 'in_flight', 'succeeded', 'already_recorded',
                  'retryable_failure', 'retry_exhausted', 'outcome_unknown')
    ),
    attempt_count smallint NOT NULL DEFAULT 0 CHECK (attempt_count BETWEEN 0 AND 5),
    claimed_run_id uuid REFERENCES zac_attendance_sync_runs(id),
    last_run_id uuid REFERENCES zac_attendance_sync_runs(id),
    last_attempted_at timestamp with time zone,
    last_result_category text CHECK (
        last_result_category IS NULL OR last_result_category IN (
            'succeeded', 'already_recorded', 'row_rejected', 'transport_ambiguous',
            'response_unrecognized', 'interrupted', 'snapshot_changed'
        )
    ),
    updated_at timestamp with time zone NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (employee_id, attendance_date),
    CONSTRAINT zac_attendance_sync_state_attendance_fk
        FOREIGN KEY (employee_id, attendance_date)
        REFERENCES attendance_check_ins (employee_id, attendance_date),
    CONSTRAINT zac_attendance_sync_state_run_check CHECK (
        (state IN ('claimed', 'in_flight') AND claimed_run_id IS NOT NULL)
        OR (state NOT IN ('claimed', 'in_flight') AND claimed_run_id IS NULL)
    )
);

CREATE INDEX zac_attendance_sync_state_retry_idx
    ON zac_attendance_sync_state (state, attempt_count, attendance_date);

CREATE TABLE zac_attendance_sync_items (
    run_id uuid NOT NULL REFERENCES zac_attendance_sync_runs(id),
    employee_id uuid NOT NULL,
    attendance_date date NOT NULL,
    attempt_number smallint NOT NULL CHECK (attempt_number BETWEEN 1 AND 5),
    outcome text NOT NULL CHECK (
        outcome IN ('claimed', 'in_flight', 'succeeded', 'already_recorded',
                    'retryable_failure', 'retry_exhausted', 'outcome_unknown', 'not_submitted')
    ),
    result_category text CHECK (
        result_category IS NULL OR result_category IN (
            'succeeded', 'already_recorded', 'row_rejected', 'transport_ambiguous',
            'response_unrecognized', 'interrupted', 'snapshot_changed'
        )
    ),
    completed_at timestamp with time zone,
    PRIMARY KEY (run_id, employee_id, attendance_date),
    CONSTRAINT zac_attendance_sync_item_attendance_fk
        FOREIGN KEY (employee_id, attendance_date)
        REFERENCES attendance_check_ins (employee_id, attendance_date)
);

CREATE INDEX zac_attendance_sync_items_attendance_idx
    ON zac_attendance_sync_items (employee_id, attendance_date, completed_at);

CREATE TABLE attendance_check_ins (
    employee_id uuid NOT NULL,
    attendance_date date NOT NULL,
    checked_at timestamp with time zone NOT NULL,
    CONSTRAINT attendance_check_ins_pkey PRIMARY KEY (employee_id, attendance_date),
    CONSTRAINT attendance_check_ins_jst_date
        CHECK (attendance_date = (checked_at AT TIME ZONE 'Asia/Tokyo')::date)
);

-- A null occurrence identifies the office poster. Each event occurrence has its own poster.
CREATE TABLE qr_print_designs (
    occurrence_id uuid REFERENCES event_occurrences (id),
    revision bigint NOT NULL CHECK (revision > 0),
    width_px integer NOT NULL CHECK (width_px BETWEEN 300 AND 5000),
    height_px integer NOT NULL CHECK (height_px BETWEEN 300 AND 5000),
    headline text NOT NULL CHECK (char_length(headline) <= 60),
    guidance text NOT NULL CHECK (char_length(guidance) <= 120),
    qr_x integer NOT NULL CHECK (qr_x BETWEEN 0 AND 100),
    qr_y integer NOT NULL CHECK (qr_y BETWEEN 0 AND 100),
    qr_percent integer NOT NULL CHECK (qr_percent BETWEEN 30 AND 60),
    updated_by uuid NOT NULL REFERENCES employees (id),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE NULLS NOT DISTINCT (occurrence_id),
    CHECK (width_px * height_px <= 16000000)
);

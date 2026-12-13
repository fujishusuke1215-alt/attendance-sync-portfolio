CREATE TABLE event_series (
    id uuid PRIMARY KEY,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 200 AND btrim(name) <> ''),
    created_by uuid NOT NULL REFERENCES employees(id),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE event_occurrences (
    id uuid PRIMARY KEY,
    series_id uuid NOT NULL REFERENCES event_series(id),
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 200 AND btrim(name) <> ''),
    start_date date NOT NULL,
    end_date date NOT NULL,
    created_by uuid NOT NULL REFERENCES employees(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (start_date >= DATE '0001-01-01' AND end_date <= DATE '9999-12-31'),
    CHECK (end_date >= start_date)
);

CREATE INDEX event_occurrences_series_date_idx ON event_occurrences(series_id, start_date, id);

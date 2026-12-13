CREATE TABLE qr_print_backgrounds (
    id uuid PRIMARY KEY,
    name text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 200),
    content_type text NOT NULL CHECK (content_type IN ('image/png', 'image/jpeg')),
    image_bytes bytea NOT NULL CHECK (octet_length(image_bytes) BETWEEN 1 AND 5242880),
    width_px integer NOT NULL CHECK (width_px BETWEEN 1 AND 5000),
    height_px integer NOT NULL CHECK (height_px BETWEEN 1 AND 5000),
    created_by uuid NOT NULL REFERENCES employees(id),
    CHECK (width_px * height_px <= 16000000)
);

ALTER TABLE qr_print_designs
    ADD COLUMN background_id uuid REFERENCES qr_print_backgrounds(id),
    ADD COLUMN background_zoom integer NOT NULL DEFAULT 100 CHECK (background_zoom BETWEEN 100 AND 300),
    ADD COLUMN background_x integer NOT NULL DEFAULT 50 CHECK (background_x BETWEEN 0 AND 100),
    ADD COLUMN background_y integer NOT NULL DEFAULT 50 CHECK (background_y BETWEEN 0 AND 100);

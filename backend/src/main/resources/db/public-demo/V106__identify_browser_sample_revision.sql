-- Older browser workspaces are retained until explicitly reset or expired.
-- This marker lets the UI explain how to obtain the updated comparison data.
CREATE TABLE public_demo_sample_revision (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    revision integer NOT NULL
);
INSERT INTO public_demo_sample_revision (singleton, revision) VALUES (true, 2);

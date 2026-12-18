CREATE TABLE calculation_revision (
    id uuid PRIMARY KEY,
    series_key text NOT NULL,
    family text NOT NULL CHECK (family IN ('technical','fundamental')),
    subject uuid NOT NULL,
    variant text NOT NULL,
    market_cut timestamptz(6) NOT NULL,
    input_cut timestamptz(6) NOT NULL CHECK (input_cut >= market_cut),
    predecessor uuid REFERENCES calculation_revision(id),
    input_ids jsonb,
    input_sha256 char(64) NOT NULL,
    payload jsonb,
    payload_sha256 char(64) NOT NULL,
    known_at timestamptz(6) CHECK (known_at >= input_cut),
    retain_until timestamptz(6) NOT NULL CHECK (retain_until > input_cut),
    UNIQUE (series_key,input_cut),
    UNIQUE (predecessor)
);
CREATE INDEX calculation_query ON calculation_revision (family,subject,variant,market_cut,input_cut DESC);
CREATE INDEX calculation_witness ON calculation_revision (family,input_cut,id) WHERE known_at IS NULL;
CREATE INDEX calculation_retention ON calculation_revision (family,retain_until,id) WHERE payload IS NOT NULL;
CREATE INDEX calculation_inputs ON calculation_revision USING gin (input_ids jsonb_path_ops);

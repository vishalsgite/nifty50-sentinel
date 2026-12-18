CREATE TABLE financial_filing (
    id uuid PRIMARY KEY,
    series_key char(64) NOT NULL,
    issuer uuid NOT NULL,
    source text NOT NULL,
    document text NOT NULL,
    period_end date NOT NULL,
    accounting_scope text NOT NULL CHECK (accounting_scope IN ('CONSOLIDATED','STANDALONE')),
    version integer NOT NULL CHECK (version > 0),
    predecessor uuid REFERENCES financial_filing(id),
    checksum char(64) NOT NULL,
    context jsonb NOT NULL,
    period jsonb NOT NULL,
    audit_status text NOT NULL,
    publication_date date,
    announcement_upper timestamptz(6),
    available_upper timestamptz(6),
    received_at timestamptz(6) NOT NULL,
    known_at timestamptz(6),
    retain_until timestamptz(6) NOT NULL,
    UNIQUE (series_key,version),
    UNIQUE (predecessor),
    CHECK ((version=1) = (predecessor IS NULL)),
    CHECK (available_upper IS NULL OR (announcement_upper IS NOT NULL AND available_upper>=announcement_upper)),
    CHECK (available_upper IS NULL OR available_upper<=received_at),
    CHECK (known_at IS NULL OR known_at>=received_at),
    CHECK (retain_until>received_at)
);

CREATE TABLE financial_fact (
    id uuid PRIMARY KEY,
    filing_id uuid NOT NULL REFERENCES financial_filing(id),
    fact_key text NOT NULL,
    predecessor uuid REFERENCES financial_fact(id),
    original jsonb,
    normalized numeric(38,18),
    UNIQUE (filing_id,fact_key),
    UNIQUE (predecessor)
);

CREATE TABLE financial_import_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    attempted_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    checksum char(64) NOT NULL,
    filing_id uuid REFERENCES financial_filing(id),
    disposition text NOT NULL CHECK (disposition IN ('ADMITTED','REPLAY','REJECTED')),
    reason text
);

CREATE INDEX financial_filing_cut_idx ON financial_filing (issuer,source,accounting_scope,period_end,known_at DESC);
CREATE INDEX financial_filing_witness_idx ON financial_filing (received_at,id) WHERE known_at IS NULL;
CREATE INDEX financial_filing_retention_idx ON financial_filing (retain_until,id);

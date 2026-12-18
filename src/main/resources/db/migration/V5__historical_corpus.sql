CREATE TABLE history_job (
    id uuid PRIMARY KEY,
    intent_sha256 char(64) NOT NULL,
    intent jsonb NOT NULL,
    submitted_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    run_after timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    cancelled_at timestamptz(6)
);

CREATE TABLE history_window (
    id uuid PRIMARY KEY,
    intent jsonb NOT NULL,
    source_key uuid NOT NULL,
    plan_key uuid NOT NULL,
    priority integer NOT NULL CHECK (priority BETWEEN 0 AND 100),
    state text NOT NULL CHECK (state IN ('WAITING','LEASED','DONE')),
    available_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    fence uuid,
    lease_until timestamptz(6),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    failure text,
    CHECK ((state = 'LEASED') = (fence IS NOT NULL AND lease_until IS NOT NULL)),
    CHECK ((fence IS NULL) = (lease_until IS NULL))
);

CREATE INDEX history_window_plan ON history_window (plan_key);
CREATE UNIQUE INDEX history_window_single_lease ON history_window (source_key) WHERE state = 'LEASED';
CREATE INDEX history_window_work_idx ON history_window (priority DESC, available_at, id) WHERE state <> 'DONE';

CREATE TABLE history_job_window (
    job_id uuid NOT NULL REFERENCES history_job(id),
    window_id uuid NOT NULL REFERENCES history_window(id),
    PRIMARY KEY (job_id, window_id)
);

CREATE INDEX history_window_jobs_idx ON history_job_window (window_id, job_id);

CREATE TABLE history_result (
    window_id uuid PRIMARY KEY REFERENCES history_window(id),
    disposition text NOT NULL,
    coverage jsonb NOT NULL,
    acquired_at timestamptz(6) NOT NULL,
    published_through timestamptz(6),
    witnessed_at timestamptz(6),
    retain_until timestamptz(6) NOT NULL,
    generation bigint,
    source_revision text,
    response_sha256 char(64),
    CHECK (published_through IS NULL OR published_through <= acquired_at),
    CHECK (witnessed_at IS NULL OR witnessed_at >= acquired_at)
);

CREATE INDEX history_result_unwitnessed_idx ON history_result (acquired_at, window_id) WHERE witnessed_at IS NULL;
CREATE INDEX history_result_retention_idx ON history_result (retain_until, window_id);

CREATE TABLE history_revision (
    ordinal bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id uuid NOT NULL UNIQUE,
    predecessor uuid,
    result_id uuid NOT NULL REFERENCES history_result(window_id),
    reference_edition uuid NOT NULL REFERENCES reference_edition(id),
    calendar_sha256 char(64) NOT NULL,
    security_id uuid NOT NULL,
    listing_id uuid NOT NULL,
    provider text NOT NULL,
    basis text NOT NULL CHECK (basis IN ('UNADJUSTED','PROVIDER_ADJUSTED','UNKNOWN')),
    candle_interval text NOT NULL CHECK (candle_interval IN ('MINUTE','FIVE_MINUTES','FIFTEEN_MINUTES','DAILY')),
    trade_date date NOT NULL,
    bucket_from timestamptz(6) NOT NULL,
    bucket_to timestamptz(6) NOT NULL,
    candle jsonb,
    UNIQUE (result_id, bucket_from),
    CHECK (bucket_to > bucket_from)
);

CREATE INDEX history_revision_as_of_idx ON history_revision
    (provider, basis, candle_interval, listing_id, trade_date, bucket_from, ordinal DESC);

CREATE TABLE history_request_budget (
    provider text PRIMARY KEY,
    next_request_at timestamptz(6) NOT NULL
);
